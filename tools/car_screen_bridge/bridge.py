"""USB-ADB live screen bridge for JetourWallpaper debugging.

Continuously decodes the car head unit H.264 screen stream via
`adb exec-out screenrecord --output-format=h264 -` -> ffmpeg, computes
lightweight OpenCV metrics on every frame, and parses OverlayService logcat
lines. Vision model calls are explicit and throttled by the MCP layer.
"""

from __future__ import annotations

import collections
import json
import os
import re
import subprocess
import threading
import time
from pathlib import Path
from typing import Any

import cv2
import imageio_ffmpeg
import numpy as np

ADB = os.environ.get(
    "CAR_ADB", r"C:\Users\Administrator\AppData\Local\Android\Sdk\platform-tools\adb.exe"
)
SERIAL = os.environ.get("CAR_SERIAL", "77259f1f")
FFMPEG = os.environ.get("CAR_FFMPEG", imageio_ffmpeg.get_ffmpeg_exe())
PACKAGE = os.environ.get("CAR_PACKAGE", "com.qianxian.JetourWallpaper")
FPS = int(os.environ.get("CAR_FPS", "10"))
WIDTH = int(os.environ.get("CAR_WIDTH", "1280"))
HEIGHT = int(os.environ.get("CAR_HEIGHT", "720"))
BITRATE = int(os.environ.get("CAR_BITRATE", "2000000"))
NO_WINDOW = getattr(subprocess, "CREATE_NO_WINDOW", 0)

START_ACTION = "com.qianxian.JetourWallpaper.action.START_OVERLAY"
STOP_ACTION = "com.qianxian.JetourWallpaper.action.STOP_OVERLAY"
CONFIG_PATH = "/sdcard/Movies/jetour_wallpaper.json"
MOVIES_DIR = "/sdcard/Movies"
WORKSPACE = os.environ.get("CAR_WORKSPACE", r"d:\dev\LiveWallpaperApp")
TMP_DIR = Path(WORKSPACE) / ".bridge_tmp"

CONDITIONS = {
    "overlay_visible": lambda s, m: s.get("alpha") == 1.0,
    "overlay_hidden": lambda s, m: s.get("alpha") == 0.0,
    "navi_active": lambda s, m: s.get("navi_active") is True,
    "navi_inactive": lambda s, m: s.get("navi_active") is False,
    "launcher_top": lambda s, m: s.get("launcher_top") is True,
    "playback_started": lambda s, m: "playback" in s,
    "black_screen": lambda s, m: "black_screen" in m.get("anomalies", []),
    "no_anomaly": lambda s, m: not m.get("anomalies"),
    "frame_moving": lambda s, m: m.get("frame_diff", 0) >= 0.6,
    "frozen": lambda s, m: "frozen_frame" in m.get("anomalies", []),
    "flow_started": lambda s, m: "flow_started" in s,
    "flow_stopped": lambda s, m: s.get("flow_stopped") is True,
    "config_file_exists": lambda s, m: bool(s.get("wallpaper_config")),
}

LOG_PATTERNS = {
    "alpha": re.compile(r"Overlay alpha=([0-9.]+)"),
    "navi_active": re.compile(r"naviActive=(true|false)"),
    "top_activity": re.compile(r"topActivity=(\S+) launcherTop=(true|false)"),
    "playback": re.compile(r"Playback started (\d+)x(\d+) uri=(\S+)"),
    "overlay_video_disabled": re.compile(r"overlay video disabled"),
    "overlay_added": re.compile(r"Overlay added type=(\d+)"),
    "flow_overlay_type": re.compile(r"FlowOverlay added top type=(\d+)"),
    "flow_overlay": re.compile(r"FlowOverlay added type=(\d+)"),
    "flow_started": re.compile(r"FlowLight started (.*)"),
    "flow_stopped": re.compile(r"FlowLight stopped"),
    "manual_hide": re.compile(r"manualHide=(true|false)"),
    "media_error": re.compile(r"MediaPlayer error what=(\d+) extra=(\d+)"),
    "video_fallback": re.compile(r"Video not found, fallback to builtin: (.*)"),
    "probe_ok": re.compile(r"probe overlay type=(\d+) OK"),
    "probe_fail": re.compile(r"probe type=(\d+) failed: (.*)"),
}


def _kill_tree(proc: subprocess.Popen | None) -> None:
    """Kill a process and all its descendants on Windows (avoids orphan adb/ffmpeg)."""
    if proc is None:
        return
    if proc.poll() is not None:
        return
    try:
        if os.name == "nt":
            subprocess.run(
                ["taskkill", "/PID", str(proc.pid), "/T", "/F"],
                stdin=subprocess.DEVNULL,
                capture_output=True,
                timeout=5,
                creationflags=NO_WINDOW,
            )
        else:
            proc.terminate()
        proc.wait(timeout=3)
    except Exception:  # noqa: BLE001
        try:
            proc.kill()
        except Exception:  # noqa: BLE001
            pass


def _run_adb_binary(*args: str, timeout: float = 30.0) -> subprocess.CompletedProcess:
    return subprocess.run(
        [ADB, "-s", SERIAL, *args],
        stdin=subprocess.DEVNULL,
        capture_output=True,
        timeout=timeout,
        creationflags=NO_WINDOW,
    )


def _run_adb(*args: str, timeout: float = 20.0) -> subprocess.CompletedProcess:
    return subprocess.run(
        [ADB, "-s", SERIAL, *args],
        stdin=subprocess.DEVNULL,
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        timeout=timeout,
        creationflags=NO_WINDOW,
    )


class ScreenBridge:
    def __init__(self) -> None:
        self._stop = threading.Event()
        self._lock = threading.Lock()
        self.frame: np.ndarray | None = None
        self.frame_ts = 0.0
        self.frame_count = 0
        self.stream_restarts = 0
        self.stream_errors: collections.deque[str] = collections.deque(maxlen=20)
        self.metrics: dict[str, Any] = {}
        self.metric_history: collections.deque[dict[str, Any]] = collections.deque(maxlen=120)
        self.anomalies: list[str] = []
        self.overlay: dict[str, Any] = {}
        self.log_lines: collections.deque[str] = collections.deque(maxlen=200)
        self._prev_gray: np.ndarray | None = None
        self._last_motion_ts = 0.0
        self._stream_thread: threading.Thread | None = None
        self._logcat_thread: threading.Thread | None = None
        self._adb_proc: subprocess.Popen | None = None
        self._ff_proc: subprocess.Popen | None = None
        self._logcat_proc: subprocess.Popen | None = None
        self._started = False

    def start(self) -> None:
        if self._started:
            return
        self._started = True
        self._stop.clear()
        self._stream_thread = threading.Thread(target=self._stream_loop, daemon=True, name="car-stream")
        self._logcat_thread = threading.Thread(target=self._logcat_loop, daemon=True, name="car-logcat")
        self._stream_thread.start()
        self._logcat_thread.start()
        self._seed_logcat()

    def stop(self) -> None:
        self._stop.set()
        _kill_tree(self._adb_proc)
        _kill_tree(self._ff_proc)
        _kill_tree(self._logcat_proc)

    def wait_for_frame(self, timeout: float = 10.0) -> bool:
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            if self.frame is not None:
                return True
            time.sleep(0.1)
        return False

    # ---------- stream ----------

    def _stream_loop(self) -> None:
        frame_bytes = WIDTH * HEIGHT * 3
        while not self._stop.is_set():
            adb_proc: subprocess.Popen | None = None
            ff_proc: subprocess.Popen | None = None
            try:
                adb_proc = subprocess.Popen(
                    [
                        ADB, "-s", SERIAL, "exec-out", "screenrecord",
                        "--output-format=h264", "--bit-rate", str(BITRATE), "-",
                    ],
                    stdin=subprocess.DEVNULL,
                    stdout=subprocess.PIPE,
                    stderr=subprocess.DEVNULL,
                    creationflags=NO_WINDOW,
                )
                ff_proc = subprocess.Popen(
                    [
                        FFMPEG, "-hide_banner", "-loglevel", "error",
                        "-f", "h264", "-i", "pipe:0",
                        "-vf", f"fps={FPS},scale={WIDTH}:{HEIGHT}",
                        "-f", "rawvideo", "-pix_fmt", "bgr24", "pipe:1",
                    ],
                    stdin=adb_proc.stdout,
                    stdout=subprocess.PIPE,
                    stderr=subprocess.PIPE,
                    creationflags=NO_WINDOW,
                )
                self._adb_proc = adb_proc
                self._ff_proc = ff_proc
                if adb_proc.stdout is not None:
                    adb_proc.stdout.close()
                assert ff_proc.stdout is not None
                err_thread = threading.Thread(
                    target=self._drain_errors, args=(ff_proc.stderr,), daemon=True
                )
                err_thread.start()

                while not self._stop.is_set():
                    buf = ff_proc.stdout.read(frame_bytes)
                    if len(buf) < frame_bytes:
                        break
                    frame = np.frombuffer(buf, dtype=np.uint8).reshape((HEIGHT, WIDTH, 3))
                    self._on_frame(frame)
            except Exception as exc:  # noqa: BLE001 - keep bridge alive
                self.stream_errors.append(f"{type(exc).__name__}: {exc}")
            finally:
                _kill_tree(adb_proc)
                _kill_tree(ff_proc)
                if not self._stop.is_set():
                    self.stream_restarts += 1
                    time.sleep(0.4)

    def _drain_errors(self, stream: Any) -> None:
        if stream is None:
            return
        for line in stream:
            text = line.decode("utf-8", errors="replace").strip()
            if text:
                self.stream_errors.append(text[:300])

    def _on_frame(self, frame: np.ndarray) -> None:
        now = time.time()
        gray = cv2.cvtColor(frame, cv2.COLOR_BGR2GRAY)
        mean = float(gray.mean())
        std = float(gray.std())
        black_ratio = float((gray < 12).mean())
        white_ratio = float((gray > 245).mean())
        diff = 0.0
        roi_diff = 0.0
        if self._prev_gray is not None:
            delta = cv2.absdiff(gray, self._prev_gray)
            diff = float(delta.mean())
            roi = delta[int(HEIGHT * 0.06):int(HEIGHT * 0.68), :]
            roi_diff = float(roi.mean()) if roi.size else diff
        if diff >= 0.6:
            self._last_motion_ts = now

        anomalies: list[str] = []
        if mean < 8 and std < 5:
            anomalies.append("black_screen")
        elif std < 4 and 40 < mean < 200:
            anomalies.append("flat_gray_screen")
        if white_ratio > 0.85:
            anomalies.append("white_washout")
        if self._last_motion_ts and now - self._last_motion_ts > 2.5:
            anomalies.append("frozen_frame")

        m = {
            "ts": now,
            "mean_luma": round(mean, 2),
            "std_luma": round(std, 2),
            "black_ratio": round(black_ratio, 4),
            "white_ratio": round(white_ratio, 4),
            "frame_diff": round(diff, 3),
            "roi_diff": round(roi_diff, 3),
            "frozen_seconds": round(now - self._last_motion_ts, 2) if self._last_motion_ts else 0.0,
            "anomalies": anomalies,
        }
        with self._lock:
            self.frame = frame
            self.frame_ts = now
            self.frame_count += 1
            self._prev_gray = gray
            self.metrics = m
            self.anomalies = anomalies
            self.metric_history.append(m)

    # ---------- logcat ----------

    def _seed_logcat(self) -> None:
        try:
            proc = _run_adb("shell", "logcat -d -s OverlayService:V | tail -80", timeout=20)
            for line in proc.stdout.splitlines():
                self._parse_line(line)
        except Exception:  # noqa: BLE001
            pass

    def _logcat_loop(self) -> None:
        while not self._stop.is_set():
            proc: subprocess.Popen | None = None
            try:
                proc = subprocess.Popen(
                    [ADB, "-s", SERIAL, "shell", "logcat -s OverlayService:V"],
                    stdin=subprocess.DEVNULL,
                    stdout=subprocess.PIPE,
                    stderr=subprocess.DEVNULL,
                    text=True,
                    encoding="utf-8",
                    errors="replace",
                    creationflags=NO_WINDOW,
                )
                self._logcat_proc = proc
                assert proc.stdout is not None
                for line in proc.stdout:
                    if self._stop.is_set():
                        break
                    self._parse_line(line)
            except Exception as exc:  # noqa: BLE001
                self.stream_errors.append(f"logcat: {type(exc).__name__}: {exc}")
            finally:
                _kill_tree(proc)
                if not self._stop.is_set():
                    time.sleep(0.5)

    def _parse_line(self, line: str) -> None:
        line = line.rstrip()
        if not line or "OverlayService" not in line:
            return
        with self._lock:
            self.log_lines.append(line)
            for key, pat in LOG_PATTERNS.items():
                match = pat.search(line)
                if not match:
                    continue
                groups = match.groups()
                if key == "alpha":
                    self.overlay["alpha"] = float(groups[0])
                elif key == "navi_active":
                    self.overlay["navi_active"] = groups[0] == "true"
                elif key == "top_activity":
                    self.overlay["top_activity"] = groups[0]
                    self.overlay["launcher_top"] = groups[1] == "true"
                elif key == "playback":
                    self.overlay["playback"] = {
                        "width": int(groups[0]), "height": int(groups[1]),
                        "uri": groups[2],
                    }
                elif key == "overlay_video_disabled":
                    self.overlay["overlay_video_enabled"] = False
                elif key in ("overlay_added", "flow_overlay_type", "flow_overlay", "probe_ok"):
                    self.overlay[key] = int(groups[0])
                elif key == "flow_started":
                    self.overlay["flow_started"] = groups[0]
                    self.overlay["flow_stopped"] = False
                elif key == "flow_stopped":
                    self.overlay["flow_stopped"] = True
                elif key == "manual_hide":
                    self.overlay["manual_hide"] = groups[0] == "true"
                elif key == "media_error":
                    self.overlay["media_error"] = {
                        "what": int(groups[0]), "extra": int(groups[1])
                    }
                elif key == "video_fallback":
                    self.overlay["video_fallback"] = groups[0]
                elif key == "probe_fail":
                    self.overlay.setdefault("probe_fail", []).append(
                        f"type={groups[0]}: {groups[1]}"
                    )
                self.overlay["last_log_ts"] = time.time()

    # ---------- snapshots ----------

    def status(self) -> dict[str, Any]:
        with self._lock:
            return {
                "adb": ADB,
                "serial": SERIAL,
                "package": PACKAGE,
                "stream": f"{WIDTH}x{HEIGHT}@{FPS}fps",
                "frames_decoded": self.frame_count,
                "last_frame_age_sec": round(time.time() - self.frame_ts, 2) if self.frame_ts else None,
                "stream_restarts": self.stream_restarts,
                "recent_errors": list(self.stream_errors)[-5:],
                "logcat_lines": len(self.log_lines),
                "overlay": dict(self.overlay),
                "metrics": dict(self.metrics),
            }

    def frame_jpeg(self, quality: int = 82) -> bytes | None:
        with self._lock:
            if self.frame is None:
                return None
            ok, buf = cv2.imencode(".jpg", self.frame, [int(cv2.IMWRITE_JPEG_QUALITY), quality])
        return buf.tobytes() if ok else None

    def metrics_snapshot(self, history_seconds: int = 10) -> dict[str, Any]:
        cutoff = time.time() - history_seconds
        with self._lock:
            history = [m for m in self.metric_history if m["ts"] >= cutoff]
            return {
                "current": dict(self.metrics),
                "anomalies": list(self.anomalies),
                "history": history,
                "overlay": dict(self.overlay),
            }

    def logcat_snapshot(self, raw_lines: int = 15) -> dict[str, Any]:
        with self._lock:
            return {
                "overlay": dict(self.overlay),
                "raw_lines": list(self.log_lines)[-raw_lines:],
            }

    # ---------- condition evaluation ----------

    def wait_for_condition(self, condition: str, timeout: float = 10.0) -> tuple[bool, float]:
        pred = CONDITIONS.get(condition)
        if pred is None:
            return False, 0.0
        start = time.monotonic()
        while time.monotonic() - start < timeout:
            with self._lock:
                state = dict(self.overlay)
                metrics = dict(self.metrics)
            if pred(state, metrics):
                return True, round(time.monotonic() - start, 2)
            time.sleep(0.2)
        return False, round(time.monotonic() - start, 2)

    def diagnostics(self) -> dict[str, Any]:
        def prop(name: str) -> str:
            return _run_adb("shell", "getprop", name).stdout.strip()

        cfg = self.device_action("get_wallpaper_config")
        videos = self.device_action("list_videos")
        ps = _run_adb("shell", "ps -A | grep -i " + PACKAGE.split(".")[-1]).stdout.strip()
        return {
            "serial": SERIAL,
            "android": prop("ro.build.version.release"),
            "model": prop("ro.product.model"),
            "wm_size": _run_adb("shell", "wm size").stdout.strip(),
            "top_activity": self.overlay.get("top_activity"),
            "package_running": bool(ps),
            "wallpaper_config": cfg.get("config"),
            "videos": videos.get("videos", []),
            "overlay": dict(self.overlay),
            "metrics": dict(self.metrics),
        }

    # ---------- device actions (whitelisted) ----------

    def device_action(self, action: str, **params: Any) -> dict[str, Any]:
        if action == "wait":
            time.sleep(min(float(params.get("seconds", 1.0)), 60.0))
            return {"ok": True, "action": "wait", "seconds": params.get("seconds", 1.0)}
        if action == "snapshot":
            save_path = params.get("save_path", "")
            jpeg = self.frame_jpeg()
            if save_path and jpeg:
                p = Path(str(save_path))
                p.parent.mkdir(parents=True, exist_ok=True)
                p.write_bytes(jpeg)
            return {
                "ok": True, "action": "snapshot", "path": save_path or None,
                "metrics": dict(self.metrics), "overlay": dict(self.overlay),
            }
        if action == "get_wallpaper_config":
            proc = _run_adb("shell", "cat", CONFIG_PATH)
            try:
                cfg = json.loads(proc.stdout.strip()) if proc.returncode == 0 else None
            except json.JSONDecodeError:
                cfg = None
            with self._lock:
                if cfg is not None:
                    self.overlay["wallpaper_config"] = cfg
            return {"ok": proc.returncode == 0 and cfg is not None, "config": cfg,
                    "raw": proc.stdout.strip(), "stderr": proc.stderr.strip()}
        if action == "set_wallpaper_config":
            cur = self.device_action("get_wallpaper_config").get("config") or {}
            cfg = {
                "version": int(cur.get("version", 0)) + 1,
                "enabled": bool(params.get("enabled", cur.get("enabled", True))),
                "videoPath": str(params.get("videoPath", cur.get("videoPath", "builtin:raw/su7"))),
                "page": int(params.get("page", cur.get("page", 0))),
            }
            TMP_DIR.mkdir(parents=True, exist_ok=True)
            local = TMP_DIR / "jetour_wallpaper.json"
            local.write_text(json.dumps(cfg, ensure_ascii=False), encoding="utf-8")
            proc = _run_adb("push", str(local), CONFIG_PATH, timeout=30)
            ok = proc.returncode == 0
            if ok:
                with self._lock:
                    self.overlay["wallpaper_config"] = cfg
            return {"ok": ok, "config": cfg, "stdout": proc.stdout.strip(), "stderr": proc.stderr.strip()}
        if action == "list_videos":
            proc = _run_adb("shell", "ls -1", MOVIES_DIR)
            videos = [
                line.strip() for line in proc.stdout.splitlines()
                if line.strip().lower().endswith(".mp4")
            ]
            return {"ok": proc.returncode == 0, "videos": videos, "dir": MOVIES_DIR}
        if action == "push_file":
            local_path = str(params["local_path"])
            remote_path = str(params["remote_path"])
            if not os.path.isfile(local_path):
                return {"ok": False, "error": f"local file not found: {local_path}"}
            if not remote_path.startswith(("/sdcard/Movies/", "/sdcard/Download/")):
                return {"ok": False, "error": "remote_path must be under /sdcard/Movies/ or /sdcard/Download/"}
            proc = _run_adb("push", local_path, remote_path, timeout=120)
            return {"ok": proc.returncode == 0, "stdout": proc.stdout.strip(), "stderr": proc.stderr.strip()}
        if action == "install_apk":
            path = str(params["path"])
            if not os.path.isfile(path):
                return {"ok": False, "error": f"APK not found: {path}"}
            proc = _run_adb("install", "-r", path, timeout=180)
            result = {
                "ok": proc.returncode == 0,
                "method": "adb install",
                "stdout": proc.stdout.strip(),
                "stderr": proc.stderr.strip(),
            }
            if not result["ok"] and "prohibits the installation" in result["stderr"]:
                remote = "/data/local/tmp/car_bridge_install.apk"
                push = _run_adb("push", path, remote, timeout=180)
                if push.returncode == 0:
                    pm = _run_adb("shell", "pm install -r -f -d " + remote, timeout=180)
                    result.update({
                        "ok": pm.returncode == 0,
                        "method": "pm install (device-side fallback)",
                        "stdout": pm.stdout.strip(),
                        "stderr": pm.stderr.strip(),
                        "push_stderr": push.stderr.strip(),
                    })
            return result
        if action == "build_and_install":
            task = str(params.get("task", "assembleDebug"))
            if task not in ("assembleDebug", "assembleRelease"):
                return {"ok": False, "error": f"task not allowed: {task}"}
            gradlew = Path(WORKSPACE) / ("gradlew.bat" if os.name == "nt" else "gradlew")
            if not gradlew.is_file():
                return {"ok": False, "error": f"gradlew not found: {gradlew}"}
            cmd = (["cmd.exe", "/c", str(gradlew), task] if os.name == "nt"
                   else [str(gradlew), task])
            build = subprocess.run(
                cmd, cwd=WORKSPACE, stdin=subprocess.DEVNULL,
                capture_output=True, text=True, encoding="utf-8", errors="replace",
                timeout=600, creationflags=NO_WINDOW,
            )
            if build.returncode != 0:
                return {"ok": False, "stage": "build", "tail": build.stdout[-1500:] + build.stderr[-1500:]}
            flavor = "debug" if task == "assembleDebug" else "release"
            apk_dir = Path(WORKSPACE) / "app" / "build" / "outputs" / "apk" / flavor
            apks = sorted(apk_dir.glob("*.apk"), key=lambda p: p.stat().st_mtime, reverse=True) if apk_dir.is_dir() else []
            if not apks:
                return {"ok": False, "stage": "find_apk", "dir": str(apk_dir)}
            installed = self.device_action("install_apk", path=str(apks[0]))
            result = {"ok": installed["ok"], "stage": "install", "apk": str(apks[0]),
                      "install": installed}
            if installed["ok"] and params.get("restart", True):
                result["restart"] = self.device_action("restart_overlay")
                result["ok"] = result["restart"]["ok"]
            return result
        if action == "getprop":
            name = str(params["name"])
            if not re.fullmatch(r"[A-Za-z0-9._-]+", name):
                return {"ok": False, "error": "invalid property name"}
            proc = _run_adb("shell", "getprop", name)
            return {"ok": proc.returncode == 0, "name": name, "value": proc.stdout.strip()}
        if action == "dumpsys":
            service = str(params.get("service", "window"))
            if service not in ("window", "activity", "package"):
                return {"ok": False, "error": "service must be window/activity/package"}
            proc = _run_adb("shell", "dumpsys", service)
            return {"ok": proc.returncode == 0, "service": service,
                    "output": proc.stdout[-4000:]}
        if action == "screencap":
            save_path = str(params["save_path"])
            if not os.path.abspath(save_path).startswith(os.path.abspath(WORKSPACE)):
                return {"ok": False, "error": "save_path must be inside workspace"}
            proc = _run_adb_binary("exec-out", "screencap", "-p", timeout=30)
            if proc.returncode != 0 or not proc.stdout:
                return {"ok": False, "error": proc.stderr.decode("utf-8", "replace").strip() or "screencap failed"}
            p = Path(save_path)
            p.parent.mkdir(parents=True, exist_ok=True)
            p.write_bytes(proc.stdout)
            return {"ok": True, "path": str(p), "bytes": p.stat().st_size}

        shell_args: list[str] | None = None
        if action == "restart_overlay":
            shell_args = ["am", "force-stop", PACKAGE]
            second = ["am", "start", "-n", f"{PACKAGE}/.QuickActionActivity", "-a", START_ACTION]
        elif action == "stop_overlay":
            shell_args = ["am", "start", "-n", f"{PACKAGE}/.QuickActionActivity", "-a", STOP_ACTION]
        elif action == "open_settings":
            shell_args = ["am", "start", "-n", f"{PACKAGE}/.MainActivity"]
        elif action == "go_home":
            shell_args = ["am", "start", "-a", "android.intent.action.MAIN", "-c", "android.intent.category.HOME"]
        elif action == "tap":
            x, y = int(params["x"]), int(params["y"])
            shell_args = ["input", "tap", str(x), str(y)]
        elif action == "swipe":
            shell_args = [
                "input", "swipe",
                str(int(params["x1"])), str(int(params["y1"])),
                str(int(params["x2"])), str(int(params["y2"])),
                str(int(params.get("duration_ms", 300))),
            ]
        elif action == "keyevent":
            shell_args = ["input", "keyevent", str(int(params["code"]))]
        else:
            return {"ok": False, "error": f"action not allowed: {action}"}

        assert shell_args is not None
        proc = _run_adb("shell", *shell_args)
        result: dict[str, Any] = {
            "ok": proc.returncode == 0,
            "command": " ".join(shell_args),
            "stdout": proc.stdout.strip(),
            "stderr": proc.stderr.strip(),
        }
        if action == "restart_overlay":
            second_proc = _run_adb("shell", *second)
            result["start_result"] = {
                "ok": second_proc.returncode == 0,
                "stdout": second_proc.stdout.strip(),
                "stderr": second_proc.stderr.strip(),
            }
            result["ok"] = result["ok"] and result["start_result"]["ok"]
        return result

    # ---------- automated debug plan ----------

    def run_debug_plan(
        self,
        steps: list[dict[str, Any]],
        max_cycles: int = 1,
        cycle_delay_sec: float = 0.5,
        stop_on_fail: bool = True,
        until_condition: str = "",
    ) -> dict[str, Any]:
        trace: list[dict[str, Any]] = []
        cycles_done = 0
        max_cycles = max(1, min(int(max_cycles), 20))
        for cycle in range(1, max_cycles + 1):
            cycles_done = cycle
            cycle_ok = True
            for idx, step in enumerate(steps):
                action = str(step.get("action", "wait"))
                params = step.get("params") or {}
                expect = str(step.get("expect", ""))
                timeout = float(step.get("timeout", 10))
                retries = max(0, min(int(step.get("retries", 0)), 5))
                note = str(step.get("note", ""))
                attempt = 0
                while True:
                    attempt += 1
                    t0 = time.monotonic()
                    action_result = self.device_action(action, **params)
                    expect_ok = True
                    expect_elapsed = 0.0
                    if expect:
                        expect_ok, expect_elapsed = self.wait_for_condition(expect, timeout)
                    entry = {
                        "cycle": cycle, "step": idx, "note": note, "action": action,
                        "attempt": attempt, "ok": bool(action_result.get("ok")),
                        "expect": expect or None, "expect_ok": expect_ok,
                        "expect_elapsed_sec": expect_elapsed,
                        "elapsed_sec": round(time.monotonic() - t0, 2),
                        "action_result": action_result,
                        "metrics": dict(self.metrics),
                        "overlay": dict(self.overlay),
                    }
                    if (entry["ok"] and expect_ok) or attempt > retries:
                        break
                    time.sleep(0.3)
                trace.append(entry)
                if not (entry["ok"] and expect_ok):
                    cycle_ok = False
                    if stop_on_fail:
                        return {"ok": False, "cycles_done": cycles_done,
                                "failed_step": entry, "trace": trace,
                                "final_state": {"overlay": dict(self.overlay), "metrics": dict(self.metrics)}}
            if until_condition and self.wait_for_condition(until_condition, 0.1)[0]:
                break
            if cycle < max_cycles:
                time.sleep(max(0.0, min(float(cycle_delay_sec), 10.0)))
        return {"ok": True, "cycles_done": cycles_done, "trace": trace,
                "final_state": {"overlay": dict(self.overlay), "metrics": dict(self.metrics)}}

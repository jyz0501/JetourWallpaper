"""MCP server exposing the USB car-screen live bridge to WorkBuddy Code."""

from __future__ import annotations

import base64
import json
import os
import sys
import threading
import time
from pathlib import Path
from typing import Any

sys.path.insert(0, str(Path(__file__).resolve().parent))

import httpx
from mcp.server.fastmcp import FastMCP
from mcp.server.fastmcp.utilities.types import Image

from bridge import CONDITIONS, ScreenBridge

mcp = FastMCP("car-screen-bridge")
bridge = ScreenBridge()
_vision_lock = threading.Lock()
_last_vision_ts = 0.0
DEFAULT_PROMPT = (
    "你是车机动态壁纸调试助手。分析这张车机实时画面："
    "1) 壁纸视频是否正常播放、有无黑屏/花屏/裁切/静止；"
    "2) 桌面 widget、状态栏、流光边是否遮挡或错位；"
    "3) 给出可能对应的代码问题与最小修复建议。简洁回答。"
)


@mcp.tool()
def bridge_status() -> dict[str, Any]:
    """查看 USB 车机取流状态、帧率、解码计数与已解析的壁纸状态。"""
    return bridge.status()


@mcp.tool()
def get_latest_frame(save_path: str = "", quality: int = 82) -> Any:
    """获取实时画面最新一帧。save_path 为空时直接返回图片；填路径则保存 JPEG 并返回路径与指标。"""
    if not bridge.wait_for_frame(timeout=6.0):
        return {"ok": False, "error": "no frame decoded yet; check bridge_status"}
    jpeg = bridge.frame_jpeg(quality=quality)
    if jpeg is None:
        return {"ok": False, "error": "frame encode failed"}
    if save_path:
        p = Path(save_path)
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_bytes(jpeg)
        return {"ok": True, "path": str(p), "bytes": len(jpeg), "metrics": dict(bridge.metrics)}
    return Image(data=jpeg, format="jpeg")


@mcp.tool()
def get_metrics(history_seconds: int = 10) -> dict[str, Any]:
    """获取实时画面指标（亮度、方差、黑屏比例、帧差、冻结时长、异常标记）与近期历史。"""
    return bridge.metrics_snapshot(history_seconds=history_seconds)


@mcp.tool()
def get_logcat_state(raw_lines: int = 15) -> dict[str, Any]:
    """获取 OverlayService 结构化状态（可见性、导航态、顶层包、播放分辨率、窗口类型）与原始日志。"""
    return bridge.logcat_snapshot(raw_lines=raw_lines)


@mcp.tool()
def wait_for_event(condition: str, timeout: float = 15.0) -> dict[str, Any]:
    """等待实时状态条件成立，用于自动验收。

    condition 可选：overlay_visible / overlay_hidden / navi_active / navi_inactive /
    launcher_top / playback_started / black_screen / no_anomaly / frame_moving /
    frozen / flow_started / flow_stopped / config_file_exists
    """
    pred = CONDITIONS.get(condition)
    if pred is None:
        return {"ok": False, "error": f"unknown condition: {condition}", "supported": list(CONDITIONS)}
    start = time.monotonic()
    while time.monotonic() - start < timeout:
        state = dict(bridge.overlay)
        metrics = dict(bridge.metrics)
        if pred(state, metrics):
            return {"ok": True, "condition": condition, "elapsed_sec": round(time.monotonic() - start, 2),
                    "overlay": state, "metrics": metrics}
        time.sleep(0.2)
    return {"ok": False, "condition": condition, "elapsed_sec": round(time.monotonic() - start, 2),
            "overlay": dict(bridge.overlay), "metrics": dict(bridge.metrics)}


@mcp.tool()
def device_action(action: str, params: dict[str, Any] | None = None) -> dict[str, Any]:
    """执行白名单车机操作，参数通过 params 对象传入。

    基础：restart_overlay / stop_overlay / open_settings / go_home /
    tap(x,y) / swipe(x1,y1,x2,y2,duration_ms) / keyevent(code) /
    install_apk(path) / wait(seconds) / snapshot(save_path)
    配置与文件：get_wallpaper_config / set_wallpaper_config(enabled,videoPath,page) /
    list_videos / push_file(local_path,remote_path) / screencap(save_path)
    构建与诊断：build_and_install(task,restart) / getprop(name) / dumpsys(service)
    """
    return bridge.device_action(action, **(params or {}))


@mcp.tool()
def adb_diagnostics() -> dict[str, Any]:
    """一次性汇总车机设备信息、壁纸配置、视频列表、运行状态与实时画面指标。"""
    return bridge.diagnostics()


@mcp.tool()
def adb_auto_debug(
    steps: list[dict[str, Any]],
    max_cycles: int = 1,
    cycle_delay_sec: float = 0.5,
    stop_on_fail: bool = True,
    until_condition: str = "",
) -> dict[str, Any]:
    """自动执行 adb 调试闭环（动作 -> 条件验收 -> 重试/下一轮），返回完整轨迹。

    steps 每项格式：
      {"action": "restart_overlay", "params": {}, "expect": "flow_started",
       "timeout": 10, "retries": 1, "note": "重启服务"}
    特殊 action：wait(seconds) 等待；snapshot(save_path) 记录当前指标与画面。
    expect 可填 wait_for_event 支持的条件；until_condition 满足时提前结束多轮循环。
    """
    return bridge.run_debug_plan(
        steps=steps,
        max_cycles=max_cycles,
        cycle_delay_sec=cycle_delay_sec,
        stop_on_fail=stop_on_fail,
        until_condition=until_condition,
    )


@mcp.tool()
def vision_analyze(
    prompt: str = DEFAULT_PROMPT,
    min_interval: float = 2.0,
    force: bool = False,
) -> dict[str, Any]:
    """把最新一帧送视觉模型做语义分析（需配置 VISION_API_URL / VISION_API_KEY）。

    默认按 min_interval 节流，避免持续烧 token；未配置时仍返回本地指标与日志供判断。
    """
    global _last_vision_ts
    if not bridge.wait_for_frame(timeout=6.0):
        return {"ok": False, "error": "no frame decoded yet"}
    url = os.environ.get("VISION_API_URL", "")
    key = os.environ.get("VISION_API_KEY", "")
    model = os.environ.get("VISION_MODEL", "hy4")
    with _vision_lock:
        now = time.monotonic()
        if not force and now - _last_vision_ts < min_interval:
            return {"ok": False, "error": "throttled", "retry_after_sec": round(min_interval - (now - _last_vision_ts), 2)}
        jpeg = bridge.frame_jpeg(quality=80)
        if not url or not key:
            return {
                "ok": False,
                "error": "VISION_API_URL / VISION_API_KEY not configured",
                "metrics": dict(bridge.metrics),
                "overlay": dict(bridge.overlay),
            }
        payload = {
            "model": model,
            "messages": [{
                "role": "user",
                "content": [
                    {"type": "text", "text": prompt},
                    {"type": "image_url", "image_url": {
                        "url": "data:image/jpeg;base64," + base64.b64encode(jpeg).decode("ascii")
                    }},
                ],
            }],
        }
        try:
            with httpx.Client(timeout=60.0) as client:
                resp = client.post(
                    url,
                    headers={"Authorization": f"Bearer {key}", "Content-Type": "application/json"},
                    json=payload,
                )
                resp.raise_for_status()
                data = resp.json()
                _last_vision_ts = time.monotonic()
                content = data.get("choices", [{}])[0].get("message", {}).get("content", "")
                return {
                    "ok": True,
                    "verdict": content,
                    "usage": data.get("usage"),
                    "metrics": dict(bridge.metrics),
                    "overlay": dict(bridge.overlay),
                }
        except Exception as exc:  # noqa: BLE001
            return {"ok": False, "error": f"{type(exc).__name__}: {exc}",
                    "metrics": dict(bridge.metrics), "overlay": dict(bridge.overlay)}


def main() -> None:
    bridge.start()
    try:
        mcp.run(transport="stdio")
    finally:
        bridge.stop()


if __name__ == "__main__":
    main()

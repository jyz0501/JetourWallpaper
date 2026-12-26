# car-screen-bridge（自定义 MCP 分发版）

从用户级 `%USERPROFILE%\.codebuddy\mcp.json` 中单独提取的 `car-screen-bridge` 自定义 MCP 服务，仅包含车机 USB-ADB 实时画面桥接这一项，不含原配置文件中的其他服务器与任何个人凭据。整个目录可独立复制到任意 Android 工程或机器使用。

## 目录结构

```text
car-screen-bridge-mcp/
├── mcp.json          独立的 MCP 配置模板（仅 car-screen-bridge）
├── server.py         FastMCP 服务入口，注册 9 个 MCP 工具
├── bridge.py         核心实现：screenrecord/ffmpeg 取流、OpenCV 指标、logcat 解析、白名单设备动作
├── requirements.txt  Python 依赖清单
└── README.md         本说明
```

## 运行前提

1. Python 3.10+（原用户配置使用 `C:\Users\Administrator\AppData\Local\Programs\Python\Python314\python.exe`），安装依赖：

   ```bash
   python -m pip install -r requirements.txt
   ```

2. Android SDK `platform-tools/adb.exe` 可用，且车机已通过 USB ADB 连接并授权（默认序列号 `77259f1f`）。
3. 车机屏幕取流命令 `adb exec-out screenrecord --output-format=h264 -` 可用；`imageio-ffmpeg` 自带 ffmpeg 可执行文件，无需单独安装。

## 启用方式

CodeBuddy IDE 只从**用户级** `%USERPROFILE%\.codebuddy\mcp.json` 读取自定义 MCP 服务（没有自动加载项目级配置文件）。启用步骤：

1. 打开 `%USERPROFILE%\.codebuddy\mcp.json`，在已有的 `mcpServers` 对象中加入本目录 `mcp.json` 的 `car-screen-bridge` 条目（保留其他条目，不要整体覆盖）。
2. 按分发目录的实际位置调整路径：模板默认指向 `${workspaceFolder}/dist/car-screen-bridge-mcp/server.py`；若把本目录直接放在工作区根目录，则改为 `${workspaceFolder}/server.py`。`${workspaceFolder}` 也可写成绝对路径。
3. `command` 默认为 `python`（需已在 PATH 中）；若本机有多个 Python 或依赖装在特定解释器下，改为对应 `python.exe` 绝对路径，例如原配置使用的 `C:\\Users\\Administrator\\AppData\\Local\\Programs\\Python\\Python314\\python.exe`。
4. 保持 `disabled: false`，在对话面板「MCP / 我的 MCP」中重连，看到 `car-screen-bridge` 已连接即生效。

配置模板（与 `mcp.json` 一致）：

```json
{
  "mcpServers": {
    "car-screen-bridge": {
      "timeout": 60000,
      "type": "stdio",
      "command": "python",
      "args": ["-u", "${workspaceFolder}/dist/car-screen-bridge-mcp/server.py"],
      "cwd": "${workspaceFolder}/dist/car-screen-bridge-mcp",
      "env": { "CAR_SERIAL": "77259f1f" },
      "disabled": false
    }
  }
}
```

> 令牌等个人凭据请只写在用户级配置文件中，不要提交到仓库；本分发版不包含任何密钥。

## 环境变量

均在 `mcp.json` 的 `env` 中可为该服务单独设置，未设置时使用 `bridge.py` 默认值：

| 变量 | 默认值 | 说明 |
| --- | --- | --- |
| `CAR_SERIAL` | `77259f1f` | 车机 ADB 序列号 |
| `CAR_ADB` | Android SDK 的 `adb.exe` 绝对路径 | adb 可执行文件路径 |
| `CAR_FFMPEG` | `imageio_ffmpeg.get_ffmpeg_exe()` | ffmpeg 路径，一般无需设置 |
| `CAR_PACKAGE` | `com.qianxian.MyCarTheme` | 目标应用包名（启停叠加层、进程检查） |
| `CAR_FPS` / `CAR_WIDTH` / `CAR_HEIGHT` / `CAR_BITRATE` | `10` / `1280` / `720` / `2000000` | 解码帧率、缩放尺寸、取流码率 |
| `CAR_WORKSPACE` | 本分发目录（`Path(__file__).resolve().parent`） | 临时配置文件目录、截图保存根路径、`build_and_install` 的工程根目录 |
| `VISION_API_URL` / `VISION_API_KEY` / `VISION_MODEL` | 空 / 空 / `hy4` | 可选视觉模型接口；未配置时 `vision_analyze` 只返回本地指标与日志 |

注意：`build_and_install` 会把 `CAR_WORKSPACE` 当作 Android 工程根目录查找 `gradlew`（用于构建并 adb 安装 MyCarTheme），如需使用该工具应把 `CAR_WORKSPACE` 指向实际工程目录。

## MCP 工具清单

服务启动后会常驻拉起 `adb exec-out screenrecord` 解码线程和 `logcat` 监听线程，提供以下工具：

| 工具 | 用途 |
| --- | --- |
| `bridge_status` | 查看取流状态、解码帧数、重连次数、近期错误与已解析的叠加层状态 |
| `get_latest_frame(save_path, quality)` | 获取最新一帧 JPEG；不传 `save_path` 直接返回图片，传路径则保存并返回图像指标 |
| `get_metrics(history_seconds)` | 亮度均值/方差、黑白屏比例、帧差、冻结时长、异常标记及历史序列 |
| `get_logcat_state(raw_lines)` | 解析 `OverlayService` 日志得到结构化状态与原始日志行 |
| `wait_for_event(condition, timeout)` | 等待验收条件成立，如 `overlay_visible`、`playback_started`、`frame_moving`、`no_anomaly`、`flow_started` 等 |
| `device_action(action, params)` | 白名单车机动作，见下节 |
| `adb_diagnostics` | 一次性汇总设备属性、壁纸配置、视频列表、进程状态与实时指标 |
| `adb_auto_debug(steps, max_cycles, ...)` | 自动调试闭环：动作 → 条件验收 → 重试/下一轮，返回完整轨迹 |
| `vision_analyze(prompt, min_interval, force)` | 将最新帧送视觉模型做语义分析，默认按 `min_interval` 节流 |

`device_action` 白名单动作：

- 基础：`restart_overlay`、`stop_overlay`、`open_settings`、`go_home`、`tap(x,y)`、`swipe(x1,y1,x2,y2,duration_ms)`、`keyevent(code)`、`install_apk(path)`、`wait(seconds)`、`snapshot(save_path)`
- 配置与文件：`get_wallpaper_config`、`set_wallpaper_config(enabled,videoPath,page)`、`list_videos`、`push_file(local_path,remote_path)`、`screencap(save_path)`
- 构建与诊断：`build_and_install(task,restart)`、`getprop(name)`、`dumpsys(service)`

白名单之外的动作会被拒绝；`screencap` 的保存路径必须位于 `CAR_WORKSPACE` 之内；`push_file` 仅允许推送到 `/sdcard/Movies/` 或 `/sdcard/Download/`。

> 日志解析说明：`get_logcat_state` / `wait_for_event` 只解析 `OverlayService` 标签的日志，不包含 launcher 侧 `LWPBridge`（动态桌面视频壁纸桥）的日志。如需核查桌面视频加载状态，请用 `adb logcat -s LWPBridge` 或查看 `get_latest_frame`、`get_metrics` 的画面指标。

## 与 USB ADB 直连的关系

该 MCP 只是对 USB ADB 的封装，用于获取实时画面、图像指标与自动验收闭环；直接用 `adb` 命令操作车机不依赖它。若只需安装或推送文件，直接使用 `adb` 即可，无需启用 MCP。

## 与项目内桥接源码的关系

`tools/car_screen_bridge/` 是 MyCarTheme 仓库内的开发版源码；本目录是独立可分发的副本，仅将 `WORKSPACE` 默认值改为自身目录并更新了模块说明。后续若修改核心逻辑，需要同步两处，或直接从本分发目录引用。

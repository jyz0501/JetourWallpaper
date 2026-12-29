# 麦咖主题（MyCarTheme）

面向车机的动态壁纸与主题商城应用。提供全屏推荐画廊、左右滑动切换主题、所有主题、我的主题、混搭工作台，以及面向第三方平台的**在线主题开放资源接口**（视频与图片）。

## 基本信息

- 项目名：`MyCarTheme`
- 应用名：`麦咖主题`
- 包名：`com.qianxian.MyCarTheme`
- 版本：`1.2.12`（versionCode 132）
- 最低 SDK：26（Android 8.0），编译/目标 SDK：34
- 开源协议：[MIT](LICENSE)

## 功能概览

- **推荐主题**：全屏首帧缩略图预览，左右滑动或点击箭头切换主题，支持主题应用与参数微调。
- **所有主题 / 我的主题**：网格浏览内置与自建主题，支持主题包导入/导出、保存到本地与删除。
- **混搭工作台**：自由组合本地视频与两类 7 种效果——音乐可视化类（频谱柱 / 环形频谱 / 波形示波 / 粒子律动）、流光边框类（单色呼吸 / 多色呼吸 / Siri 流光）；贴边柔光参数与叠加效果（扫光默认开启，音乐律动可选，仅作用于流光边框类），实时预览并应用。
- **在线主题（开放接口）**：通过配置或代码注入第三方平台 Provider，拉取主题清单并下载视频与图片资源，落地为本地主题后一键应用。
- **多页桌面壁纸**：与桌面原生 5 个壁纸页一一对应，每页可单独配置动态壁纸；在主屏左右拖动背景切换壁纸页时视频同步跟随，未配置的页面露出原生静态壁纸。在「混搭工作台」点击「应用到桌面」时弹窗选择应用到桌面 1–5。
- **桌面壁纸热重载**：统一写入 `/sdcard/Movies/jetour_wallpaper.json`，由 launcher 侧内嵌桥接读取并渲染，保留桌面 widget；配套独立悬浮流光服务。
- **内置壁纸**：APK 内置「下雪」「宁静-山林」两段视频，不释放到 sdcard，直接以 `asset:` 虚拟路径优先展示与播放；其后才是 `/sdcard/Movies` 下的本地 mp4。桌面插件需使用最新版以支持内置直读。

## 构建与平台签名

```bash
./gradlew assembleRelease
```

使用与车机固件一致的 platform 私钥/证书签名：

```bash
"C:/Users/Administrator/AppData/Local/Android/Sdk/build-tools/34.0.0/apksigner.bat" sign \
  --key sign/platform.pk8 \
  --cert sign/platform.x509.pem \
  --out dist/MyCarTheme_<版本>_<日期>_AOSP-Platform.apk \
  app/build/outputs/apk/release/MyCarTheme_<版本>_<日期>_AOSP-Platform.apk
```

签名产物文件名格式：`MyCarTheme_<versionName>_<yyyyMMdd>_AOSP-Platform.apk`。

`sign/` 目录保存签名密钥（platform 平台密钥 / selfsign 自签名密钥），**已加入 `.gitignore`，不纳入版本库**，仅保留在本地。只有车机固件采用同一把 platform 密钥时，才能以系统应用身份安装。

## 目录结构

```text
app/src/main/java/com/qianxian/MyCarTheme/
    MainActivity.java                 主界面与五个页面（推荐/所有/我的/工作台/在线）
    ThemePreviewView.java             首帧缩略图预览视图
    ThemeStore.java / ThemeItem.java  主题清单与本地持久化
    VideoSource.java / WallpaperConfig.java  本地视频源与桌面热重载配置
    OverlayService.java / EdgeGlowRenderer.java / AudioVisualizerView.java / MusicVisualRenderer.java  悬浮流光与音乐可视化渲染
    online/                           在线主题开放接口（SPI + HTTP/JSON + 管理器）
app/src/main/assets/builtin/          内置壁纸视频（APK 内直读，不释放到 sdcard）
app/src/main/res/layout/              页面与卡片布局
app/src/main/res/drawable-nodpi/      内置主题首帧缩略图
sign/                                 本地签名密钥（不入库）
tools/car_screen_bridge/              车机 ADB 实时画面与自动调试 MCP 桥（源码）
tools/launcher_patch_plugin/          桌面同进程壁纸插件（共享 UID/进程，免改桌面 APK）
dist/                                 平台签名成品 APK
dist/car-screen-bridge-mcp/           独立可分发的 car-screen-bridge MCP 包
LICENSE                               MIT 开源协议全文
```

## 桌面壁纸同进程插件

`tools/launcher_patch_plugin/` 是一个约 20KB 的平台签名系统插件（`com.qianxian.launcherpatch.plugin`，1.0.9），声明 `android:sharedUserId="android.uid.system"` 与 `android:process="com.autolink.launcher"`，因此**运行在桌面进程内部**，无需修改 429MB 的 `ALLauncher.apk`。插件把全屏 `TextureView` 插入桌面 `ConstraintLayout` 中 `wallpaperPager` 之后、卡片容器 `HorizontalNavLayouts` 之前：视频全屏铺满、无裁切无抠洞，原桌面悬浮卡片及自动滚动/拖拽始终自然位于视频之上。

构建与安装：

```bash
bash tools/launcher_patch_plugin/build.sh 1.0.9
adb shell pm uninstall com.qianxian.launcherpatch
adb push dist/LauncherPatchPlugin_1.0.9_<日期>_AOSP-Platform.apk /data/local/tmp/launcherpatch.apk
adb shell pm install -r /data/local/tmp/launcherpatch.apk
```

推送 `v*` 标签时，GitHub Actions 会自动构建并发布平台签名的主应用与桌面插件 APK。麦咖主题在 `onCreate`、开机广播及每次写入壁纸配置后自动拉起 `com.qianxian.launcherpatch.plugin/.PatchService`，插件按配置 `mtime` 热重载。插件会校验所在进程归属为 `com.autolink.launcher`，避免先于桌面拉起进程。

## 桌面壁纸配置

`/sdcard/Movies/jetour_wallpaper.json` 由应用写入，桌面同进程插件监听 `mtime` 热重载：

```json
{
  "version": 8,
  "enabled": true,
  "videoPath": "asset:builtin/snow.mp4",
  "page": 0,
  "pages": [
    "asset:builtin/snow.mp4",
    "asset:builtin/forest.mp4",
    "",
    "",
    ""
  ]
}
```

- `pages` 数组与桌面原生 5 个壁纸页一一对应；每项支持 `asset:builtin/...` 内置路径或本地绝对路径，空字符串表示该页使用原生静态壁纸。
- `videoPath` / `page` 保留以兼容旧配置与调试工具；插件优先按 `pages` 及桌面当前页播放。
- 插件挂钩桌面 `ImageDragView.onPageSelected` 并轮询当前页，当前页写入 `/sdcard/Movies/jetour_wallpaper_status.json` 供设置页高亮显示；采用双层 `TextureView` 双缓冲，新视频首帧就绪后才切换可见性与释放旧播放器，避免切页瞬间露出原生静态壁纸。
- `enabled=false` 时视频层隐藏，露出 launcher 原生静态壁纸位。

## 在线主题开放接口

在线主题模块位于 `com.qianxian.MyCarTheme.online`，提供两种接入方式，便于任意第三方平台提供视频与图片资源。

### 方式一：配置 HTTP/JSON 接口（无需改代码）

编辑 `/sdcard/Movies/mycartheme_online.json`，或在「在线壁纸」页点击「接口设置」：

```json
{
  "enabled": true,
  "endpoint": "https://your-platform.example.com/api/themes.json",
  "headers": {
    "Authorization": "Bearer <token>"
  },
  "cacheDir": "/sdcard/Movies/jetour_themes"
}
```

第三方平台返回如下 JSON（根对象支持 `themes` / `data` / `items`，也可直接返回数组）：

```json
{
  "themes": [
    {
      "id": "xmas_2026",
      "name": "圣诞主题",
      "desc": "Merry Christmas · 动态视频壁纸",
      "videoUrl": "https://your-platform.example.com/media/xmas.mp4",
      "imageUrl": "https://your-platform.example.com/media/xmas.jpg",
      "style": 9,
      "widthDp": 12,
      "sensPct": 50,
      "brightPct": 100,
      "speedPct": 50,
      "shimmerEnabled": true,
      "musicRhythmEnabled": false,
      "previewColors": ["#FFFF6AC1", "#FFA16BFE", "#FF3B82F6"]
    }
  ]
}
```

字段说明：

| 字段 | 必填 | 说明 |
| --- | --- | --- |
| `id` | 是 | 主题唯一标识，用于本地缓存目录命名 |
| `name` / `desc` | 否 | 展示名称与描述 |
| `videoUrl` | 是 | MP4 视频直链；支持相对路径（相对 `endpoint` 解析） |
| `imageUrl` | 否 | 图片/缩略图直链；缺失时自动回退到视频首帧 |
| `style` | 否 | 样式索引：音乐可视化类 `20` 频谱柱 / `21` 环形频谱 / `22` 波形示波 / `23` 粒子律动；流光边框类 `2` 单色呼吸 / `7` 多色呼吸 / `9` Siri 流光，默认 9 |
| `widthDp` / `speedPct` / `sensPct` / `brightPct` | 否 | 贴边柔光参数，默认 12 / 50 / 50 / 100；`sensPct` 仅在开启音乐律动时生效 |
| `shimmerEnabled` | 否 | 是否叠加斜向扫光，默认 true |
| `musicRhythmEnabled` | 否 | 是否为任意流光样式叠加音乐律动，默认 false |
| `previewColors` | 否 | 预览色板（ARGB int 或 `#RRGGBB` / `#AARRGGBB` 字符串） |

拉取到清单后，点击「获取并应用」会把视频下载到 `<cacheDir>/<safeId>/video.mp4`、图片下载到同目录 `thumb.jpg`，并写入 `theme.json` 作为本地主题持久化，随后直接应用。

### 方式二：注册自定义 Provider（代码级开放接口）

实现 `OnlineThemeProvider` 接口即可对接非 HTTP 协议（私有 SDK、内容数据库、局域网直传等）：

```java
public interface OnlineThemeProvider {
    String getName();
    List<OnlineTheme> listThemes() throws Exception;
    void downloadVideo(OnlineTheme theme, File target,
                       OnlineThemeProvider.ProgressListener progress) throws Exception;
    void downloadImage(OnlineTheme theme, File target) throws Exception;
}
```

在应用初始化后注册：

```java
OnlineThemeManager.get().registerProvider(new MyPlatformProvider());
```

传入 `null` 可恢复默认 HTTP/JSON 提供方。`OnlineThemeManager` 还提供 `refreshAsync(...)`、`downloadAsync(...)` 与 `downloadNow(...)` 供宿主或集成方直接调用。

## 实时调试桥（MCP）

`tools/car_screen_bridge/` 是 USB-ADB 实时画面桥接服务的开发源码，独立分发版位于 `dist/car-screen-bridge-mcp/`（含 `mcp.json`、`server.py`、`bridge.py`、`requirements.txt` 和详细说明）。服务通过 MCP 暴露 `bridge_status`、`get_latest_frame`、`get_metrics`、`get_logcat_state`、`wait_for_event`、`device_action`、`adb_diagnostics`、`adb_auto_debug`、`vision_analyze` 共 9 个工具，用于车机实时分析与自动调试闭环。

CodeBuddy IDE 只读取用户级 `%USERPROFILE%\.codebuddy\mcp.json` 中的自定义 MCP 配置：将 `dist/car-screen-bridge-mcp/mcp.json` 的 `car-screen-bridge` 条目合并进去（保留其他条目），按实际路径调整 `args`/`cwd` 与 `command`，保持 `disabled: false` 后重连即可。环境变量、工具参数与白名单动作详见 `dist/car-screen-bridge-mcp/README.md`。

该 MCP 只是 USB ADB 的封装，用于取流、指标与自动验收；直接安装或推送文件使用 `adb` 命令即可，无需启用 MCP。

## 开源协议

本项目采用 MIT License 开源，允许自由使用、复制、修改、合并、发布、分发、再许可及销售，只需保留版权声明与许可声明；软件按「原样」提供，不附带任何担保。全文见 [LICENSE](LICENSE)。

```text
MIT License

Copyright (c) 2026 MyCarTheme Contributors

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

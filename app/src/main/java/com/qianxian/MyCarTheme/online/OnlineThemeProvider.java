package com.qianxian.MyCarTheme.online;

import java.io.File;
import java.util.List;

/**
 * 在线主题资源开放接口（SPI）。
 *
 * 第三方平台可自行实现本接口，并通过
 * {@link OnlineThemeManager#registerProvider(OnlineThemeProvider)}
 * 注入，以替换默认的 HTTP/JSON 提供方，获取远程视频与图片资源。
 */
public interface OnlineThemeProvider {

    /** 提供方名称，仅用于界面展示与日志。 */
    String getName();

    /** 拉取在线主题清单。 */
    List<OnlineTheme> listThemes() throws Exception;

    /** 下载主题视频到 target 文件；progress 可为 null，取值 0~1。 */
    void downloadVideo(OnlineTheme theme, File target, ProgressListener progress) throws Exception;

    /** 下载主题图片/首帧缩略图到 target 文件。 */
    void downloadImage(OnlineTheme theme, File target) throws Exception;

    interface ProgressListener {
        void onProgress(float ratio);
    }
}

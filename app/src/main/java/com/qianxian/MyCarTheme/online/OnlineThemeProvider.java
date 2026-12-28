package com.qianxian.MyCarTheme.online;

import java.io.File;
import java.util.List;

public interface OnlineThemeProvider {

    String getName();

    List<OnlineTheme> listThemes() throws Exception;

    void downloadVideo(OnlineTheme theme, File target, ProgressListener progress) throws Exception;

    void downloadImage(OnlineTheme theme, File target) throws Exception;

    interface ProgressListener {
        void onProgress(float ratio);
    }
}

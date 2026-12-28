package com.qianxian.MyCarTheme;

import android.content.Context;
import android.content.res.AssetFileDescriptor;

import java.util.ArrayList;
import java.util.List;

/**
 * 内置壁纸：直接引用 APK assets 中的视频，不释放到 /sdcard。
 * 视频源列表优先展示内置壁纸，其次才是 /sdcard/Movies 下的本地视频。
 */
public final class BuiltinVideos {

    public static final String PREFIX = "asset:";

    /** assets 路径 -> 展示名称。 */
    private static final String[][] ENTRIES = {
            { "builtin/snow.mp4", "下雪" },
            { "builtin/forest.mp4", "宁静-山林" }
    };

    private BuiltinVideos() { }

    public static boolean isAssetPath(String path) {
        return path != null && path.startsWith(PREFIX);
    }

    public static AssetFileDescriptor openFd(Context ctx, String path) throws Exception {
        if (ctx == null || !isAssetPath(path)) return null;
        String asset = path.substring(PREFIX.length());
        for (String[] e : ENTRIES) {
            if (e[0].equals(asset)) return ctx.getAssets().openFd(asset);
        }
        return null;
    }

    public static boolean isValid(Context ctx, String path) {
        if (ctx == null || !isAssetPath(path)) return false;
        String asset = path.substring(PREFIX.length());
        for (String[] e : ENTRIES) {
            if (e[0].equals(asset)) return true;
        }
        return false;
    }

    public static List<VideoSource.Item> items() {
        List<VideoSource.Item> out = new ArrayList<>();
        for (String[] e : ENTRIES) {
            out.add(new VideoSource.Item(e[1], PREFIX + e[0], true));
        }
        return out;
    }
}

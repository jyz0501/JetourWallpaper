package com.qianxian.JetourWallpaper;

import android.content.Context;
import android.os.Environment;
import android.preference.PreferenceManager;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/**
 * 视频源列表 + 选中状态持久化。
 * 仅使用 /sdcard/Movies 下的本地 mp4 文件，不再包含内置视频。
 */
public final class VideoSource {

    private static final String PREF_KEY = "video_source";

    public static class Item {
        public final String name;
        public final String path;
        public Item(String name, String path) {
            this.name = name; this.path = path;
        }
    }

    private VideoSource() { }

    public static List<Item> list(Context ctx) {
        List<Item> items = new ArrayList<>();
        File dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES);
        if (dir != null && dir.isDirectory()) {
            File[] files = dir.listFiles((d, n) -> n != null && n.toLowerCase().endsWith(".mp4"));
            if (files != null && files.length > 0) {
                Arrays.sort(files, Comparator.comparing(File::getName, String.CASE_INSENSITIVE_ORDER));
                for (File f : files) {
                    items.add(new Item(f.getName(), f.getAbsolutePath()));
                }
            }
        }
        return items;
    }

    public static String currentPath(Context ctx) {
        String saved = PreferenceManager.getDefaultSharedPreferences(ctx)
                .getString(PREF_KEY, "");
        if (saved != null && !saved.isEmpty() && new File(saved).isFile()) return saved;
        List<Item> items = list(ctx);
        return items.isEmpty() ? "" : items.get(0).path;
    }

    public static void setCurrent(Context ctx, String path) {
        PreferenceManager.getDefaultSharedPreferences(ctx).edit()
                .putString(PREF_KEY, path == null ? "" : path).apply();
    }
}

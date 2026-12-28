package com.qianxian.MyCarTheme;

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
 * 内置壁纸（APK assets）优先，其次扫描 /sdcard/Movies 下的本地 mp4；
 * 内置壁纸不释放到 sdcard，统一以 asset: 虚拟路径标识。
 */
public final class VideoSource {

    private static final String PREF_KEY = "video_source";

    public static class Item {
        public final String name;
        public final String path;
        public final boolean builtin;
        public Item(String name, String path) {
            this(name, path, false);
        }
        public Item(String name, String path, boolean builtin) {
            this.name = name; this.path = path; this.builtin = builtin;
        }
    }

    private VideoSource() { }

    public static List<Item> builtinItems(Context ctx) {
        return BuiltinVideos.items();
    }

    public static List<Item> list(Context ctx) {
        List<Item> items = new ArrayList<>();
        items.addAll(builtinItems(ctx));
        File dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES);
        if (dir != null && dir.isDirectory()) {
            File[] files = dir.listFiles((d, n) -> n != null && n.toLowerCase().endsWith(".mp4"));
            if (files != null && files.length > 0) {
                Arrays.sort(files, Comparator.comparing(File::getName, String.CASE_INSENSITIVE_ORDER));
                for (File f : files) {
                    String path = f.getAbsolutePath();
                    boolean dup = false;
                    for (Item it : items) {
                        if (it.path.equals(path)) { dup = true; break; }
                    }
                    if (!dup) items.add(new Item(f.getName(), path));
                }
            }
        }
        return items;
    }

    public static String currentPath(Context ctx) {
        String saved = PreferenceManager.getDefaultSharedPreferences(ctx)
                .getString(PREF_KEY, "");
        if (saved != null && !saved.isEmpty()) {
            if (BuiltinVideos.isAssetPath(saved)) {
                if (BuiltinVideos.isValid(ctx, saved)) return saved;
            } else if (new File(saved).isFile()) {
                return saved;
            }
        }
        List<Item> items = list(ctx);
        return items.isEmpty() ? "" : items.get(0).path;
    }

    public static void setCurrent(Context ctx, String path) {
        PreferenceManager.getDefaultSharedPreferences(ctx).edit()
                .putString(PREF_KEY, path == null ? "" : path).apply();
    }
}

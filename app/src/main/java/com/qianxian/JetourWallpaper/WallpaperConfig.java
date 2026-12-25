package com.qianxian.JetourWallpaper;

import android.content.Context;
import android.util.Log;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;

/**
 * 桌面视频壁纸的统一配置。
 * 配置端写入 /sdcard/Movies/jetour_wallpaper.json，launcher 侧轮询该文件并热重载。
 */
public final class WallpaperConfig {

    private static final String TAG = "WallpaperConfig";
    public static final String CONFIG_PATH = "/sdcard/Movies/jetour_wallpaper.json";
    /** 仅用于识别旧版配置中的内置视频标记，自动迁移到本地视频。 */
    public static final String LEGACY_BUILTIN_VIDEO = "builtin:raw/su7";
    public static final int DEFAULT_PAGE = 0;

    public static final class State {
        public boolean enabled = true;
        public String videoPath = "";
        public int page = DEFAULT_PAGE;
        public int version = 0;
    }

    private WallpaperConfig() { }

    public static String toConfigPath(String sourcePath) {
        return sourcePath == null ? "" : sourcePath;
    }

    public static String fromConfigPath(String configPath, Context ctx) {
        if (configPath == null || configPath.isEmpty()
                || LEGACY_BUILTIN_VIDEO.equals(configPath)) {
            return VideoSource.currentPath(ctx);
        }
        return configPath;
    }

    public static State read() {
        State s = new State();
        File f = new File(CONFIG_PATH);
        if (!f.exists()) return s;
        FileInputStream in = null;
        try {
            in = new FileInputStream(f);
            ByteArrayOutputStream out = new ByteArrayOutputStream(1024);
            byte[] buf = new byte[1024];
            int n;
            while ((n = in.read(buf)) > 0 && out.size() < 65536) {
                out.write(buf, 0, n);
            }
            JSONObject jo = new JSONObject(out.toString("UTF-8"));
            s.version = jo.optInt("version", 0);
            s.enabled = jo.optBoolean("enabled", true);
            s.videoPath = jo.optString("videoPath", "");
            int page = jo.optInt("page", DEFAULT_PAGE);
            s.page = page >= 0 ? page : DEFAULT_PAGE;
        } catch (Throwable t) {
            Log.w(TAG, "read failed: " + t.getMessage());
        } finally {
            if (in != null) {
                try { in.close(); } catch (Throwable ignored) { }
            }
        }
        return s;
    }

    public static boolean write(boolean enabled, String videoPath, int page) {
        State prev = read();
        JSONObject jo = new JSONObject();
        try {
            jo.put("version", prev.version + 1);
            jo.put("enabled", enabled);
            jo.put("videoPath", videoPath == null || videoPath.isEmpty()
                    || LEGACY_BUILTIN_VIDEO.equals(videoPath) ? "" : videoPath);
            jo.put("page", page >= 0 ? page : DEFAULT_PAGE);
        } catch (Throwable t) {
            Log.e(TAG, "build json failed", t);
            return false;
        }

        File target = new File(CONFIG_PATH);
        File parent = target.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            Log.e(TAG, "mkdirs failed: " + parent);
            return false;
        }
        File tmp = new File(CONFIG_PATH + ".tmp");
        FileOutputStream out = null;
        try {
            out = new FileOutputStream(tmp, false);
            out.write(jo.toString().getBytes("UTF-8"));
            out.flush();
            out.close();
            out = null;
            if (!tmp.renameTo(target)) {
                if (target.exists() && !target.delete()) {
                    Log.e(TAG, "delete old config failed");
                    return false;
                }
                if (!tmp.renameTo(target)) {
                    Log.e(TAG, "rename config failed");
                    return false;
                }
            }
            Log.i(TAG, "write " + jo.toString());
            return true;
        } catch (Throwable t) {
            Log.e(TAG, "write failed", t);
            return false;
        } finally {
            if (out != null) {
                try { out.close(); } catch (Throwable ignored) { }
            }
            if (tmp.exists()) {
                tmp.delete();
            }
        }
    }
}

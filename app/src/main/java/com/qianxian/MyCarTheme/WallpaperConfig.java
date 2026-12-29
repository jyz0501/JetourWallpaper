package com.qianxian.MyCarTheme;

import android.content.Context;
import android.content.Intent;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;

public final class WallpaperConfig {

    private static final String TAG = "WallpaperConfig";
    public static final String CONFIG_PATH = "/sdcard/Movies/jetour_wallpaper.json";
    public static final String STATUS_PATH = "/sdcard/Movies/jetour_wallpaper_status.json";
    public static final int PAGE_COUNT = 5;
    public static final int DEFAULT_PAGE = 0;
    public static final String DEFAULT_VIDEO = "asset:builtin/snow.mp4";
    private static final String PLUGIN_PACKAGE = "com.qianxian.launcherpatch.plugin";
    private static final String PLUGIN_SERVICE = PLUGIN_PACKAGE + ".PatchService";
    private static volatile Context appContext;

    public static final class State {
        public boolean enabled = true;
        public String videoPath = DEFAULT_VIDEO;
        public List<String> pages = defaultPages();
        public int page = DEFAULT_PAGE;
        public int version = 0;

        public String pagePath(int index) {
            if (index < 0 || index >= pages.size()) return "";
            String p = pages.get(index);
            return p == null ? "" : p;
        }
    }

    private WallpaperConfig() { }

    private static List<String> defaultPages() {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < PAGE_COUNT; i++) {
            out.add(i == DEFAULT_PAGE ? DEFAULT_VIDEO : "");
        }
        return out;
    }

    public static List<String> normalizePages(List<String> src) {
        List<String> out = defaultPages();
        if (src != null) {
            for (int i = 0; i < Math.min(PAGE_COUNT, src.size()); i++) {
                String p = src.get(i);
                out.set(i, p == null ? "" : p);
            }
        }
        return out;
    }

    public static int clampPage(int page) {
        return page < 0 || page >= PAGE_COUNT ? DEFAULT_PAGE : page;
    }

    public static void bind(Context ctx) {
        if (ctx != null) appContext = ctx.getApplicationContext();
    }

    public static void ensureLauncherPlugin(Context ctx) {
        Context c = ctx != null ? ctx.getApplicationContext() : appContext;
        if (c == null) return;
        try {
            Intent i = new Intent();
            i.setClassName(PLUGIN_PACKAGE, PLUGIN_SERVICE);
            c.startService(i);
        } catch (Throwable t) {
            Log.w(TAG, "launcher plugin unavailable: " + t.getMessage());
        }
    }

    public static String toConfigPath(String sourcePath) {
        return sourcePath == null ? "" : sourcePath;
    }

    public static String fromConfigPath(String configPath, Context ctx) {
        if (configPath == null || configPath.isEmpty()) return VideoSource.currentPath(ctx);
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
            s.page = clampPage(jo.optInt("page", DEFAULT_PAGE));
            JSONArray arr = jo.optJSONArray("pages");
            if (arr != null) {
                List<String> parsed = new ArrayList<>();
                for (int i = 0; i < arr.length(); i++) {
                    parsed.add(arr.optString(i, ""));
                }
                s.pages = normalizePages(parsed);
            } else {
                List<String> legacy = defaultPages();
                legacy.set(DEFAULT_PAGE, jo.optString("videoPath", ""));
                s.pages = legacy;
            }
            s.videoPath = s.pagePath(DEFAULT_PAGE);
        } catch (Throwable t) {
            Log.w(TAG, "read failed: " + t.getMessage());
        } finally {
            if (in != null) {
                try { in.close(); } catch (Throwable ignored) { }
            }
        }
        return s;
    }

    /** 桌面插件上报的当前原生壁纸页，读取失败时回退到配置中的页码。 */
    public static int readActivePage() {
        File f = new File(STATUS_PATH);
        if (f.exists()) {
            FileInputStream in = null;
            try {
                in = new FileInputStream(f);
                ByteArrayOutputStream out = new ByteArrayOutputStream(128);
                byte[] buf = new byte[128];
                int n;
                while ((n = in.read(buf)) > 0 && out.size() < 4096) {
                    out.write(buf, 0, n);
                }
                return clampPage(new JSONObject(out.toString("UTF-8")).optInt("page", DEFAULT_PAGE));
            } catch (Throwable ignored) {
            } finally {
                if (in != null) {
                    try { in.close(); } catch (Throwable ignored) { }
                }
            }
        }
        return read().page;
    }

    /** 兼容旧调用：只更新指定页的壁纸，其他页保持不变。 */
    public static boolean write(boolean enabled, String videoPath, int page) {
        State s = read();
        int p = clampPage(page);
        List<String> pages = new ArrayList<>(s.pages);
        pages.set(p, toConfigPath(videoPath));
        return writeState(enabled, pages, p);
    }

    public static boolean writePages(boolean enabled, List<String> pages, int page) {
        return writeState(enabled, normalizePages(pages), clampPage(page));
    }

    /** 仅切换动态壁纸总开关，不改动各页已配置的壁纸。 */
    public static boolean setEnabled(boolean enabled) {
        State s = read();
        return writeState(enabled, s.pages, s.page);
    }

    /** 为指定桌面壁纸页设置壁纸，并把该页设为当前选中页。 */
    public static boolean applyToPage(int page, String videoPath) {
        State s = read();
        int p = clampPage(page);
        List<String> pages = new ArrayList<>(s.pages);
        pages.set(p, toConfigPath(videoPath));
        return writeState(s.enabled, pages, p);
    }

    private static boolean writeState(boolean enabled, List<String> pages, int page) {
        State prev = read();
        List<String> normalized = normalizePages(pages);
        JSONObject jo = new JSONObject();
        try {
            jo.put("version", prev.version + 1);
            jo.put("enabled", enabled);
            jo.put("videoPath", normalized.get(DEFAULT_PAGE));
            jo.put("page", clampPage(page));
            JSONArray arr = new JSONArray();
            for (String p : normalized) arr.put(p);
            jo.put("pages", arr);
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
            Log.i(TAG, "write pages=" + normalized.size() + " activePage=" + page);
            ensureLauncherPlugin(null);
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

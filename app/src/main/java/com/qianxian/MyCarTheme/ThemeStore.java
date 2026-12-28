package com.qianxian.MyCarTheme;

import android.content.Context;
import android.content.SharedPreferences;
import android.preference.PreferenceManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** 主题库：内置主题清单 + 我的主题持久化 + 一键应用与主题包导入导出。 */
public final class ThemeStore {

    public static final String CATEGORY_ALL = "all";
    public static final String CATEGORY_VIDEO = "video";
    public static final String CATEGORY_FLOW = "flow";
    public static final String CATEGORY_SHIMMER = "shimmer";
    public static final String CATEGORY_MINE = "mine";

    public static final String[] CATEGORIES = {
            CATEGORY_ALL, CATEGORY_VIDEO, CATEGORY_FLOW, CATEGORY_SHIMMER, CATEGORY_MINE
    };
    public static final String[] CATEGORY_NAMES = {
            "✦ 推荐主题", "▤ 视频主题", "✧ 流光特效", "✺ 扫光", "★ 我的主题"
    };

    public static final String THEMES_DIR = "/sdcard/Movies/jetour_themes";

    /** videoPath=null，由 builtin(ctx) 按顺序绑定本地视频。 */
    private static final ThemeItem[] BUILTIN = {
            new ThemeItem("siri", "星云 Siri", CATEGORY_VIDEO,
                    "粉紫 → 蓝青向内柔光 · 12 圈同心渐变 · 呼吸脉动",
                    null, AudioVisualizerView.STYLE_SIRI_GLOW,
                    12, 50, 100, 50,
                    new int[]{0xFFFF6AC1, 0xFFA16BFE, 0xFF3B82F6, 0xFF06B6D4}, true),
            new ThemeItem("multi_breath", "多色呼吸", CATEGORY_FLOW,
                    "粉紫蓝青四色渐变 · 3200ms 慢速扫掠 · 柔和呼吸起伏",
                    null, AudioVisualizerView.STYLE_MULTI_BREATH,
                    12, 50, 100, 35,
                    new int[]{0xFFFF6AC1, 0xFFA16BFE, 0xFF3B82F6, 0xFF06B6D4}, true),
            new ThemeItem("single_breath", "单色呼吸", CATEGORY_FLOW,
                    "单一紫蓝色调 · 1600ms 明暗呼吸 · 克制贴边",
                    null, AudioVisualizerView.STYLE_SINGLE_BREATH,
                    10, 45, 100, 40,
                    new int[]{0xFF8B5CF6, 0xFF8B5CF6}, true),
            new ThemeItem("shimmer", "霓虹扫光", CATEGORY_SHIMMER,
                    "多色呼吸 + 斜向高光带 · 匀速扫掠",
                    null, AudioVisualizerView.STYLE_MULTI_BREATH,
                    14, 40, 100, 50,
                    new int[]{0xFF14141C, 0xFFFF6AC1, 0xFFA16BFE, 0xFF14141C},
                    true, true),
            new ThemeItem("vis_spectrum", "频谱律动", CATEGORY_FLOW,
                    "上下边缘镜像频谱柱 · 随音乐频段起伏",
                    null, AudioVisualizerView.STYLE_VIS_SPECTRUM,
                    14, 60, 100, 50,
                    new int[]{0xFFFF6AC1, 0xFFA16BFE, 0xFF3B82F6, 0xFF06B6D4}, true),
            new ThemeItem("vis_radial", "环形脉冲", CATEGORY_FLOW,
                    "贴边环形频谱 · 鼓点驱动法向光条",
                    null, AudioVisualizerView.STYLE_VIS_RADIAL,
                    12, 55, 100, 50,
                    new int[]{0xFFFF6AC1, 0xFFA16BFE, 0xFF3B82F6, 0xFF06B6D4}, true)
    };

    private ThemeStore() { }

    private static List<String> localVideos(Context ctx) {
        List<String> out = new ArrayList<>();
        for (VideoSource.Item it : VideoSource.list(ctx)) out.add(it.path);
        Collections.sort(out, String.CASE_INSENSITIVE_ORDER);
        return out;
    }

    public static List<ThemeItem> builtin(Context ctx) {
        List<String> locals = localVideos(ctx);
        List<VideoSource.Item> builtins = VideoSource.builtinItems(ctx);
        List<ThemeItem> list = new ArrayList<>();
        for (int i = 0; i < BUILTIN.length; i++) {
            ThemeItem t = BUILTIN[i].copy();
            if (i < builtins.size()) {
                t.videoPath = builtins.get(i).path;
            } else {
                t.videoPath = locals.isEmpty() ? "" : locals.get(i % locals.size());
            }
            list.add(t);
        }
        return list;
    }

    public static List<ThemeItem> byCategory(Context ctx, String category) {
        List<ThemeItem> out = new ArrayList<>();
        for (ThemeItem t : builtin(ctx)) {
            if (matches(t, category)) out.add(t);
        }
        if (CATEGORY_ALL.equals(category) || CATEGORY_MINE.equals(category)) {
            out.addAll(loadMine(ctx));
        }
        return out;
    }

    private static boolean matches(ThemeItem t, String category) {
        if (CATEGORY_ALL.equals(category)) return true;
        if (CATEGORY_MINE.equals(category)) return !t.builtin;
        return category.equals(t.category);
    }

    public static List<ThemeItem> loadMine(Context ctx) {
        List<ThemeItem> out = new ArrayList<>();
        File root = new File(THEMES_DIR);
        File[] dirs = root.listFiles();
        if (dirs == null) return out;
        for (File d : dirs) {
            if (!d.isDirectory()) continue;
            File cfg = new File(d, "theme.json");
            if (!cfg.exists()) continue;
            try {
                String json = new String(Files.readAllBytes(cfg.toPath()), StandardCharsets.UTF_8);
                ThemeItem t = fromJson(new JSONObject(json));
                if (t != null) out.add(t);
            } catch (Throwable ignored) { }
        }
        return out;
    }

    public static ThemeItem fromJson(JSONObject jo) {
        try {
            ThemeItem t = new ThemeItem();
            t.id = jo.optString("id", "custom_" + System.currentTimeMillis());
            t.name = jo.optString("name", "我的主题");
            t.category = CATEGORY_MINE;
            t.desc = jo.optString("desc", "自定义混搭主题");
            t.videoPath = jo.optString("videoPath", "");
            int rawStyle = jo.optInt("style", AudioVisualizerView.STYLE_DEFAULT);
            t.style = AudioVisualizerView.normalizeStyle(rawStyle);
            boolean hasRhythmFlag = jo.has("musicRhythmEnabled");
            t.musicRhythmEnabled = jo.optBoolean("musicRhythmEnabled", false);
            if (rawStyle == AudioVisualizerView.STYLE_SPECTRUM && !hasRhythmFlag) {
                t.musicRhythmEnabled = true;
            }
            if (rawStyle == AudioVisualizerView.STYLE_SHIMMER && !jo.has("shimmerEnabled")) {
                t.shimmerEnabled = true;
            }
            t.widthDp = jo.optInt("widthDp", 12);
            t.sensPct = jo.optInt("sensPct", 50);
            t.brightPct = jo.optInt("brightPct", 100);
            t.speedPct = jo.optInt("speedPct", 50);
            JSONArray cs = jo.optJSONArray("previewColors");
            if (cs != null) {
                int[] arr = new int[cs.length()];
                for (int i = 0; i < cs.length(); i++) arr[i] = cs.optInt(i);
                t.previewColors = arr;
            }
            t.shimmerEnabled = jo.optBoolean("shimmerEnabled", true);
            t.builtin = false;
            return t;
        } catch (Throwable e) {
            return null;
        }
    }

    public static JSONObject toJson(ThemeItem t) {
        JSONObject jo = new JSONObject();
        try {
            jo.put("id", t.id);
            jo.put("name", t.name);
            jo.put("desc", t.desc);
            jo.put("videoPath", t.videoPath);
            jo.put("style", t.style);
            jo.put("widthDp", t.widthDp);
            jo.put("sensPct", t.sensPct);
            jo.put("brightPct", t.brightPct);
            jo.put("speedPct", t.speedPct);
            if (t.previewColors != null) {
                JSONArray cs = new JSONArray();
                for (int c : t.previewColors) cs.put(c);
                jo.put("previewColors", cs);
            }
            jo.put("shimmerEnabled", t.shimmerEnabled);
            jo.put("musicRhythmEnabled", t.musicRhythmEnabled);
        } catch (Throwable ignored) { }
        return jo;
    }

    /** 将混搭主题保存到 /sdcard/Movies/jetour_themes/<id>/theme.json。 */
    public static boolean saveMine(ThemeItem t) {
        if (t.id == null || t.id.isEmpty()) t.id = "custom_" + System.currentTimeMillis();
        t.category = CATEGORY_MINE;
        t.builtin = false;
        File dir = new File(THEMES_DIR, t.id.replaceAll("[^a-zA-Z0-9_-]", "_"));
        if (!dir.exists() && !dir.mkdirs()) return false;
        File cfg = new File(dir, "theme.json");
        try (FileOutputStream fos = new FileOutputStream(cfg)) {
            fos.write(toJson(t).toString().getBytes(StandardCharsets.UTF_8));
            return true;
        } catch (Throwable e) {
            return false;
        }
    }

    public static boolean deleteMine(ThemeItem t) {
        if (t.builtin || t.id == null) return false;
        File dir = new File(THEMES_DIR, t.id.replaceAll("[^a-zA-Z0-9_-]", "_"));
        File cfg = new File(dir, "theme.json");
        return cfg.exists() && cfg.delete();
    }

    /** 读取当前生效的配置（用于混搭工作台初始状态）。 */
    public static ThemeItem current(Context ctx) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(ctx);
        WallpaperConfig.State cfg = WallpaperConfig.read();
        ThemeItem t = new ThemeItem();
        t.id = "current";
        t.name = "当前主题";
        t.category = CATEGORY_MINE;
        t.desc = "当前生效的壁纸与流光组合";
        t.videoPath = WallpaperConfig.fromConfigPath(cfg.videoPath, ctx);
        int rawStyle = prefs.getInt("flow_style", AudioVisualizerView.STYLE_DEFAULT);
        t.style = AudioVisualizerView.normalizeStyle(rawStyle);
        t.musicRhythmEnabled = prefs.getBoolean("flow_music_rhythm_enabled", false);
        if (rawStyle == AudioVisualizerView.STYLE_SPECTRUM
                && !prefs.contains("flow_music_rhythm_enabled")) {
            t.musicRhythmEnabled = true;
        }
        t.widthDp = prefs.getInt("flow_width_dp", 12);
        t.sensPct = prefs.getInt("flow_sensitivity", 50);
        t.brightPct = prefs.getInt("flow_brightness_pct", 100);
        t.speedPct = prefs.getInt("flow_speed_pct", 50);
        t.shimmerEnabled = prefs.getBoolean("flow_shimmer_enabled", true);
        t.applied = true;
        return t;
    }

    /** 应用主题：写统一配置与全部流光偏好，launcher 侧自动热重载。 */
    public static boolean apply(Context ctx, ThemeItem t, boolean videoEnabled) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(ctx);
        prefs.edit()
                .putInt("flow_style", t.style)
                .putInt("flow_width_dp", t.widthDp)
                .putInt("flow_sensitivity", t.sensPct)
                .putInt("flow_brightness_pct", t.brightPct)
                .putInt("flow_speed_pct", t.speedPct)
                .putBoolean("flow_shimmer_enabled", t.shimmerEnabled)
                .putBoolean("flow_music_rhythm_enabled", t.musicRhythmEnabled)
                .putBoolean("flow_style_default_migrated", true)
                .putBoolean("edge_glow_width_migrated", true)
                .putBoolean("flow_shimmer_extracted_migrated", true)
                .putBoolean("flow_music_rhythm_extracted_migrated", true)
                .putBoolean("video_enabled", videoEnabled)
                .apply();
        VideoSource.setCurrent(ctx, t.videoPath);
        return WallpaperConfig.write(videoEnabled,
                WallpaperConfig.toConfigPath(t.videoPath), WallpaperConfig.DEFAULT_PAGE);
    }
}

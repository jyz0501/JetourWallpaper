package com.qianxian.MyCarTheme.online;

import com.qianxian.MyCarTheme.AudioVisualizerView;
import com.qianxian.MyCarTheme.ThemeItem;
import com.qianxian.MyCarTheme.ThemeStore;

import org.json.JSONArray;
import org.json.JSONObject;

/** 在线主题条目：描述第三方平台提供的视频与图片资源及流光参数。 */
public class OnlineTheme {

    public String id;
    public String name;
    public String desc;
    public String videoUrl;
    public String imageUrl;
    public int style = AudioVisualizerView.STYLE_SIRI_GLOW;
    public int widthDp = 12;
    public int sensPct = 50;
    public int brightPct = 100;
    public int speedPct = 50;
    public int[] previewColors;
    public boolean shimmerEnabled;
    public String author;

    public static OnlineTheme fromJson(JSONObject jo) {
        if (jo == null) return null;
        OnlineTheme t = new OnlineTheme();
        t.id = jo.optString("id", "");
        t.name = jo.optString("name", "在线主题");
        t.desc = jo.optString("desc", "");
        t.videoUrl = jo.optString("videoUrl", jo.optString("video", ""));
        t.imageUrl = jo.optString("imageUrl", jo.optString("image", jo.optString("thumb", "")));
        t.style = jo.optInt("style", AudioVisualizerView.STYLE_SIRI_GLOW);
        t.widthDp = jo.optInt("widthDp", 12);
        t.sensPct = jo.optInt("sensPct", 50);
        t.brightPct = jo.optInt("brightPct", 100);
        t.speedPct = jo.optInt("speedPct", 50);
        t.shimmerEnabled = jo.optBoolean("shimmerEnabled", false);
        t.author = jo.optString("author", "");
        JSONArray cs = jo.optJSONArray("previewColors");
        if (cs != null && cs.length() >= 2) {
            t.previewColors = new int[cs.length()];
            for (int i = 0; i < cs.length(); i++) {
                Object v = cs.opt(i);
                if (v instanceof Number) {
                    t.previewColors[i] = ((Number) v).intValue();
                } else {
                    t.previewColors[i] = parseColor(String.valueOf(v));
                }
            }
        }
        return t;
    }

    public JSONObject toJson() {
        JSONObject jo = new JSONObject();
        try {
            jo.put("id", id == null ? "" : id);
            jo.put("name", name == null ? "" : name);
            jo.put("desc", desc == null ? "" : desc);
            jo.put("videoUrl", videoUrl == null ? "" : videoUrl);
            jo.put("imageUrl", imageUrl == null ? "" : imageUrl);
            jo.put("style", style);
            jo.put("widthDp", widthDp);
            jo.put("sensPct", sensPct);
            jo.put("brightPct", brightPct);
            jo.put("speedPct", speedPct);
            jo.put("shimmerEnabled", shimmerEnabled);
            if (author != null) jo.put("author", author);
            if (previewColors != null && previewColors.length >= 2) {
                JSONArray cs = new JSONArray();
                for (int c : previewColors) cs.put(c);
                jo.put("previewColors", cs);
            }
        } catch (Throwable ignored) { }
        return jo;
    }

    /** 转换成本地可应用的主题条目。缩略图放在同 id 目录的 thumb.jpg 时自动被预览识别。 */
    public ThemeItem toThemeItem(String localVideoPath) {
        ThemeItem item = new ThemeItem();
        item.id = safeId();
        item.name = name == null || name.isEmpty() ? "在线主题" : name;
        item.category = ThemeStore.CATEGORY_MINE;
        item.desc = desc == null ? "" : desc;
        item.videoPath = localVideoPath;
        item.style = style;
        item.widthDp = widthDp;
        item.sensPct = sensPct;
        item.brightPct = brightPct;
        item.speedPct = speedPct;
        item.previewColors = previewColors == null ? null : previewColors.clone();
        item.shimmerEnabled = shimmerEnabled;
        item.builtin = false;
        return item;
    }

    public String safeId() {
        String raw = id == null || id.isEmpty() ? name : id;
        if (raw == null || raw.isEmpty()) raw = "online_" + System.currentTimeMillis();
        return "online_" + raw.replaceAll("[^a-zA-Z0-9_-]", "_");
    }

    private static int parseColor(String s) {
        if (s == null) return 0xFFFF6AC1;
        try {
            String hex = s.trim().replace("#", "");
            if (hex.length() == 6) hex = "FF" + hex;
            return (int) Long.parseLong(hex, 16);
        } catch (Throwable e) {
            return 0xFFFF6AC1;
        }
    }
}

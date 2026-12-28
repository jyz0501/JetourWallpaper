package com.qianxian.MyCarTheme;

/** 主题商城的主题条目：一组视频源 + 流光样式 + 参数 + 预览色板。 */
public class ThemeItem {
    public String id;
    public String name;
    public String category;
    public String desc;
    public String videoPath;
    public int style;
    public int widthDp;
    public int sensPct;
    public int brightPct;
    public int speedPct;
    public int[] previewColors;
    public boolean shimmerEnabled = true;
    public boolean musicRhythmEnabled;
    public boolean builtin;
    public boolean applied;

    public ThemeItem() { }

    public ThemeItem(String id, String name, String category, String desc, String videoPath,
                     int style, int widthDp, int sensPct, int brightPct, int speedPct,
                     int[] previewColors, boolean builtin) {
        this(id, name, category, desc, videoPath, style, widthDp, sensPct,
                brightPct, speedPct, previewColors, true, false, builtin);
    }

    public ThemeItem(String id, String name, String category, String desc, String videoPath,
                     int style, int widthDp, int sensPct, int brightPct, int speedPct,
                     int[] previewColors, boolean shimmerEnabled, boolean builtin) {
        this(id, name, category, desc, videoPath, style, widthDp, sensPct,
                brightPct, speedPct, previewColors, shimmerEnabled, false, builtin);
    }

    public ThemeItem(String id, String name, String category, String desc, String videoPath,
                     int style, int widthDp, int sensPct, int brightPct, int speedPct,
                     int[] previewColors, boolean shimmerEnabled, boolean musicRhythmEnabled,
                     boolean builtin) {
        this.id = id;
        this.name = name;
        this.category = category;
        this.desc = desc;
        this.videoPath = videoPath;
        this.style = style;
        this.widthDp = widthDp;
        this.sensPct = sensPct;
        this.brightPct = brightPct;
        this.speedPct = speedPct;
        this.previewColors = previewColors;
        this.shimmerEnabled = shimmerEnabled;
        this.musicRhythmEnabled = musicRhythmEnabled;
        this.builtin = builtin;
    }

    public ThemeItem copy() {
        ThemeItem t = new ThemeItem();
        t.id = id;
        t.name = name;
        t.category = category;
        t.desc = desc;
        t.videoPath = videoPath;
        t.style = style;
        t.widthDp = widthDp;
        t.sensPct = sensPct;
        t.brightPct = brightPct;
        t.speedPct = speedPct;
        t.previewColors = previewColors == null ? null : previewColors.clone();
        t.shimmerEnabled = shimmerEnabled;
        t.musicRhythmEnabled = musicRhythmEnabled;
        t.builtin = builtin;
        t.applied = applied;
        return t;
    }

    /** 预览渐变色板，至少两个颜色；无自定义色板时直接取实时渲染的样式色板。 */
    public int[] colors() {
        if (previewColors != null && previewColors.length >= 2) return previewColors;
        return EdgeGlowRenderer.stylePalette(style);
    }
}

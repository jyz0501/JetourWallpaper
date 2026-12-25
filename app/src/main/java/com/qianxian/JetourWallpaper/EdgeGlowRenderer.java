package com.qianxian.JetourWallpaper;

import android.content.Context;
import android.database.ContentObserver;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.RoundedCorner;
import android.view.WindowInsets;
import android.view.View;

/**
 * 全样式边缘光渲染器，基于 react-native-edge-glow 的 Siri/Gemini 核心架构移植。
 *
 * 所有流光样式共用同一套贴边、无亮珠的管线：
 *   - glowWidth 是「从屏幕边缘向内」的柔光总宽度（px），亮边 borderWidth = glowWidth / 3；
 *   - 12 圈同心低透明度描边覆盖 [0, glowWidth] 的向内区间，
 *     第 i 圈 inset = depth / 2、strokeWidth = depth，外缘严格贴合屏幕边缘；
 *   - 斜向线性渐变沿边框扫掠，叠加呼吸脉动、淡入淡出；
 *   - 可选叠加一层 ShimmerView 风格斜向高光扫掠，与任意基础样式组合；
 *   - 音频只平滑调制整体亮度与色相，不做逐段圆帽短线，因此没有点状亮珠；
 *   - Reduce Motion 开启时扫掠与呼吸固定（p=0.25、breath=1），仅保留淡入淡出。
 */
public final class EdgeGlowRenderer {

    public static final int PRESET_SIRI = 0;
    public static final int PRESET_GEMINI = 1;

    private static final int[] SIRI_COLORS = {
            0xFFFF6AC1, 0xFFA16BFE, 0xFF3B82F6, 0xFF06B6D4
    };
    private static final int[] GEMINI_COLORS = {
            0xFF4285F4, 0xFF9B72CB, 0xFFD96570, 0xFFF9AB00
    };

    /** 非预设样式色板，索引与 AudioVisualizerView.STYLE_* 一致。 */
    private static final int[][] STYLE_COLORS = {
            /* 0 音乐律动 */ { 0xFFFF6AC1, 0xFFA16BFE, 0xFF3B82F6, 0xFF06B6D4 },
            /* 1 彩虹流动 */ { 0xFFFF5A7A, 0xFFFFC857, 0xFF54E3A0, 0xFF4FA8FF, 0xFFB06BFF },
            /* 2 单色呼吸 */ { 0xFF8B5CF6, 0xFF8B5CF6, 0xFF8B5CF6, 0xFF8B5CF6 },
            /* 3 双色彩带 */ { 0xFF3B82F6, 0xFF8B5CF6, 0xFFEC4899, 0xFF3B82F6 },
            /* 4 极光     */ { 0xFF36E6B0, 0xFF26C6DA, 0xFF5C8CFF, 0xFFA86BFF },
            /* 5 霓虹     */ { 0xFFFF2E93, 0xFFB026FF, 0xFF00E5FF, 0xFFFF2E93 },
            /* 6 赛博     */ { 0xFFFF2BD6, 0xFF7B2BFF, 0xFF00F0FF, 0xFFF9F871 },
            /* 7 流光     */ { 0xFFFF6AC1, 0xFFA16BFE, 0xFF3B82F6, 0xFF06B6D4 },
            /* 8 泛光     */ { 0xFFF472B6, 0xFFC084FC, 0xFF60A5FA, 0xFFF9A8D4 },
            /* 9 Siri    */ SIRI_COLORS,
            /* 10 Gemini */ GEMINI_COLORS,
            /* 11 扫光   */ { 0xFFFF6AC1, 0xFFA16BFE, 0xFF3B82F6, 0xFF06B6D4 }
    };
    /** 供主题预览卡片使用：返回与实时渲染完全一致的样式色板。 */
    public static int[] stylePalette(int style) {
        if (style < 0 || style >= STYLE_COLORS.length) return SIRI_COLORS;
        return STYLE_COLORS[style];
    }

    /** 各样式扫掠一圈的基准时长（ms）。 */
    private static final long[] STYLE_SWEEP_MS = {
            2600L, 3200L, 2200L, 2800L, 4200L, 2000L, 2400L, 1700L, 3400L,
            2600L, 2600L, 2000L
    };
    /** 各样式呼吸脉动周期（ms）。 */
    private static final long[] STYLE_PULSE_MS = {
            1600L, 2400L, 1600L, 2000L, 2800L, 1400L, 1800L, 1600L, 2400L,
            1600L, 1600L, 2400L
    };
    /** 各样式呼吸最低透明度系数。 */
    private static final float[] STYLE_PULSE_MIN = {
            0.55f, 0.75f, 0.35f, 0.55f, 0.60f, 0.62f, 0.55f, 0.45f, 0.65f,
            0.35f, 1f, 0.85f
    };
    /** 各样式 12 圈叠加的目标柔光不透明度。 */
    private static final float[] STYLE_GLOW_OPACITY = {
            0.58f, 0.60f, 0.52f, 0.62f, 0.58f, 0.68f, 0.64f, 0.66f, 0.74f,
            0.58f, 0.58f, 0.82f
    };
    /** 各样式音频响应强度。 */
    private static final float[] STYLE_AUDIO_GAIN = {
            0.55f, 0.38f, 0.42f, 0.45f, 0.35f, 0.50f, 0.52f, 0.58f, 0.48f,
            0f, 0f, 0.35f
    };

    /** ShimmerView 默认高光带颜色分布：透明 → 高光平台 → 硬边收尾 → 透明。 */
    private static final float[] SHIMMER_POSITIONS = { 0f, 0.5f, 0.51f, 1f };
    private static final int[] SHIMMER_COLORS = {
            0x00FFFFFF, 0x9AFFFFFF, 0x9AFFFFFF, 0x00FFFFFF
    };
    /** 叠加在基础样式之上时的高光强度，避免与底色叠加过曝。 */
    private static final float SHIMMER_OVERLAY_OPACITY = 0.72f;
    private static final float SHIMMER_OVERLAY_GAIN = 0.55f;

    private static final long SWEEP_MS = 2600L;
    private static final long PULSE_MS = 1600L;
    private static final float PULSE_MIN_OPACITY = 0.35f;
    private static final float GLOW_OPACITY = 0.58f;
    private static final int GLOW_SMOOTHNESS = 12;
    private static final long FADE_IN_MS = 180L;
    private static final long FADE_OUT_MS = 260L;

    private final Context context;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final int[] siriLooped = withLoopColor(SIRI_COLORS);
    private final int[] geminiLooped = withLoopColor(GEMINI_COLORS);
    private final int[] dynamicColors = new int[5];
    private final int[] shimmerColors = new int[4];
    private static final float[] hsvScratch = new float[3];
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private int preset = PRESET_SIRI;
    private int style = AudioVisualizerView.STYLE_DEFAULT;
    /** glowWidth：从屏幕边缘向内的柔光总宽度（px）。 */
    private float glowWidth = 36f;
    private float cornerRadius = 0f;
    private float sensitivity = 2.5f;
    private float flowSpeed = 0.5f;
    private boolean active = true;
    private boolean shimmerEnabled = false;
    private boolean reduceMotion = false;
    private ContentObserver reduceMotionObserver;

    // 音频平滑状态（仅在 UI 线程更新）
    private float targetLevel = 0f;
    private float targetBeat = 0f;
    private float targetHue = 210f;
    private float smoothLevel = 0f;
    private float smoothBeat = 0f;
    private float smoothHue = 210f;

    private long lastDrawTs = 0L;
    private float sweepPhase = 0f;
    private float pulsePhase = 0f;

    private float fadeOpacity = 0f;
    private float fadeStartOpacity = 0f;
    private boolean fadeTargetOn = true;
    private long fadeAnchorTs = 0L;
    private long fadeDurationMs = FADE_IN_MS;

    public EdgeGlowRenderer(Context context) {
        this.context = context.getApplicationContext();
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        long now = System.currentTimeMillis();
        fadeStartOpacity = 0f;
        fadeTargetOn = true;
        fadeAnchorTs = now;
        fadeDurationMs = FADE_IN_MS;
        updateReduceMotion();
    }

    private static int[] withLoopColor(int[] colors) {
        int[] looped = new int[colors.length + 1];
        System.arraycopy(colors, 0, looped, 0, colors.length);
        looped[colors.length] = colors[0];
        return looped;
    }

    private static float hueDelta(float from, float to) {
        float d = (to - from) % 360f;
        if (d > 180f) d -= 360f;
        else if (d < -180f) d += 360f;
        return d;
    }

    private static int hsvColor(float hue, float sat, float val) {
        hsvScratch[0] = ((hue % 360f) + 360f) % 360f;
        hsvScratch[1] = Math.max(0f, Math.min(1f, sat));
        hsvScratch[2] = Math.max(0f, Math.min(1f, val));
        return Color.HSVToColor(hsvScratch);
    }

    private static int mixWhite(int argb, float whiteWeight) {
        float k = 1f - whiteWeight;
        int r = (int) (((argb >> 16) & 0xFF) * k + 255f * whiteWeight);
        int g = (int) (((argb >> 8) & 0xFF) * k + 255f * whiteWeight);
        int b = (int) ((argb & 0xFF) * k + 255f * whiteWeight);
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    public void setPreset(int p) {
        preset = p;
    }

    public void setStyle(int s) {
        style = s;
    }

    /** 设置是否在所有样式之上叠加斜向高光扫掠。 */
    public void setShimmerEnabled(boolean on) {
        shimmerEnabled = on;
    }

    /** 设置从屏幕边缘向内的柔光总宽度（px）；亮边宽度按比例推导。 */
    public void setGlowWidth(float px) {
        glowWidth = Math.max(1f, px);
    }

    public void setCornerRadius(float px) {
        cornerRadius = Math.max(0f, px);
    }

    public void setSensitivity(float s) {
        sensitivity = Math.max(0.1f, s);
    }

    /** 设置扫掠速度（圈/秒，0.02 ~ 3.0）。 */
    public void setFlowSpeed(float lapsPerSec) {
        flowSpeed = Math.max(0.02f, Math.min(3.0f, lapsPerSec));
    }

    /** 接收一帧音频特征值（由 UI 线程按帧率调用）。 */
    public void setAudio(float level, float beat, float hue, float centroid) {
        targetLevel = level;
        targetBeat = beat;
        targetHue = hue;
    }

    public void setActive(boolean on, long now) {
        if (active == on) return;
        active = on;
        fadeStartOpacity = fadeOpacity;
        fadeTargetOn = on;
        fadeAnchorTs = now;
        fadeDurationMs = on ? FADE_IN_MS : FADE_OUT_MS;
    }

    public boolean isVisibleOrFading() {
        return active || fadeOpacity > 0.001f;
    }

    public void registerReduceMotionObserver() {
        updateReduceMotion();
        if (reduceMotionObserver != null) return;
        reduceMotionObserver = new ContentObserver(mainHandler) {
            @Override public void onChange(boolean selfChange, Uri uri) {
                updateReduceMotion();
            }
        };
        context.getContentResolver().registerContentObserver(
                Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE),
                false, reduceMotionObserver);
    }

    public void unregisterReduceMotionObserver() {
        if (reduceMotionObserver != null) {
            context.getContentResolver().unregisterContentObserver(reduceMotionObserver);
            reduceMotionObserver = null;
        }
    }

    private void updateReduceMotion() {
        try {
            float scale = Settings.Global.getFloat(context.getContentResolver(),
                    Settings.Global.ANIMATOR_DURATION_SCALE, 1f);
            reduceMotion = scale == 0f;
        } catch (Throwable ignored) {
            reduceMotion = false;
        }
    }

    /** 读取屏幕物理圆角（Android 12+），旧版或方屏回退 0。 */
    public static float resolveCornerRadius(View host) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            WindowInsets insets = host.getRootWindowInsets();
            if (insets != null) {
                int r = 0;
                RoundedCorner[] cs = {
                        insets.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT),
                        insets.getRoundedCorner(RoundedCorner.POSITION_TOP_RIGHT),
                        insets.getRoundedCorner(RoundedCorner.POSITION_BOTTOM_LEFT),
                        insets.getRoundedCorner(RoundedCorner.POSITION_BOTTOM_RIGHT)
                };
                for (RoundedCorner c : cs) {
                    if (c != null) r = Math.max(r, c.getRadius());
                }
                return r;
            }
        }
        return 0f;
    }

    /** 按当前样式返回循环渐变色板（末尾追加首色，保证循环无缝）。 */
    private int[] colorsForStyle() {
        boolean preset = (style == AudioVisualizerView.STYLE_SIRI_GLOW
                || style == AudioVisualizerView.STYLE_GEMINI_GLOW);
        if (preset) {
            return style == AudioVisualizerView.STYLE_GEMINI_GLOW
                    ? geminiLooped : siriLooped;
        }
        switch (style) {
            case AudioVisualizerView.STYLE_SPECTRUM: {
                float h = smoothHue;
                dynamicColors[0] = hsvColor(h, 0.88f, 1f);
                dynamicColors[1] = hsvColor(h + 75f, 0.88f, 1f);
                dynamicColors[2] = hsvColor(h + 150f, 0.88f, 1f);
                dynamicColors[3] = hsvColor(h + 225f, 0.88f, 1f);
                dynamicColors[4] = dynamicColors[0];
                return dynamicColors;
            }
            case AudioVisualizerView.STYLE_SINGLE: {
                int c = hsvColor(smoothHue, 0.72f, 1f);
                dynamicColors[0] = c;
                dynamicColors[1] = c;
                dynamicColors[2] = c;
                dynamicColors[3] = c;
                dynamicColors[4] = c;
                return dynamicColors;
            }
            case AudioVisualizerView.STYLE_DUAL: {
                int c1 = hsvColor(smoothHue, 0.85f, 1f);
                int c2 = hsvColor(smoothHue + 65f, 0.85f, 1f);
                dynamicColors[0] = c1;
                dynamicColors[1] = c1;
                dynamicColors[2] = c2;
                dynamicColors[3] = c2;
                dynamicColors[4] = c1;
                return dynamicColors;
            }
            default: {
                int[] cs = STYLE_COLORS[style];
                int[] looped = new int[cs.length + 1];
                System.arraycopy(cs, 0, looped, 0, cs.length);
                looped[cs.length] = cs[0];
                return looped;
            }
        }
    }

    /** 按音频色相生成 ShimmerView 风格的「透明 → 高光平台 → 硬边收尾 → 透明」色板。 */
    private int[] tintedShimmerColors() {
        int bright = mixWhite(hsvColor(smoothHue, 0.72f, 1f), 0.72f);
        shimmerColors[0] = bright & 0x00FFFFFF;
        shimmerColors[1] = (0x9A << 24) | (bright & 0x00FFFFFF);
        shimmerColors[2] = shimmerColors[1];
        shimmerColors[3] = shimmerColors[0];
        return shimmerColors;
    }

    /** 按 Siri 的 12 圈同心贴边描边 + 亮边绘制一层边缘光。 */
    private void drawGlowLayers(Canvas canvas, float w, float h, Shader shader,
                                float glowOpacity, float master) {
        paint.setShader(shader);
        float borderWidth = glowWidth / 3f;
        float clamped = Math.min(Math.max(glowOpacity, 0f), 0.98f);
        float perLayer = 1f - (float) Math.pow(1f - clamped, 1.0 / GLOW_SMOOTHNESS);
        int layerAlpha = Math.min(255, (int) (255f * perLayer * master));

        if (layerAlpha > 0) {
            for (int i = 0; i < GLOW_SMOOTHNESS; i++) {
                float depth = glowWidth * (i + 1) / (float) GLOW_SMOOTHNESS;
                float inset = depth / 2f;
                float r = Math.max(cornerRadius - inset, 0f);
                rect.set(inset, inset, w - inset, h - inset);
                paint.setStrokeWidth(depth);
                paint.setAlpha(layerAlpha);
                canvas.drawRoundRect(rect, r, r, paint);
            }
        }

        float bi = borderWidth / 2f;
        rect.set(bi, bi, w - bi, h - bi);
        paint.setStrokeWidth(borderWidth);
        paint.setAlpha(Math.min(255, (int) (255f * master)));
        canvas.drawRoundRect(rect, cornerRadius, cornerRadius, paint);
        paint.setShader(null);
    }

    /** 在所有基础样式之上叠加一层 ShimmerView 风格斜向高光扫掠。 */
    private void drawShimmerLayer(Canvas canvas, float w, float h, float p, float master) {
        // ShimmerView 核心：LinearGradient(0,0,bandW,slope*bandW) + Matrix.setTranslate(value, slope*value)
        // 等价展开为逐帧平移渐变端点，规避车机硬件加速下 setLocalMatrix 不刷新的问题
        float bandW = w / 3f;
        float slope = h / w;
        float value = -2f * bandW + p * (w + 4f * bandW);
        Shader shimmer = new LinearGradient(
                value, slope * value,
                value + bandW, slope * (value + bandW),
                reduceMotion ? SHIMMER_COLORS : tintedShimmerColors(),
                SHIMMER_POSITIONS, Shader.TileMode.CLAMP);
        drawGlowLayers(canvas, w, h, shimmer,
                SHIMMER_OVERLAY_OPACITY, master * SHIMMER_OVERLAY_GAIN);
    }

    public void draw(Canvas canvas, float w, float h, long now, float brightness) {
        float t = fadeDurationMs <= 0L ? 1f
                : Math.min(1f, (now - fadeAnchorTs) / (float) fadeDurationMs);
        fadeOpacity = fadeStartOpacity + ((fadeTargetOn ? 1f : 0f) - fadeStartOpacity) * t;
        if (fadeOpacity <= 0.001f) return;

        // 兼容旧版「扫光」样式值：等价于流光色板 + 独立扫光开关
        if (style == AudioVisualizerView.STYLE_SHIMMER) {
            style = AudioVisualizerView.STYLE_FLOWING;
            shimmerEnabled = true;
        }

        boolean preset = (style == AudioVisualizerView.STYLE_SIRI_GLOW
                || style == AudioVisualizerView.STYLE_GEMINI_GLOW);
        long sweepMs = preset ? SWEEP_MS : STYLE_SWEEP_MS[style];
        long pulseMs = preset ? PULSE_MS : STYLE_PULSE_MS[style];
        float pulseMin = preset
                ? (style == AudioVisualizerView.STYLE_SIRI_GLOW ? PULSE_MIN_OPACITY : 1f)
                : STYLE_PULSE_MIN[style];
        float glowOpacity = preset ? GLOW_OPACITY : STYLE_GLOW_OPACITY[style];

        long dt = lastDrawTs == 0L ? 33L : Math.min(120L, now - lastDrawTs);
        lastDrawTs = now;
        float sec = dt / 1000f;

        if (reduceMotion) {
            sweepPhase = 0.25f;
            pulsePhase = 0f;
            smoothLevel = 0f;
            smoothBeat = 0f;
        } else {
            float speedFactor = Math.max(0.2f, Math.min(3f, flowSpeed / 0.5f));
            sweepPhase = (sweepPhase + sec * speedFactor / (sweepMs / 1000f)) % 1f;
            pulsePhase = (pulsePhase + sec / (pulseMs / 1000f)) % 1f;
            float atk = Math.min(1f, dt / 140f);
            float rel = Math.min(1f, dt / 280f);
            smoothLevel += (targetLevel - smoothLevel) * (targetLevel > smoothLevel ? atk : rel);
            smoothBeat += (targetBeat - smoothBeat) * (targetBeat > smoothBeat ? atk : rel);
            smoothHue += hueDelta(smoothHue, targetHue) * Math.min(1f, dt / 300f);
        }

        float breath = 1f;
        if (!reduceMotion && pulseMin < 1f) {
            float tri = pulsePhase < 0.5f ? pulsePhase * 2f : (1f - pulsePhase) * 2f;
            float eased = tri * tri * (3f - 2f * tri);
            breath = 1f - (1f - pulseMin) * eased;
        }

        float audioGain = 1f;
        if (!preset && !reduceMotion) {
            float audio = Math.min(1f,
                    smoothLevel * sensitivity * 0.55f + smoothBeat * 0.30f);
            audioGain = 0.78f + STYLE_AUDIO_GAIN[style] * audio;
        }
        float master = fadeOpacity * breath * brightness * audioGain;

        float p = sweepPhase;
        float x1 = (-0.6f + p * 2f) * w;
        float y1 = (1.4f - p * 2f) * h;
        float x2 = (0.4f + p * 2f) * w;
        float y2 = (2.4f - p * 2f) * h;
        drawGlowLayers(canvas, w, h,
                new LinearGradient(x1, y1, x2, y2, colorsForStyle(), null, Shader.TileMode.CLAMP),
                glowOpacity, master);

        if (shimmerEnabled) {
            drawShimmerLayer(canvas, w, h, p, master);
        }
    }
}

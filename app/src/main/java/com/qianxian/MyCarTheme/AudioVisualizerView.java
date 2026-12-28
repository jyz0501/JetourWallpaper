package com.qianxian.MyCarTheme;

import android.content.Context;
import android.graphics.Canvas;
import android.util.AttributeSet;
import android.view.View;

/**
 * 边缘光与音乐可视化渲染层。
 *
 * 样式分为两类：
 *   - 流光边框类：由 {@link EdgeGlowRenderer} 绘制 12 圈同心贴边柔光，叠加扫光默认开启，
 *     音乐律动作为可选叠加参数；
 *   - 音乐可视化类：由 {@link MusicVisualRenderer} 沿屏幕边缘绘制频谱柱、环形频谱、
 *     波形示波与粒子律动，并辅以低强度贴边底色。
 * 均不使用点状亮珠，且不遮挡桌面中部内容。
 */
public class AudioVisualizerView extends View {

    /** 流光边框类（沿用历史索引，保证旧配置与已保存主题兼容）。 */
    public static final int STYLE_SINGLE_BREATH = 2;
    public static final int STYLE_MULTI_BREATH  = 7;
    public static final int STYLE_SIRI_GLOW     = 9;
    /** 音乐可视化类。 */
    public static final int STYLE_VIS_SPECTRUM  = 20;
    public static final int STYLE_VIS_RADIAL    = 21;
    public static final int STYLE_VIS_WAVE      = 22;
    public static final int STYLE_VIS_PARTICLES = 23;
    public static final int STYLE_DEFAULT       = STYLE_SIRI_GLOW;

    /** 以下常量仅用于旧配置兼容，不再作为可选样式展示。 */
    public static final int STYLE_SPECTRUM    = 0;
    public static final int STYLE_RAINBOW     = 1;
    public static final int STYLE_SINGLE      = STYLE_SINGLE_BREATH;
    public static final int STYLE_DUAL        = 3;
    public static final int STYLE_AURORA      = 4;
    public static final int STYLE_NEON        = 5;
    public static final int STYLE_CYBER       = 6;
    public static final int STYLE_FLOWING     = STYLE_MULTI_BREATH;
    public static final int STYLE_BLOOM       = 8;
    public static final int STYLE_GEMINI_GLOW = 10;
    public static final int STYLE_SHIMMER     = 11;
    public static final int STYLE_COUNT       = 24;

    /** 是否属于音乐可视化类样式。 */
    public static boolean isVisualizerStyle(int style) {
        return style >= STYLE_VIS_SPECTRUM && style <= STYLE_VIS_PARTICLES;
    }

    /** 将历史样式值收敛到当前支持的两类共七种样式。 */
    public static int normalizeStyle(int style) {
        if (style == STYLE_SINGLE_BREATH || style == STYLE_MULTI_BREATH
                || style == STYLE_SIRI_GLOW || isVisualizerStyle(style)) return style;
        if (style == STYLE_GEMINI_GLOW) return STYLE_SIRI_GLOW;
        return STYLE_MULTI_BREATH;
    }

    /** 目标渲染帧率，省电且足够跟手。 */
    private static final long FRAME_MS = 33L;

    private final EdgeGlowRenderer edgeGlow = new EdgeGlowRenderer(getContext());
    private final MusicVisualRenderer musicVisual = new MusicVisualRenderer();
    private boolean framePosted = false;
    private final Runnable frameTick = new Runnable() {
        @Override public void run() {
            framePosted = false;
            invalidate();
        }
    };

    private boolean enabled = true;
    private float brightnessFactor = 1.0f;
    private float glowWidthPx = 12f;
    private float sensitivity = 2.0f;
    private float flowSpeed = 0.5f;
    private int currentStyle = STYLE_DEFAULT;
    private long lastDataTs = 0L;

    // 音频特征（可能由非 UI 线程写入）
    private volatile float aLevel = 0f;
    private volatile float aBeat = 0f;
    private volatile float aBass = 0f;
    private volatile float aMid = 0f;
    private volatile float aTreble = 0f;
    private volatile float aHue = 210f;
    private volatile float aCentroid = 0.4f;
    private volatile float[] aBands = new float[AudioAnalyzer.BANDS];

    public AudioVisualizerView(Context ctx) {
        super(ctx);
        init();
    }

    public AudioVisualizerView(Context ctx, AttributeSet attrs) {
        super(ctx, attrs);
        init();
    }

    private void init() {
        setClickable(false);
        setFocusable(false);
        edgeGlow.setGlowWidth(12f);
        edgeGlow.setActive(enabled, System.currentTimeMillis());
    }

    private void scheduleFrame(long delayMs) {
        if (framePosted) return;
        framePosted = true;
        postDelayed(frameTick, delayMs);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        edgeGlow.registerReduceMotionObserver();
        edgeGlow.setCornerRadius(EdgeGlowRenderer.resolveCornerRadius(this));
        edgeGlow.setActive(enabled, System.currentTimeMillis());
        scheduleFrame(0L);
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        edgeGlow.unregisterReduceMotionObserver();
        removeCallbacks(frameTick);
        framePosted = false;
    }

    // ==================== 对外接口 ====================

    public void setFlowWidth(float pxValue) {
        glowWidthPx = Math.max(2f, pxValue);
        edgeGlow.setGlowWidth(glowWidthPx);
        invalidate();
    }

    public void setSensitivity(float s) {
        sensitivity = Math.max(0.1f, s);
        edgeGlow.setSensitivity(sensitivity);
    }

    public void setEnabled2(boolean e) {
        this.enabled = e;
        edgeGlow.setActive(e, System.currentTimeMillis());
        invalidate();
        scheduleFrame(0L);
    }

    public void setStyle(int s) {
        currentStyle = normalizeStyle(s);
        edgeGlow.setStyle(currentStyle);
        musicVisual.setStyle(currentStyle);
        invalidate();
        scheduleFrame(0L);
    }

    public void setBrightness(float f) {
        this.brightnessFactor = Math.max(0.1f, Math.min(2.0f, f));
        invalidate();
    }

    /** 设置流光跑动速度（圈/秒，0.02 ~ 3.0）。 */
    public void setFlowSpeed(float lapsPerSec) {
        flowSpeed = Math.max(0.02f, Math.min(3.0f, lapsPerSec));
        edgeGlow.setFlowSpeed(flowSpeed);
        invalidate();
    }

    /** 设置是否在流光边框类样式之上叠加斜向高光扫掠。 */
    public void setShimmerEnabled(boolean on) {
        edgeGlow.setShimmerEnabled(on && !isVisualizerStyle(currentStyle));
        invalidate();
    }

    /** 设置是否在流光边框类样式之上叠加音乐律动效果。 */
    public void setMusicRhythmEnabled(boolean on) {
        edgeGlow.setMusicRhythmEnabled(on && !isVisualizerStyle(currentStyle));
        invalidate();
    }

    /** 接收一帧完整音频特征（可能在非 UI 线程）。 */
    public void onFrame(AudioFrame f) {
        if (!enabled || f == null) return;
        aLevel = f.level;
        aBeat = f.beat;
        aBass = f.bass;
        aMid = f.mid;
        aTreble = f.treble;
        aHue = f.hue;
        aCentroid = f.centroid;
        aBands = f.bands;
        lastDataTs = System.currentTimeMillis();
        // 不在这里 postInvalidate：统一由 30fps 帧循环驱动，避免音频高频回调造成空帧闪烁
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        edgeGlow.setCornerRadius(EdgeGlowRenderer.resolveCornerRadius(this));
        scheduleFrame(0L);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        long now = System.currentTimeMillis();
        if (!enabled && !edgeGlow.isVisibleOrFading()) return;

        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) {
            scheduleFrame(FRAME_MS);
            return;
        }

        boolean idle = (now - lastDataTs) > 1200L || aLevel < 0.015f;
        boolean visual = isVisualizerStyle(currentStyle);
        float level = idle ? 0f : aLevel;
        float beat = idle ? 0f : aBeat;
        edgeGlow.setAudio(level, beat, aHue, aCentroid);
        // 可视化类仅保留低强度贴边底色，主视觉由 MusicVisualRenderer 绘制
        edgeGlow.draw(canvas, w, h, now, brightnessFactor * (visual ? 0.45f : 1f));
        if (visual) {
            musicVisual.setAudio(level, beat,
                    idle ? 0f : aBass, idle ? 0f : aMid, idle ? 0f : aTreble,
                    aHue, idle ? null : aBands, sensitivity, now);
            musicVisual.draw(canvas, w, h, now, brightnessFactor,
                    glowWidthPx * 6.5f, flowSpeed, edgeGlow.isReduceMotion());
        }
        scheduleFrame(FRAME_MS);
    }
}

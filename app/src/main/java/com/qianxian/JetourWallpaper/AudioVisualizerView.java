package com.qianxian.JetourWallpaper;

import android.content.Context;
import android.graphics.Canvas;
import android.util.AttributeSet;
import android.view.View;

/**
 * 流光边缘光渲染层。
 *
 * 所有样式统一由 {@link EdgeGlowRenderer} 绘制：12 圈同心低透明度描边从屏幕边缘向内
 * 铺出柔光，渐变沿边框持续扫掠，音频只平滑调制整体亮度与色相。
 * 不再使用逐段圆帽短线与粒子，因此不会出现点状亮珠，且「向内宽度」始终贴边。
 */
public class AudioVisualizerView extends View {

    public static final int STYLE_SPECTRUM = 0;
    public static final int STYLE_RAINBOW  = 1;
    public static final int STYLE_SINGLE   = 2;
    public static final int STYLE_DUAL     = 3;
    public static final int STYLE_AURORA   = 4;
    public static final int STYLE_NEON     = 5;
    public static final int STYLE_CYBER    = 6;
    public static final int STYLE_FLOWING  = 7;
    public static final int STYLE_BLOOM    = 8;
    public static final int STYLE_SIRI_GLOW = 9;
    public static final int STYLE_GEMINI_GLOW = 10;
    /** 已拆为独立扫光开关；保留常量仅用于旧配置兼容。 */
    public static final int STYLE_SHIMMER   = 11;
    public static final int STYLE_COUNT    = 12;
    public static final int STYLE_DEFAULT  = STYLE_SIRI_GLOW;

    /** 目标渲染帧率，省电且足够跟手。 */
    private static final long FRAME_MS = 33L;

    private final EdgeGlowRenderer edgeGlow = new EdgeGlowRenderer(getContext());
    private boolean framePosted = false;
    private final Runnable frameTick = new Runnable() {
        @Override public void run() {
            framePosted = false;
            invalidate();
        }
    };

    private boolean enabled = true;
    private float brightnessFactor = 1.0f;
    private long lastDataTs = 0L;

    // 音频特征（可能由非 UI 线程写入）
    private volatile float aLevel = 0f;
    private volatile float aBeat = 0f;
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
        edgeGlow.setGlowWidth(Math.max(2f, pxValue));
        invalidate();
    }

    public void setSensitivity(float s) {
        edgeGlow.setSensitivity(Math.max(0.1f, s));
    }

    public void setEnabled2(boolean e) {
        this.enabled = e;
        edgeGlow.setActive(e, System.currentTimeMillis());
        invalidate();
        scheduleFrame(0L);
    }

    public void setStyle(int s) {
        if (s < 0 || s >= STYLE_COUNT) s = STYLE_DEFAULT;
        edgeGlow.setStyle(s);
        edgeGlow.setPreset(s == STYLE_GEMINI_GLOW
                ? EdgeGlowRenderer.PRESET_GEMINI : EdgeGlowRenderer.PRESET_SIRI);
        invalidate();
        scheduleFrame(0L);
    }

    public void setBrightness(float f) {
        this.brightnessFactor = Math.max(0.1f, Math.min(2.0f, f));
        invalidate();
    }

    /** 设置流光跑动速度（圈/秒，0.02 ~ 3.0）。 */
    public void setFlowSpeed(float lapsPerSec) {
        edgeGlow.setFlowSpeed(lapsPerSec);
        invalidate();
    }

    /** 设置是否在所有样式之上叠加斜向高光扫掠。 */
    public void setShimmerEnabled(boolean on) {
        edgeGlow.setShimmerEnabled(on);
        invalidate();
    }

    /** 接收一帧完整音频特征（可能在非 UI 线程）。 */
    public void onFrame(AudioFrame f) {
        if (!enabled || f == null) return;
        aLevel = f.level;
        aBeat = f.beat;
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
        edgeGlow.setAudio(idle ? 0f : aLevel, idle ? 0f : aBeat, aHue, aCentroid);
        edgeGlow.draw(canvas, w, h, now, brightnessFactor);
        scheduleFrame(FRAME_MS);
    }
}

package com.qianxian.MyCarTheme;

import android.content.Context;
import android.graphics.Canvas;
import android.util.AttributeSet;
import android.view.View;

public class AudioVisualizerView extends View {

    public static final int STYLE_SINGLE_BREATH = 2;
    public static final int STYLE_MULTI_BREATH  = 7;
    public static final int STYLE_SIRI_GLOW     = 9;
    public static final int STYLE_VIS_SPECTRUM  = 20;
    public static final int STYLE_VIS_RADIAL    = 21;
    public static final int STYLE_VIS_WAVE      = 22;
    public static final int STYLE_VIS_PARTICLES = 23;
    public static final int STYLE_DEFAULT       = STYLE_SIRI_GLOW;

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

    public static boolean isVisualizerStyle(int style) {
        return style >= STYLE_VIS_SPECTRUM && style <= STYLE_VIS_PARTICLES;
    }

    public static int normalizeStyle(int style) {
        if (style == STYLE_SINGLE_BREATH || style == STYLE_MULTI_BREATH
                || style == STYLE_SIRI_GLOW || isVisualizerStyle(style)) return style;
        if (style == STYLE_GEMINI_GLOW) return STYLE_SIRI_GLOW;
        return STYLE_MULTI_BREATH;
    }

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

    public void setFlowSpeed(float lapsPerSec) {
        flowSpeed = Math.max(0.02f, Math.min(3.0f, lapsPerSec));
        edgeGlow.setFlowSpeed(flowSpeed);
        invalidate();
    }

    public void setShimmerEnabled(boolean on) {
        edgeGlow.setShimmerEnabled(on && !isVisualizerStyle(currentStyle));
        invalidate();
    }

    public void setMusicRhythmEnabled(boolean on) {
        edgeGlow.setMusicRhythmEnabled(on && !isVisualizerStyle(currentStyle));
        invalidate();
    }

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

package com.qianxian.MyCarTheme;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;

/**
 * 音乐可视化类效果渲染器：频谱柱、环形频谱、波形示波、粒子律动。
 *
 * 所有效果沿屏幕边缘展开，不遮挡桌面中部内容与 widget；不使用点状亮珠，
 * 以柔光条带、连续曲线与切向光带呈现随音乐起伏的视觉反馈。
 */
public final class MusicVisualRenderer {

    private static final int STREAK_COUNT = 36;
    private static final int WAVE_SAMPLES = 48;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF rect = new RectF();
    private final float[] smooth = new float[AudioAnalyzer.BANDS];
    private final float[] peaks = new float[AudioAnalyzer.BANDS];
    private final int[] gradientColors = new int[5];
    private final float[] streakPos = new float[STREAK_COUNT];
    private final float[] streakSpeed = new float[STREAK_COUNT];
    private final float[] streakSide = new float[STREAK_COUNT];
    private final float[] streakPhase = new float[STREAK_COUNT];
    private final float[] perimeter = new float[4];
    private static final float[] hsvScratch = new float[3];

    private long lastTs = 0L;
    private long lastDrawTs = 0L;
    private float smoothLevel = 0f;
    private float smoothBeat = 0f;
    private float smoothHue = 210f;
    private float sweep = 0f;

    public MusicVisualRenderer() {
        for (int i = 0; i < STREAK_COUNT; i++) {
            streakPos[i] = (i * 0.6180339887f) % 1f;
            streakSpeed[i] = 0.08f + ((i * 37) % 11) * 0.012f;
            streakSide[i] = i % 4;
            streakPhase[i] = (i * 0.381966f) % 1f;
        }
    }

    /** 接收一帧音频特征（UI 线程调用，idle 时传 0 与 null）。 */
    public void setAudio(float level, float beat, float bass, float mid, float treble,
                         float hue, float[] bands, float sensitivity, long now) {
        long dt = lastTs == 0L ? 33L : Math.min(120L, now - lastTs);
        lastTs = now;
        float sec = dt / 1000f;
        float atk = Math.min(1f, dt / 110f);
        float rel = Math.min(1f, dt / 260f);

        smoothLevel += (level - smoothLevel) * (level > smoothLevel ? atk : rel);
        smoothBeat += (beat - smoothBeat) * (beat > smoothBeat ? atk : rel);
        smoothHue += hueDelta(smoothHue, hue) * Math.min(1f, dt / 300f);
        sweep = (sweep + sec * (0.35f + smoothLevel * 0.9f + smoothBeat * 0.6f)) % 1f;

        float gain = 0.55f + sensitivity * 0.45f;
        for (int i = 0; i < smooth.length; i++) {
            float target = bands == null ? 0f : Math.min(1f, bands[i] * gain);
            smooth[i] += (target - smooth[i]) * (target > smooth[i] ? atk : rel);
            peaks[i] = Math.max(smooth[i], peaks[i] - sec * 0.55f);
        }
        // 低频 / 中频 / 高频轻微补偿，让不同曲风都有明显层次
        boost(0, 4, bass * 0.25f * gain);
        boost(4, 11, mid * 0.15f * gain);
        boost(11, smooth.length, treble * 0.20f * gain);
    }

    private void boost(int from, int to, float amount) {
        for (int i = from; i < to && i < smooth.length; i++) {
            smooth[i] = Math.min(1f, smooth[i] + amount * smooth[i]);
        }
    }

    private static float hueDelta(float from, float to) {
        float d = (to - from) % 360f;
        if (d > 180f) d -= 360f;
        else if (d < -180f) d += 360f;
        return d;
    }

    private int hsvColor(float hue, float sat, float val, int alpha) {
        hsvScratch[0] = ((hue % 360f) + 360f) % 360f;
        hsvScratch[1] = Math.max(0f, Math.min(1f, sat));
        hsvScratch[2] = Math.max(0f, Math.min(1f, val));
        return Color.HSVToColor(alpha, hsvScratch);
    }

    private Shader edgeShader(float w, float alpha) {
        int a = Math.max(0, Math.min(255, (int) (255f * alpha)));
        for (int i = 0; i < 5; i++) {
            gradientColors[i] = hsvColor(smoothHue + i * 52f, 0.86f, 1f, a);
        }
        return new LinearGradient(0f, 0f, w, 0f, gradientColors, null, Shader.TileMode.CLAMP);
    }

    public void draw(Canvas canvas, float w, float h, long now, float master,
                     float depth, float speed, boolean reduceMotion) {
        if (master <= 0.001f) return;
        long dt = lastDrawTs == 0L ? 33L : Math.min(120L, now - lastDrawTs);
        lastDrawTs = now;
        float d = Math.max(36f, Math.min(Math.min(w, h) * 0.22f, depth));
        int style = currentStyle;
        if (style == AudioVisualizerView.STYLE_VIS_SPECTRUM) {
            drawSpectrum(canvas, w, h, d, master);
        } else if (style == AudioVisualizerView.STYLE_VIS_RADIAL) {
            drawRadial(canvas, w, h, d, master, reduceMotion);
        } else if (style == AudioVisualizerView.STYLE_VIS_WAVE) {
            drawWave(canvas, w, h, d, master, speed, reduceMotion);
        } else if (style == AudioVisualizerView.STYLE_VIS_PARTICLES) {
            drawParticles(canvas, w, h, d, master, speed, reduceMotion, dt / 1000f);
        }
    }

    private int currentStyle = AudioVisualizerView.STYLE_VIS_SPECTRUM;

    public void setStyle(int style) {
        currentStyle = style;
    }

    /** 频谱柱：沿上下边缘对称生长的柔和频带柱，带缓慢回落的峰值线。 */
    private void drawSpectrum(Canvas canvas, float w, float h, float d, float master) {
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(edgeShader(w, Math.min(1f, master)));
        int n = smooth.length;
        float barW = w / n;
        for (int edge = 0; edge < 2; edge++) {
            float alphaScale = edge == 0 ? 0.72f : 0.40f;
            float baseY = edge == 0 ? h : 0f;
            float sign = edge == 0 ? -1f : 1f;
            for (int i = 0; i < n; i++) {
                float e = smooth[i];
                if (e < 0.02f) continue;
                paint.setAlpha((int) (210f * alphaScale * (0.35f + 0.65f * e)));
                float barH = d * (0.10f + 0.90f * e);
                float x = i * barW + barW * 0.16f;
                float bw = barW * 0.68f;
                rect.set(x, Math.min(baseY, baseY + sign * barH),
                        x + bw, Math.max(baseY, baseY + sign * barH));
                canvas.drawRoundRect(rect, bw * 0.35f, bw * 0.35f, paint);

                float peakY = baseY + sign * d * peaks[i];
                paint.setAlpha((int) (120f * alphaScale));
                rect.set(x, Math.min(peakY, peakY + sign * 2.5f),
                        x + bw, Math.max(peakY, peakY + sign * 2.5f));
                canvas.drawRect(rect, paint);
            }
        }
        paint.setShader(null);
    }

    /** 环形频谱：沿屏幕四边构成贴边环，频段能量以法向光条向环内伸展。 */
    private void drawRadial(Canvas canvas, float w, float h, float d, float master,
                            boolean reduceMotion) {
        float inset = Math.max(6f, d * 0.14f);
        paint.setStyle(Paint.Style.STROKE);
        paint.setShader(edgeShader(w, Math.min(1f, master)));
        paint.setStrokeCap(Paint.Cap.BUTT);
        paint.setAlpha((int) ((55f + 55f * smoothLevel + 45f * smoothBeat) * master));
        paint.setStrokeWidth(1.5f + 3f * smoothBeat);
        rect.set(inset, inset, w - inset, h - inset);
        canvas.drawRoundRect(rect, Math.max(0f, 16f - inset), Math.max(0f, 16f - inset), paint);

        int count = 32;
        float thick = Math.max(3f, Math.min(w, h) / 160f);
        paint.setStrokeWidth(thick);
        for (int i = 0; i < count; i++) {
            int band = (i * smooth.length) / count;
            float e = smooth[band];
            if (e < 0.035f) continue;
            float t = (i + (reduceMotion ? 0.5f : sweep * 0.25f)) / count;
            perimeterPoint(t, w, h, inset);
            float px = perimeter[0];
            float py = perimeter[1];
            float nx = perimeter[2];
            float ny = perimeter[3];
            float len = d * (0.14f + 0.86f * e);
            paint.setAlpha((int) (185f * master * (0.35f + 0.65f * e)));
            canvas.drawLine(px, py, px + nx * len, py + ny * len, paint);
        }
        paint.setShader(null);
    }

    /** 按周长比例求贴边环上的点与指向屏幕内部的法向量。 */
    private void perimeterPoint(float t, float w, float h, float inset) {
        float hw = Math.max(1f, w - inset * 2f);
        float hh = Math.max(1f, h - inset * 2f);
        float total = 2f * (hw + hh);
        float dist = ((t % 1f) + 1f) % 1f * total;
        if (dist < hw) {
            perimeter[0] = inset + dist;
            perimeter[1] = inset;
            perimeter[2] = 0f; perimeter[3] = 1f;
        } else if (dist < hw + hh) {
            perimeter[0] = w - inset;
            perimeter[1] = inset + (dist - hw);
            perimeter[2] = -1f; perimeter[3] = 0f;
        } else if (dist < 2f * hw + hh) {
            perimeter[0] = w - inset - (dist - hw - hh);
            perimeter[1] = h - inset;
            perimeter[2] = 0f; perimeter[3] = -1f;
        } else {
            perimeter[0] = inset;
            perimeter[1] = h - inset - (dist - 2f * hw - hh);
            perimeter[2] = 1f; perimeter[3] = 0f;
        }
    }

    /** 波形示波：上下边缘的三层连续柔光曲线，振幅随音量与鼓点起伏。 */
    private void drawWave(Canvas canvas, float w, float h, float d, float master,
                          float speed, boolean reduceMotion) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setShader(edgeShader(w, Math.min(1f, master)));
        float phase = reduceMotion ? 0f : sweep * (2f + speed);
        for (int layer = 0; layer < 3; layer++) {
            float layerScale = 1f - layer * 0.26f;
            float amp = d * (0.16f + 0.56f * smoothLevel + 0.28f * smoothBeat) * layerScale;
            paint.setStrokeWidth((3.2f - layer * 0.7f) * (0.7f + 0.6f * smoothLevel));
            paint.setAlpha((int) ((125f - layer * 28f) * master));
            for (int edge = 0; edge < 2; edge++) {
                path.reset();
                float baseY = edge == 0 ? h - d * 0.14f : d * 0.14f;
                float sign = edge == 0 ? -1f : 1f;
                for (int i = 0; i <= WAVE_SAMPLES; i++) {
                    float u = i / (float) WAVE_SAMPLES;
                    int band = Math.min(smooth.length - 1,
                            (int) (u * (smooth.length - 1)));
                    float env = 0.28f + 0.72f * smooth[band];
                    float wave = (float) Math.sin(u * Math.PI * (4f + layer * 2f)
                            + phase * 6.28318f + layer * 1.7f);
                    float y = baseY + sign * amp * env * (0.45f + 0.55f * wave);
                    float x = u * w;
                    if (i == 0) path.moveTo(x, y);
                    else path.lineTo(x, y);
                }
                canvas.drawPath(path, paint);
            }
        }
        paint.setShader(null);
    }

    /** 粒子律动：沿屏幕四边切向漂移的音频能量光带，鼓点瞬间增亮加速。 */
    private void drawParticles(Canvas canvas, float w, float h, float d, float master,
                               float speed, boolean reduceMotion, float sec) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setShader(edgeShader(w, Math.min(1f, master)));
        for (int i = 0; i < STREAK_COUNT; i++) {
            if (!reduceMotion) {
                float rate = streakSpeed[i] * speed * (0.55f + smoothLevel * 1.1f
                        + smoothBeat * 0.8f);
                streakPos[i] = (streakPos[i] + sec * rate) % 1f;
            }
            int band = i % smooth.length;
            float e = smooth[band];
            float energy = Math.max(e, smoothBeat * 0.75f);
            if (energy < 0.04f) continue;
            float side = streakSide[i];
            float inset = d * (0.14f + streakPhase[i] * 0.58f);
            float pos = streakPos[i];
            float len = 10f + 46f * energy;
            float x1, y1, x2, y2;
            if (side == 0) {
                x1 = pos * w; y1 = inset; x2 = x1 + len; y2 = inset;
            } else if (side == 1) {
                x1 = w - inset; y1 = pos * h; x2 = x1; y2 = y1 + len;
            } else if (side == 2) {
                x1 = w - pos * w; y1 = h - inset; x2 = x1 - len; y2 = y1;
            } else {
                x1 = inset; y1 = h - pos * h; x2 = x1; y2 = y1 - len;
            }
            paint.setStrokeWidth(1.8f + 3.2f * energy);
            paint.setAlpha((int) ((60f + 150f * energy) * master));
            canvas.drawLine(x1, y1, x2, y2, paint);
        }
        paint.setShader(null);
    }
}

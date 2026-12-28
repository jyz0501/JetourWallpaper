package com.qianxian.MyCarTheme;

public final class AudioFrame {

    public final float level;

    public final float[] bands;

    public final float bass;
    public final float mid;
    public final float treble;

    public final float centroid;

    public final float beat;

    public final int bpm;

    public final float hue;

    public final long seq;

    private static long SEQ = 0;

    public AudioFrame(float level, float[] bands, float bass, float mid, float treble,
                      float centroid, float beat, int bpm, float hue) {
        this.level = level;
        this.bands = bands;
        this.bass = bass;
        this.mid = mid;
        this.treble = treble;
        this.centroid = centroid;
        this.beat = beat;
        this.bpm = bpm;
        this.hue = hue;
        this.seq = ++SEQ;
    }

    public static AudioFrame silent() {
        float[] empty = new float[AudioAnalyzer.BANDS];
        return new AudioFrame(0f, empty, 0f, 0f, 0f, 0.4f, 0f, 0, 210f);
    }
}

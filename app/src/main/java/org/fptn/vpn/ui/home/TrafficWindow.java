package com.foxnet.app.ui.home;

/** One slot per live speed sample. The extra slot leaves the screen during a slide. */
final class TrafficWindow {
    static final int VISIBLE = 44;
    static final long MAX_GAP_MS = 3000;
    private static final float FLOOR_MBPS = 0.001f;
    private final float[] down = new float[VISIBLE + 1];
    private final float[] up = new float[VISIBLE + 1];
    private final boolean[] gapBefore = new boolean[VISIBLE + 1];
    private int size;
    private long lastTime;
    private float peak;

    void add(long downloadBytesPerSec, long uploadBytesPerSec, long now) {
        // A paused UI has no samples for the missing interval. Keep the existing trace
        // and start a separate segment without inserting zeros or polling in background.
        boolean gap = size > 0 && now - lastTime > MAX_GAP_MS;
        lastTime = now;
        if (size == down.length) {
            System.arraycopy(down, 1, down, 0, VISIBLE);
            System.arraycopy(up, 1, up, 0, VISIBLE);
            System.arraycopy(gapBefore, 1, gapBefore, 0, VISIBLE);
            size--;
        }
        gapBefore[size] = gap;
        down[size] = Math.max(0L, downloadBytesPerSec) / 125_000f;
        up[size] = Math.max(0L, uploadBytesPerSec) / 125_000f;
        size++;
        peak = FLOOR_MBPS;
        for (int i = firstVisible(); i < size; i++) {
            peak = Math.max(peak, Math.max(down[i], up[i]));
        }
    }

    int size() { return size; }
    int firstVisible() { return Math.max(0, size - VISIBLE); }
    float scale() { return peak * 1.25f; }
    float rate(boolean upload, int index) { return (upload ? up : down)[index]; }

    // Last sample in this continuous run, inclusive.
    int segmentEnd(int start) {
        int end = start;
        while (end + 1 < size && !gapBefore[end + 1]) end++;
        return end;
    }

    // Right-align short histories. Never stretch two readings over the full chart.
    float slot(int index, float progress) {
        return VISIBLE - size + index + (1f - progress);
    }

    // Monotone cubic Hermite interpolation: zero tangent at extrema, flat on plateaus.
    static float tangent(float before, float after) {
        if (before * after <= 0f) return 0f;
        return 2f * before * after / (before + after);
    }
}

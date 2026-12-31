package com.foxnet.app.ui.home;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class TrafficWindowTest {
    private static final float DELTA = 0.00001f;
    private final TrafficWindow window = new TrafficWindow();

    @Test public void fixedSpacingFromFirstReading() {
        window.add(125_000, 62_500, 1000);
        assertEquals(43f, window.slot(0, 1f), DELTA);
        window.add(0, 375_000, 2000);
        assertEquals(42f, window.slot(0, 1f), DELTA);
        assertEquals(43f, window.slot(1, 1f), DELTA);
        assertEquals(1f, window.rate(false, 0), DELTA);
        assertEquals(.5f, window.rate(true, 0), DELTA);
        assertEquals(3.75f, window.scale(), DELTA);
    }

    @Test public void peakExpiresAfterExactly44Samples() {
        window.add(12_500_000, 0, 0);
        for (int i = 1; i < 44; i++) window.add(125_000, 0, i * 1000L);
        assertEquals(125f, window.scale(), DELTA);
        window.add(0, 250_000, 44000);
        assertEquals(2.5f, window.scale(), DELTA);
        assertEquals(0f, window.slot(0, 0f), DELTA);
        assertEquals(-.5f, window.slot(0, .5f), DELTA);
        assertEquals(-1f, window.slot(0, 1f), DELTA);
        assertEquals(0f, window.slot(window.firstVisible(), 1f), DELTA);
    }

    @Test public void fullWindowPreservesOrderAndBothRates() {
        for (int i = 0; i < 1000; i++) window.add(125_000L * i, 125_000L * (1000-i), i * 1000L);
        assertEquals(44, window.size() - window.firstVisible());
        for (int i = 0; i < 44; i++) {
            int index = window.firstVisible() + i;
            assertEquals(956f + i, window.rate(false, index), DELTA);
            assertEquals(44f - i, window.rate(true, index), DELTA);
        }
    }

    @Test public void resumeKeepsBothSeriesAndSeparatesMissingSamples() {
        for (int i = 0; i < 21; i++) window.add(125_000, 500_000, i * 1000L);
        window.add(0, 0, 30_000);
        assertEquals(22, window.size());
        assertEquals(20, window.segmentEnd(0));
        assertEquals(21, window.segmentEnd(21));
        assertEquals(1f, window.rate(false, 20), DELTA);
        assertEquals(4f, window.rate(true, 20), DELTA);
        assertEquals(5f, window.scale(), DELTA);
        assertEquals(0f, window.rate(true, 21), DELTA);
        window.add(125_000, 0, 31_000);
        assertEquals(22, window.segmentEnd(21));
    }

    @Test public void gapBoundaryAndRepeatedPauses() {
        window.add(0, 0, 0);
        window.add(0, 0, 3000);
        window.add(0, 0, 6001);
        window.add(0, 0, 66_001);
        assertEquals(1, window.segmentEnd(0));
        assertEquals(2, window.segmentEnd(2));
        assertEquals(3, window.segmentEnd(3));
        assertEquals(.00125f, window.scale(), DELTA);
    }

    @Test public void gapsMoveWithTheWindowAndExpireAlongWithOldPeaks() {
        for (int i = 0; i < 44; i++) window.add(0, 250_000, i * 1000L);
        window.add(1, 0, 80_000);
        for (int i = 1; i <= 43; i++) {
            window.add(0, 0, 80_000 + i * 1000L);
            assertEquals(43 - i, window.segmentEnd(0));
            assertEquals(44, window.segmentEnd(44 - i));
        }
        assertEquals(.00125f, window.scale(), DELTA);
        window.add(0, 0, 124_000);
        assertEquals(44, window.segmentEnd(0));
        assertEquals(1, window.firstVisible());
    }

    @Test public void noFalsePeaksBetweenReadings() {
        assertEquals(0f, TrafficWindow.tangent(3, -1), DELTA);
        assertEquals(0f, TrafficWindow.tangent(0, 9), DELTA);
        assertEquals(5f, TrafficWindow.tangent(5, 5), DELTA);
        float[] steps = {-100, -1, -.01f, 0, .01f, 1, 100};
        for (float left : steps) for (float middle : steps) for (float right : steps) {
            float a = TrafficWindow.tangent(left, middle) / 3f;
            float b = middle - TrafficWindow.tangent(middle, right) / 3f;
            for (int i = 0; i <= 100; i++) {
                float t = i / 100f, u = 1f - t;
                float y = 3*u*u*t*a + 3*u*t*t*b + t*t*t*middle;
                assertTrue(y >= Math.min(0, middle) - DELTA && y <= Math.max(0, middle) + DELTA);
            }
        }
    }
}

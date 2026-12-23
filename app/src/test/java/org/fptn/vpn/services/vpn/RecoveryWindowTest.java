package com.foxnet.app.services.vpn;

import org.junit.Test;
import static org.junit.Assert.*;
import static com.foxnet.app.services.vpn.RecoveryWindow.Action.*;

public class RecoveryWindowTest {
    @Test public void twoCheapAttemptsThenLoginAndOneRebuild() {
        RecoveryWindow w = new RecoveryWindow();
        assertEquals(SOCKET, w.next(35, 15));
        assertEquals(SOCKET, w.next(35, 15));
        assertEquals(LOGIN, w.next(35, 15));
        assertEquals(REBUILD, w.next(35, 15));
        assertEquals(SOCKET, w.next(35, 15));
        assertEquals(5, w.used());
    }

    @Test public void briefSwedishOpensDoNotRefillTheBudget() {
        RecoveryWindow w = new RecoveryWindow();
        for (long age : new long[]{-1, 21_230, 28_239, 20_231}) {
            w.next(5, 0);
            assertFalse(w.finishIfStable(age, false));
        }
        assertEquals(SOCKET, w.next(5, 0));
        assertEquals(EXHAUSTED, w.next(5, 0));
        assertEquals(5, w.used());
    }

    @Test public void evenWithTrafficShortSessionsDoNotRestartTheSeries() {
        RecoveryWindow w = new RecoveryWindow();
        for (int i = 1; i <= 5; i++) {
            w.next(5, 0);
            assertFalse(w.finishIfStable(30_000, true));
        }
        assertEquals(EXHAUSTED, w.next(5, 0));
        assertTrue(w.finishIfStable(30_001, true));
        assertEquals(0, w.used());
        assertEquals(SOCKET, w.next(5, 0));
    }

    @Test public void idleAndFailedOpensAreDistinct() {
        RecoveryWindow w = new RecoveryWindow();
        w.next(5, 0);
        assertFalse(w.finishIfStable(-1, true));
        assertFalse(w.finishIfStable(89_999, false));
        assertTrue(w.finishIfStable(90_000, false));
        assertEquals(0, w.used());
    }

    @Test public void earlyFallbackWinsAndHandoffSharesFiniteLimit() {
        RecoveryWindow w = new RecoveryWindow();
        assertEquals(SOCKET, w.next(5, 3));
        assertEquals(SOCKET, w.next(5, 3));
        assertEquals(SCAN, w.next(5, 3));
        assertEquals(SCAN, w.next(5, 1));
        assertEquals(SOCKET, w.next(5, 3));
        assertEquals(EXHAUSTED, w.next(5, 3));
    }

    @Test public void defaultThresholdAndScansConsumeExactlyOneSlotPerStep() {
        RecoveryWindow w = new RecoveryWindow();
        for (int i = 1; i < 15; i++) assertNotEquals(SCAN, w.next(35, 15));
        assertEquals(SCAN, w.next(35, 15));
        for (int i = 16; i <= 35; i++) assertEquals(SCAN, w.next(35, 1));
        assertEquals(EXHAUSTED, w.next(35, 1));
    }

    @Test public void noScanWithAutomaticChangeDisabled() {
        RecoveryWindow w = new RecoveryWindow();
        for (int i = 0; i < 100; ++i) {
            RecoveryWindow.Action step = w.next(Integer.MAX_VALUE, 0);
            assertNotEquals(SCAN, step);
            assertNotEquals(EXHAUSTED, step);
        }
    }
}

package com.foxnet.app.services.vpn;

import org.junit.Test;
import static org.junit.Assert.*;
import static com.foxnet.app.services.vpn.RecoveryWindow.Action.*;

public class RecoveryWindowTest {
    @Test public void failedScansBackOffWithoutRefillingTheBudget() {
        RecoveryWindow w = new RecoveryWindow();
        w.selectOnce(null);
        int[] delays = {1, 2, 4, 8, 8};
        for (int delay : delays) {
            assertEquals(SCAN, w.next(5, 1));
            assertEquals(delay, w.failedScanDelaySeconds(1));
        }
        w.resetScanDelay();
        assertEquals(1, w.failedScanDelaySeconds(1));
        assertEquals(EXHAUSTED, w.next(5, 1));
        assertTrue(w.finishIfStable(31_000, true));
        assertEquals(1, w.failedScanDelaySeconds(1));
    }

    @Test public void configuredDelayIsAFloorAndUnlimitedBackoffDoesNotOverflow() {
        RecoveryWindow w = new RecoveryWindow();
        assertEquals(5, w.failedScanDelaySeconds(5));
        assertEquals(5, w.failedScanDelaySeconds(5));
        assertEquals(5, w.failedScanDelaySeconds(5));
        for (int i = 0; i < 100; i++) assertEquals(8, w.failedScanDelaySeconds(5));
        assertEquals(12, w.failedScanDelaySeconds(12));
        assertEquals(0, w.used());
    }

    @Test public void autoRemainsAutoAfterResolvingAndResumingANode() {
        RecoveryWindow w = new RecoveryWindow();
        assertTrue(w.selectOnce(null));
        assertFalse(w.selectOnce(1));
        assertTrue(w.pinnedServer() == null);
        assertEquals(15, w.threshold(true, 15, 35));
        assertEquals(SCAN, w.nextRestore(35, 15, true));
        assertEquals(1, w.used());
        assertFalse(w.selectOnce(7));
        assertTrue(w.finishIfStable(45_000, true));
        assertEquals(15, w.threshold(true, 15, 35));
    }

    @Test public void manualAndFavoriteStayPinnedEvenWithFallbackEnabled() {
        RecoveryWindow w = new RecoveryWindow();
        assertTrue(w.selectOnce(7));
        assertFalse(w.selectOnce(null));
        assertFalse(w.selectOnce(1));
        assertEquals(Integer.valueOf(7), w.pinnedServer());
        assertEquals(0, w.threshold(true, 3, 5));
        for (int i = 0; i < 5; i++) assertNotEquals(SCAN, w.nextRestore(5, 3, true));
        assertEquals(EXHAUSTED, w.nextRestore(5, 3, true));
        assertTrue(w.finishIfStable(100_000, true));
        assertEquals(Integer.valueOf(7), w.pinnedServer());
    }

    @Test public void disabledAutoSwitchNeverEscalatesALoginFailure() {
        RecoveryWindow w = new RecoveryWindow();
        w.selectOnce(null);
        int threshold = w.threshold(false, 3, 5);
        assertEquals(0, threshold);
        for (int i = 0; i < 5; i++) assertNotEquals(SCAN, w.nextRestore(5, threshold, true));
        assertEquals(EXHAUSTED, w.nextRestore(5, threshold, true));
    }

    @Test public void loginEscalationAfterHandoffSharesOneFiniteBudget() {
        RecoveryWindow w = new RecoveryWindow();
        w.selectOnce(null);
        w.observePath(true, false);
        w.opened();
        w.observePath(false, true);
        int threshold = w.threshold(true, 15, 5);
        assertEquals(5, threshold);
        assertEquals(LOGIN, w.nextSocket(5, threshold));
        assertEquals(SCAN, w.nextRestore(5, threshold, true));
        assertEquals(2, w.used());
        assertEquals(SOCKET, w.nextRestore(5, threshold, false));
        assertEquals(SCAN, w.nextRestore(5, threshold, true));
        assertEquals(SCAN, w.nextRestore(5, threshold, true));
        assertEquals(EXHAUSTED, w.nextRestore(5, threshold, true));
    }

    @Test public void otherRestoreFailuresKeepConfiguredThreshold() {
        RecoveryWindow w = new RecoveryWindow();
        w.selectOnce(null);
        for (int i = 1; i < 15; i++) assertNotEquals(SCAN, w.nextRestore(35, 15, false));
        assertEquals(SCAN, w.nextRestore(35, 15, false));
    }

    @Test public void freshLoginOnWifiToCellularFailureAndBack() {
        RecoveryWindow w = new RecoveryWindow();
        w.observePath(true, false);
        w.opened();
        w.observePath(false, true);
        assertEquals(0, w.used());
        assertEquals(LOGIN, w.nextSocket(35, 15));
        w.opened();
        assertTrue(w.finishIfStable(45_000, true));
        assertEquals(SOCKET, w.nextSocket(35, 15));
        w.observePath(true, false);
        assertEquals(LOGIN, w.nextSocket(35, 15));
    }

    @Test public void ambiguousAndTransientHintsDoNotChangeTheRecoveryPath() {
        RecoveryWindow w = new RecoveryWindow();
        w.opened();
        w.observePath(false, true);
        w.observePath(false, false);
        w.observePath(true, true);
        assertEquals(SOCKET, w.nextSocket(5, 0));
        w.observePath(true, false);
        w.observePath(false, true);
        assertEquals(SOCKET, w.nextSocket(5, 0));
    }

    @Test public void handoffNeverExtendsRetryLimitOrDisablesFallback() {
        RecoveryWindow w = new RecoveryWindow();
        w.observePath(true, false);
        w.opened();
        w.observePath(false, true);
        assertEquals(LOGIN, w.nextSocket(3, 3));
        assertEquals(LOGIN, w.nextSocket(3, 3));
        assertEquals(SCAN, w.nextSocket(3, 3));
        assertEquals(EXHAUSTED, w.nextSocket(3, 3));
    }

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

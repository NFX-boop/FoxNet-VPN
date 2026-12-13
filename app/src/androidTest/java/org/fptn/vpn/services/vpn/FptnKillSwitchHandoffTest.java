// SPDX-License-Identifier: GPL-3.0-or-later
package com.foxnet.app.services.vpn;

import static org.junit.Assert.*;

import android.os.ParcelFileDescriptor;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.foxnet.app.enums.ConnectionState;
import com.foxnet.app.services.vpn.FptnService.Ticket;
import com.foxnet.app.services.vpn.FptnTunOwnershipTest.Rig;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.concurrent.atomic.AtomicInteger;

@RunWith(AndroidJUnit4.class)
public class FptnKillSwitchHandoffTest {
    @Test public void H01_terminalPolicy() {
        for (boolean open : new boolean[]{true, false}) for (boolean enabled : new boolean[]{true, false}) {
            Rig r = new Rig();
            var l = r.ledger;
            Ticket t = r.start();
            var w = r.install(t, 1);
            if (open) assertTrue(l.opened(t, w));
            Ticket end = l.finish(t, null, true, enabled, r);
            assertEquals(open && enabled, l.blocked(end, l.selected));
            assertEquals(open && enabled ? 2 : 1, r.calls);
            assertNull(l.finish(t, null, true, enabled, r));
        }
    }

    @Test public void H02_autoAndDnsBeforeReplacement() {
        for (boolean hasWorker : new boolean[]{false, true}) {
            Rig r = new Rig();
            r.hold();
            var l = r.ledger;
            var b = l.selected;
            var t = l.begin(true, true);
            if (hasWorker) t = l.transfer(t, 2);
            assertFalse(t.session.sessionEstablished);
            assertTrue(t.session.retryProtection);
            assertTrue(l.blocked(l.finish(t, null, true, true, r), b));
            assertEquals(2, r.calls);
            assertEquals(0, b.descriptor.closes);
        }
    }

    @Test public void H03_R04_freshBlockerBeforeClosingW3() {
        Rig r = new Rig();
        var l = r.ledger;
        var first = r.hold();
        var b2 = l.selected;
        var retry = l.transfer(l.begin(true, true), 2);
        var w3 = r.install(retry, 2);
        assertFalse(l.blocked(first, b2));
        assertEquals(1, b2.descriptor.closes);
        assertFalse(retry.session.sessionEstablished);
        var end = l.finish(retry, null, true, true, () -> {
            assertSame(w3, l.selected);
            assertTrue(w3.descriptor.valid);
            return r.get();
        });
        var b4 = l.selected;
        assertNotSame(b2, b4);
        assertFalse(l.blocked(end, b2));
        assertTrue(l.blocked(end, b4));
        assertEquals(0, w3.descriptor.closes);
        l.forget(w3);
        w3.release();
        assertTrue(l.blocked(end, b4));
        assertEquals(4, r.calls);
    }

    @Test public void H04_noRecursiveBlockOrOldConfirmation() {
        for (boolean returnsNull : new boolean[]{false, true}) {
            Rig r = new Rig();
            var l = r.ledger;
            r.hold();
            var old = l.selected;
            var retry = l.transfer(l.begin(true, true), 2);
            var w = r.install(retry, 2);
            AtomicInteger calls = new AtomicInteger();
            var end = l.finish(retry, null, true, true, () -> {
                calls.incrementAndGet();
                if (returnsNull) return null;
                throw new IllegalStateException();
            });
            assertTrue(end.protectionFailed);
            assertFalse(l.blocked(end, old));
            assertFalse(l.blocked(end, w));
            assertSame(w, l.selected);
            assertTrue(w.descriptor.valid);
            assertNull(l.finish(retry, null, true, true, r));
            assertEquals(1, calls.get());
            assertEquals(3, r.calls);
        }
    }

    @Test public void H05_openClearsOnlyRetryDuty() {
        Rig r = new Rig();
        var l = r.ledger;
        r.hold();
        var old = l.selected;
        var retry = l.transfer(l.begin(true, true), 2);
        var w = r.install(retry, 2);
        assertTrue(l.opened(retry, w));
        assertTrue(retry.session.sessionEstablished);
        assertFalse(retry.session.retryProtection);
        l.forget(old);
        assertTrue(l.working(retry, w));
        assertTrue(l.blocked(l.finish(retry, null, true, true, r), l.selected));
        assertEquals(4, r.calls);
    }

    @Test public void H06_stopWinsBeforeDuringAndAfterHandoff() throws Exception {
        for (int phase = 0; phase <= 3; phase++) {
            Rig r = new Rig();
            var l = r.ledger;
            Ticket t = r.hold();
            if (phase > 0) t = l.begin(true, true);
            if (phase > 1) t = l.transfer(t, 2);
            if (phase > 2) r.install(t, 2);
            int before = r.calls;
            var stop = l.cancel(false);
            assertNull(l.install(t, 0, r));
            assertNull(l.finish(t, null, true, true, r));
            assertFalse(l.finish(null, stop, false, false, r).hold);
            assertEquals(before, r.calls);
        }
        FptnTunOwnershipTest.barrier(false, true);
        Rig r = new Rig();
        r.hold();
        var t = r.ledger.begin(true, false);
        assertFalse(t.session.retryProtection);
        assertFalse(r.ledger.finish(t, null, true, false, r).hold);
    }

    @Test public void H07_revokeDestroyAndFreshService() throws Exception {
        FptnTunOwnershipTest.barrier(true, false);
        FptnTunOwnershipTest.barrier(true, true);
        Rig r = new Rig();
        var end = r.hold();
        var l = r.ledger;
        var old = l.selected;
        var revoke = l.cancel(false);
        assertFalse(l.blocked(end, old));
        var stopped = l.finish(null, revoke, false, true, r);
        assertFalse(stopped.hold);
        l.forget(old);
        old.release();
        l.cancel(true);
        assertFalse(l.publish(stopped));
        assertNull(l.begin(false, true));
        Rig fresh = new Rig();
        var next = fresh.start();
        assertFalse(fresh.ledger.working(next, old));
        assertFalse(next.session.retryProtection);
    }

    @Test public void H08_lateOpenFailureSilentDisconnectAndDaoRefresh() {
        Rig r = new Rig();
        var l = r.ledger;
        Ticket old = r.start();
        var w = r.install(old, 1);
        assertTrue(l.opened(old, w));
        Ticket end = l.finish(old, null, true, true, r);
        assertTrue(l.publish(end));
        var b = l.selected;
        assertFalse(l.opened(old, w));
        assertNull(l.finish(old, null, false, false, r));
        assertTrue(l.blocked(end, b));
        var retry = l.transfer(l.begin(true, true), 2);
        var fresh = r.install(retry, 2);
        assertFalse(l.publish(end));
        assertNull(l.finish(old, null, true, true, r));
        assertNull(l.transfer(old, 0));
        assertTrue(l.working(retry, fresh));
        var recreated = r.install(retry, 2);
        assertFalse(l.opened(retry, fresh));
        assertTrue(l.working(retry, recreated));
        assertFalse(retry.session.sessionEstablished);
        fresh.release();
    }

    @Test public void H09_waitRestoreFiveTimesAndFallback() {
        for (boolean enabled : new boolean[]{false, true}) {
            Rig r = new Rig();
            var l = r.ledger;
            var t = r.start();
            for (int id = 1; id <= 5; id++) {
                var w = r.install(t, id);
                assertTrue(l.opened(t, w));
                assertFalse(l.protectionFailed(t, enabled, r));
                assertTrue(l.matches(l.selected, 0));
                w.release();
                var wait = l.transfer(t, 0);
                assertNull(l.transfer(t, 0));
                t = l.transfer(wait, id + 1);
            }
            Ticket scan = l.transfer(t, 0);
            assertEquals(enabled, l.finish(scan, null, true, enabled, r).hold);
            assertEquals(10, r.calls);
        }
        Rig r = new Rig();
        var l = r.ledger;
        r.hold();
        var wait = l.transfer(l.begin(true, true), 0);
        assertTrue(wait.session.retryProtection);
        l.cancel(false);
        assertNull(l.transfer(wait, 2));
        assertEquals(2, r.calls);
    }

    @Test public void H10_twoStartsQueuedConnectedAndSpeed() throws Exception {
        var service = new FptnService();
        var l = service.tuns;
        var main = InstrumentationRegistry.getInstrumentation();
        var pipe = ParcelFileDescriptor.createPipe();
        AtomicInteger notices = new AtomicInteger();
        try {
            var start = l.begin(false, true);
            assertNull(l.begin(false, true));
            var t = l.transfer(start, 1);
            var w = l.install(t, 1, () -> pipe[0]);
            assertTrue(l.opened(t, w));
            main.runOnMainSync(() -> {
                service.postConnected(t, w, "old", notices::incrementAndGet);
                service.postWorking(t, w, notices::incrementAndGet);
                l.cancel(false);
            });
            main.waitForIdleSync();
            assertEquals(0, notices.get());
            assertEquals(ConnectionState.DISCONNECTED,
                    service.getServiceStateMutableLiveData().getValue().getConnectionState());
            var stop = l.finish(null, t.session, false, false, () -> null);
            l.forget(w);
            assertTrue(l.publish(stop));
            var fresh = l.transfer(l.begin(false, true), 2);
            var current = l.install(fresh, 2, () -> pipe[1]);
            assertTrue(l.opened(fresh, current));
            service.postConnected(fresh, current, "fresh", notices::incrementAndGet);
            main.waitForIdleSync();
            assertEquals(1, notices.get());
            assertEquals(ConnectionState.CONNECTED,
                    service.getServiceStateMutableLiveData().getValue().getConnectionState());
        } finally {
            pipe[0].close();
            pipe[1].close();
        }
    }
}

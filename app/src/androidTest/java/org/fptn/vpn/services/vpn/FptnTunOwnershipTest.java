// SPDX-License-Identifier: GPL-3.0-or-later
package com.foxnet.app.services.vpn;

import static org.junit.Assert.*;

import androidx.test.ext.junit.runners.AndroidJUnit4;

import com.foxnet.app.services.vpn.FptnService.Installation;
import com.foxnet.app.services.vpn.FptnService.Ticket;
import com.foxnet.app.services.vpn.FptnService.TunOwnership;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.Closeable;
import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

@RunWith(AndroidJUnit4.class)
public class FptnTunOwnershipTest {
    // All handles deliberately reuse 7. A replaced descriptor stays valid until close.
    static final class Handle implements Closeable {
        final int number = 7;
        boolean valid = true;
        boolean failClose;
        int closes;

        @Override public void close() throws IOException {
            assertEquals(1, ++closes);
            if (failClose) throw new IOException("synthetic close failure");
            valid = false;
        }
    }

    static final class Rig implements Supplier<Handle> {
        final TunOwnership<Handle> ledger = new TunOwnership<>(h -> h.valid);
        int calls;

        @Override public Handle get() {
            calls++;
            return new Handle();
        }

        Ticket start() {
            return ledger.transfer(ledger.begin(false, true), 1);
        }

        Installation<Handle> install(Ticket t, int owner) {
            var before = ledger.selected;
            var next = ledger.install(t, owner, this);
            ledger.releaseReplacedBlocker(before);
            assertNotNull(next);
            return next;
        }

        Ticket hold() {
            Ticket t = start();
            var w = install(t, 1);
            assertTrue(ledger.opened(t, w));
            Ticket end = ledger.finish(t, null, true, true, this);
            assertTrue(ledger.blocked(end, ledger.selected));
            w.release();
            assertTrue(ledger.publish(end));
            return end;
        }
    }

    private final Rig rig = new Rig();
    private final TunOwnership<Handle> ledger = rig.ledger;

    @Test public void T01_switchPrecedesRelease() {
        Ticket t = rig.start();
        var w = rig.install(t, 1);
        assertTrue(ledger.opened(t, w));
        Ticket end = ledger.finish(t, null, true, true, rig);
        assertTrue(ledger.blocked(end, ledger.selected));
        assertTrue(w.descriptor.valid);
        assertFalse(ledger.working(t, w));
        w.release();
        w.release();
        assertEquals(1, w.descriptor.closes);
    }

    @Test public void T02_reuseThenReplace() {
        Ticket t = rig.start();
        assertTrue(ledger.opened(t, rig.install(t, 1)));
        assertFalse(ledger.protectionFailed(t, true, rig));
        var b = ledger.selected;
        assertFalse(ledger.protectionFailed(t, true, rig));
        assertEquals(2, rig.calls);
        assertSame(b, ledger.selected);
        var next = ledger.install(t, 0, rig);
        assertEquals(0, b.descriptor.closes);
        ledger.releaseReplacedBlocker(b);
        assertEquals(1, b.descriptor.closes);
        assertNotSame(b, next);
        assertTrue(ledger.matches(next, 0));
    }

    @Test public void T03_fdReuseAndStaleRelease() {
        Ticket t = rig.start();
        var b = rig.install(t, 0);
        var a = rig.install(t, 1);
        var w = rig.install(t, 1);
        assertEquals(a.descriptor.number, w.descriptor.number);
        assertEquals(1, b.descriptor.closes);
        assertNotSame(w, a);
        ledger.forget(a);
        a.release();
        assertFalse(ledger.opened(t, a));
        assertTrue(ledger.working(t, w));
    }

    @Test public void T04_nullRevokesAuthorityWithoutDroppingPredecessor() {
        for (int target : new int[]{0, 1}) for (boolean hasOld : new boolean[]{true, false}) {
            Rig r = new Rig();
            var l = r.ledger;
            Ticket t = r.start();
            var old = hasOld ? r.install(t, 1 - target) : null;
            assertNull(l.install(t, target, () -> null));
            assertSame(old, l.selected);
            assertTrue(t.session.denied);
            assertNull(l.install(t, target, r));
            assertFalse(l.blocked(l.finish(t, null, true, true, r), old));
            if (old != null) {
                assertTrue(old.descriptor.valid);
                l.forget(old);
                old.release();
            }
            assertNull(l.selected);
            assertEquals(hasOld ? 1 : 0, r.calls);
        }
    }

    @Test public void T05_builderOrEstablishThrowsDuringRetry() {
        for (RuntimeException error : new RuntimeException[]{new IllegalArgumentException(), new IllegalStateException()}) {
            for (boolean preparation : new boolean[]{true, false}) {
                Rig r = new Rig();
                r.hold();
                var l = r.ledger;
                var b = l.selected;
                var t = l.transfer(l.begin(true, true), 2);
                try {
                    if (preparation) throw error;
                    assertNull(l.install(t, 2, () -> { throw error; }));
                } catch (RuntimeException ex) {
                    assertTrue(preparation);
                    assertSame(error, ex);
                }
                var end = l.finish(t, null, true, true, r);
                assertTrue(l.blocked(end, b));
                assertTrue(b.descriptor.valid);
                assertEquals(2, r.calls);
            }
        }
    }

    @Test public void T06_failedBlockerDoesNotCloseWorkingTun() {
        for (RuntimeException e : new RuntimeException[]{new SecurityException(), new IllegalStateException()}) {
            Rig r = new Rig();
            var l = r.ledger;
            Ticket t = r.start();
            var w = r.install(t, 1);
            assertTrue(l.opened(t, w));
            var end = l.finish(t, null, true, true, () -> { throw e; });
            assertTrue(end.protectionFailed);
            assertEquals(e instanceof SecurityException, t.session.denied);
            assertFalse(l.blocked(end, w));
            assertSame(w, l.selected);
            assertEquals(0, w.descriptor.closes);
            l.forget(w);
            w.release();
            assertEquals(1, w.descriptor.closes);
        }
        var t = rig.start();
        assertNull(ledger.install(t, 0, () -> { throw new IllegalArgumentException(); }));
        assertNull(ledger.selected);
    }

    @Test public void T07_streamFailureAfterReplacementAndUnusableBlocker() {
        var old = rig.hold();
        var b = ledger.selected;
        var t = ledger.transfer(ledger.begin(true, true), 2);
        var w = rig.install(t, 2);
        assertFalse(ledger.blocked(old, b));
        // Stream creation failed after commit. No open. The only replacement is itself invalid.
        var end = ledger.finish(t, null, true, true, () -> {
            var bad = rig.get();
            bad.valid = false;
            return bad;
        });
        assertTrue(end.protectionFailed);
        assertFalse(ledger.blocked(end, ledger.selected));
        assertFalse(ledger.blocked(end, b));
        assertEquals(4, rig.calls);
        assertEquals(1, b.descriptor.closes);
        w.release();
        ledger.selected.release();
    }

    @Test public void T08_closeFailureAndBothShutdownOrders() {
        for (boolean serviceFirst : new boolean[]{true, false}) {
            Rig r = new Rig();
            var t = r.start();
            var old = r.install(t, 1);
            old.descriptor.failClose = true;
            Runnable service = () -> { r.ledger.forget(old); old.release(); };
            Runnable worker = old::release;
            (serviceFirst ? service : worker).run();
            var fresh = r.install(t, 1);
            (serviceFirst ? worker : service).run();
            assertTrue(old.descriptor.valid);
            assertEquals(1, old.descriptor.closes);
            assertTrue(r.ledger.working(t, fresh));
            fresh.release();
            assertEquals(1, fresh.descriptor.closes);
        }
    }

    @Test public void T09_retireBrokenGenerationBeforeRecreate() {
        for (int result = 0; result < 3; result++) {
            Rig r = new Rig();
            var l = r.ledger;
            var t = r.start();
            var w = r.install(t, 1);
            l.forget(w);
            w.release();
            assertFalse(l.working(t, w));
            assertNull(l.selected);
            var next = l.install(t, 1, result == 0 ? r : result == 1 ? () -> null :
                    () -> { throw new IllegalStateException(); });
            l.forget(w);
            assertEquals(result == 0, l.working(t, next));
            assertEquals(result == 1, t.session.denied);
            assertNotSame(w, next);
            assertFalse(l.finish(t, null, false, true, r).hold);
        }
    }

    static void barrier(boolean destroy, boolean blocker) throws Exception {
        Rig r = new Rig();
        var l = r.ledger;
        var t = r.start();
        var old = r.install(t, blocker ? 1 : 0);
        CountDownLatch in = new CountDownLatch(1);
        CountDownLatch out = new CountDownLatch(1);
        FutureTask<Installation<Handle>> task = new FutureTask<>(() ->
                l.install(t, blocker ? 0 : 1, () -> {
                    in.countDown();
                    try {
                        assertTrue(out.await(5, TimeUnit.SECONDS));
                    } catch (InterruptedException e) {
                        throw new AssertionError(e);
                    }
                    return r.get();
                }));
        new Thread(task).start();
        assertTrue(in.await(5, TimeUnit.SECONDS));
        var stop = l.cancel(destroy);
        out.countDown();
        var next = task.get(5, TimeUnit.SECONDS);
        assertNotNull(next);
        assertSame(next, l.selected);
        assertFalse(l.opened(t, next));
        assertNull(l.transfer(t, 3));
        var end = l.finish(null, stop, false, true, r);
        assertFalse(l.blocked(end, next));
        old.release();
        l.forget(next);
        next.release();
        assertEquals(2, r.calls);
        assertNull(l.selected);
    }

    @Test public void T10_stopDuringEstablishAndRetiredOwner() throws Exception {
        barrier(false, false);
        barrier(false, true);
        var t = rig.start();
        var next = ledger.transfer(t, 2);
        assertNull(ledger.install(t, 1, rig));
        assertNull(ledger.install(next, 1, rig));
        assertEquals(0, rig.calls);
    }
}

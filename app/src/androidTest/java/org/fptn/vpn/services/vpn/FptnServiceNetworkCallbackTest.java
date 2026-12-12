// SPDX-License-Identifier: GPL-3.0-or-later
package com.foxnet.app.services.vpn;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.net.ConnectivityManager.NetworkCallback;

import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

@RunWith(AndroidJUnit4.class)
public class FptnServiceNetworkCallbackTest {
    // Replace only the two calls to ConnectivityManager. Never open a tunnel or change preferences.
    private static final class RecordingService extends FptnService {
        final List<NetworkCallback> adds = new ArrayList<>();
        final List<NetworkCallback> removals = new ArrayList<>();
        NetworkCallback active;
        boolean failAdd;
        boolean failRemoval;

        @Override
        void registerMainCallback(NetworkCallback callback) {
            assertNull("duplicate main registration", active);
            adds.add(callback);
            if (failAdd) {
                throw new SecurityException("synthetic registration failure");
            }
            active = callback;
        }

        @Override
        void unregisterMainCallback(NetworkCallback callback) {
            assertSame("wrong callback removed", active, callback);
            removals.add(callback);
            if (failRemoval) {
                throw new IllegalArgumentException("synthetic removal failure");
            }
            active = null;
        }
    }

    private final RecordingService service = new RecordingService();

    private boolean accepts(NetworkCallback callback) throws Exception {
        Method method = FptnService.class.getDeclaredMethod("isCurrentNetworkCallback", NetworkCallback.class);
        method.setAccessible(true);
        return (boolean) method.invoke(service, callback);
    }

    @Test
    public void allWatchPoliciesReuseOrRemoveExactlyOneInstance() throws Exception {
        service.updateNetworkCallback(false, false);
        assertTrue(service.adds.isEmpty());
        service.updateNetworkCallback(false, true);
        NetworkCallback first = service.active;
        service.updateNetworkCallback(false, true);
        service.updateNetworkCallback(true, false);
        service.updateNetworkCallback(true, true);
        assertEquals(1, service.adds.size());
        assertSame(first, service.active);
        assertTrue(accepts(first));

        service.updateNetworkCallback(false, false);
        service.updateNetworkCallback(false, false);
        assertNull(service.active);
        assertEquals(1, service.removals.size());
        assertSame(first, service.removals.get(0));
        service.updateNetworkCallback(true, false);
        assertEquals(2, service.adds.size());
        assertNotSame(first, service.active);
        assertFalse(accepts(first));
        service.unregisterNetworkCallback();
    }

    @Test
    public void registrationFailureDoesNotPublishOrUnregisterTheFailedInstance() throws Exception {
        service.failAdd = true;
        try {
            service.updateNetworkCallback(true, false);
            fail("setup must see registration failure");
        } catch (SecurityException expected) {
            assertNull(service.active);
        }
        NetworkCallback failed = service.adds.get(0);
        assertFalse(accepts(failed));
        service.unregisterNetworkCallback();
        assertTrue(service.removals.isEmpty());
        service.failAdd = false;
        service.updateNetworkCallback(true, false);
        assertEquals(2, service.adds.size());
        assertNotSame(failed, service.active);
        assertTrue(accepts(service.active));
        service.unregisterNetworkCallback();
    }

    @Test
    public void unconfirmedRemovalSuppressesEventsAndRetriesTheOriginalBeforeReplacement() throws Exception {
        service.updateNetworkCallback(true, true);
        NetworkCallback first = service.active;
        service.failRemoval = true;
        service.unregisterNetworkCallback();
        assertFalse(accepts(first));
        try {
            service.updateNetworkCallback(false, true);
            fail("must not proceed with uncertain ownership");
        } catch (IllegalArgumentException expected) {
            assertSame(first, service.active);
        }
        assertEquals(1, service.adds.size());
        service.failRemoval = false;
        service.updateNetworkCallback(false, true);
        assertEquals(3, service.removals.size());
        for (NetworkCallback removal : service.removals) {
            assertSame(first, removal);
        }
        assertEquals(2, service.adds.size());
        assertNotSame(first, service.active);
        assertFalse(accepts(first));
        assertTrue(accepts(service.active));
        service.unregisterNetworkCallback();
    }

    @Test
    public void fiveWaitRestoreCyclesAndFallbackReuseTheMainWatcher() throws Exception {
        // Model the two connectInternal entry paths at the ownership boundary.
        // The wait slot belongs to a different callback, even when main monitoring is disabled.
        Field wait = FptnService.class.getDeclaredField("networkWaitCallback");
        wait.setAccessible(true);
        service.updateNetworkCallback(true, true);
        NetworkCallback main = service.active;
        for (int cycle = 0; cycle < 5; cycle++) {
            NetworkCallback waiting = new NetworkCallback();
            wait.set(service, waiting);
            assertFalse(accepts(waiting));
            assertSame(main, service.active);
            wait.set(service, null); // proceedFromWait releases its own slot
            service.updateNetworkCallback(true, true); // restore
            service.updateNetworkCallback(true, true); // successful fallback handoff
            assertSame(main, service.active);
            assertTrue(accepts(main));
            assertEquals(1, service.adds.size());
            assertTrue(service.removals.isEmpty());
        }
        NetworkCallback waiting = new NetworkCallback();
        wait.set(service, waiting);
        service.updateNetworkCallback(false, false);
        assertSame(waiting, wait.get(service));
        assertNull(service.active);
        assertEquals(1, service.removals.size());
        wait.set(service, null);
    }

    @Test
    public void stopThenDestroyRetriesFailedCleanupAndRejectsLateActivation() throws Exception {
        service.updateNetworkCallback(true, false);
        NetworkCallback first = service.active;
        service.failRemoval = true;
        service.unregisterNetworkCallback();
        service.failRemoval = false;
        service.closeNetworkCallback();
        service.unregisterNetworkCallback();
        service.updateNetworkCallback(true, true);
        assertNull(service.active);
        assertFalse(accepts(first));
        assertEquals(1, service.adds.size());
        assertEquals(2, service.removals.size());
        assertSame(first, service.removals.get(1));
    }

    @Test
    public void destroyWithoutStopRemovesOnceAndCannotReopen() throws Exception {
        service.updateNetworkCallback(true, true);
        NetworkCallback owner = service.active;
        service.closeNetworkCallback();
        service.closeNetworkCallback();
        service.updateNetworkCallback(false, true);
        assertNull(service.active);
        assertFalse(accepts(owner));
        assertEquals(1, service.adds.size());
        assertEquals(1, service.removals.size());
        assertSame(owner, service.removals.get(0));
    }

    @Test
    public void concurrentActivationsHaveOneOwner() throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        List<FutureTask<Void>> tasks = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            FutureTask<Void> task = new FutureTask<>(() -> {
                start.await();
                service.updateNetworkCallback(true, true);
                return null;
            });
            tasks.add(task);
            new Thread(task).start();
        }
        start.countDown();
        for (FutureTask<Void> task : tasks) {
            task.get(10, TimeUnit.SECONDS);
        }
        assertEquals(1, service.adds.size());
        service.unregisterNetworkCallback();
        assertEquals(1, service.removals.size());
        assertNull(service.active);
    }
}

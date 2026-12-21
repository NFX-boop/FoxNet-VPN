package com.foxnet.app.services.speedtest;

import com.foxnet.app.database.entity.ServerEntity;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.junit.After;
import org.junit.Test;
import static org.junit.Assert.*;

public class LoginRaceTest {
    private final ExecutorService pool = Executors.newFixedThreadPool(LoginRace.WORKERS);
    private final AtomicBoolean live = new AtomicBoolean(true);
    private final AtomicInteger probes = new AtomicInteger();
    private final CountDownLatch retry = new CountDownLatch(1);
    private final LoginRace.Events events = new LoginRace.Events() {
        public void probe(int index, int round, int code, long ms, boolean cancelled) {
            probes.incrementAndGet();
        }
        public void summary(int round, int total, int auth, int port, boolean again) {
            if (again) retry.countDown();
        }
    };
    @After public void close() { pool.shutdownNow(); }

    private int race(int count, LoginRace.Probe<Integer> probe, boolean cold) throws Exception {
        return LoginRace.run(count, pool, probe, events, live::get, () -> cold, 5000, 5);
    }

    @Test public void allCandidatesIncluded() {
        for (int count : new int[]{1, 7, 10}) {
            List<ServerEntity> nodes = new ArrayList<>();
            for (int i = 0; i < count; i++) nodes.add(ServerEntity.builder().id(i+1)
                    .name((i < 4 ? "Premium " : "Regular ") + i).build());
            assertEquals(nodes, SpeedTestUtils.selectServersForTesting(nodes));
        }
    }

    @Test public void lastRegularNodeCanWin() throws Exception {
        assertEquals(9, race(10, (index, round) -> {
            if (index != 9) throw new LoginRace.Failure(609);
            return index;
        }, true));
    }

    @Test public void firstSuccessDoesNotWaitForSlowPeer() throws Exception {
        CountDownLatch waiting = new CountDownLatch(1);
        CountDownLatch cancelled = new CountDownLatch(1);
        assertEquals(1, race(2, (index, round) -> {
            if (index == 0) {
                waiting.countDown();
                try { Thread.sleep(10000); } finally { cancelled.countDown(); }
            }
            if (!waiting.await(2, TimeUnit.SECONDS)) throw new IllegalStateException();
            return index;
        }, true));
        assertTrue(cancelled.await(2, TimeUnit.SECONDS));
    }

    @Test public void allFast609RetriesExactlyOnce() {
        assertThrows(LoginRace.Failure.class, () -> race(10, (i,r) -> {
            throw new LoginRace.Failure(609);
        }, true));
        assertEquals(20, probes.get());
    }

    @Test public void secondRoundCanRecover() throws Exception {
        assertEquals(2, race(7, (i,r) -> {
            if (r == 1) throw new LoginRace.Failure(609);
            return r;
        }, true));
    }

    @Test public void noExtraRoundDuringRestore() {
        assertThrows(LoginRace.Failure.class, () -> race(7, (i,r) -> {
            throw new LoginRace.Failure(609);
        }, false));
        assertEquals(7, probes.get());
    }

    @Test public void mixedFailuresDoNotInvalidateCredentials() {
        LoginRace.Failure failure = assertThrows(LoginRace.Failure.class, () -> race(7,
                (i,r) -> { throw new LoginRace.Failure(i == 0 ? 401 : 609); }, true));
        assertEquals(0, failure.code);
        assertEquals(7, probes.get());
    }

    @Test public void unanimous401IsAuth() {
        LoginRace.Failure failure = assertThrows(LoginRace.Failure.class, () -> race(7,
                (i,r) -> { throw new LoginRace.Failure(401); }, true));
        assertEquals(401, failure.code);
        assertEquals(7, probes.get());
    }

    @Test public void offlineBeforeSecondRoundCancelsRetry() {
        AtomicInteger checks = new AtomicInteger();
        assertThrows(LoginRace.Failure.class, () -> LoginRace.run(1, pool,
                (i,r) -> { throw new LoginRace.Failure(609); }, events, live::get,
                () -> checks.incrementAndGet() == 1, 5000, 1));
        assertEquals(1, probes.get());
    }

    @Test public void stopDuringPause() throws Exception {
        FutureTask<Integer> running = new FutureTask<>(() -> LoginRace.run(1, pool,
                (i,r) -> { throw new LoginRace.Failure(609); }, events, live::get, () -> true, 6000, 4000));
        Thread caller = new Thread(running);
        caller.start();
        assertTrue(retry.await(2, TimeUnit.SECONDS));
        live.set(false);
        caller.interrupt();
        ExecutionException ex = assertThrows(ExecutionException.class, () -> running.get(2, TimeUnit.SECONDS));
        assertTrue(ex.getCause() instanceof InterruptedException);
        assertEquals(1, probes.get());
    }

    @Test public void noStaleSuccess() {
        assertThrows(InterruptedException.class, () -> race(1, (i,r) -> {
            live.set(false);
            return 1;
        }, true));
    }

    @Test public void overallTimeout() {
        assertThrows(TimeoutException.class, () -> LoginRace.run(1, pool, (i,r) -> {
            Thread.sleep(3000);
            return 1;
        }, events, live::get, () -> true, 40, 1));
    }

    @Test public void rejectsEmptyCandidates() {
        assertThrows(IllegalArgumentException.class, () -> race(0, (i,r) -> 1, true));
    }
}

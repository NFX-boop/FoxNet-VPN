package com.foxnet.app.services.speedtest;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

/** One deadline across both rounds. Each failed probe reports its own outcome, not the last exception. */
final class LoginRace {
    static final int WORKERS = 5; // Ten nodes can all finish two 10 s batches within the 30 s deadline.
    static final int FULL_POOL = 10;
    static final int INVALID_RESPONSE = -2;
    static final int INTERNAL_ERROR = -3;

    static final class Failure extends Exception {
        final int code;
        Failure(int code) { this.code = code; }
    }

    interface Probe<T> {
        T run(int index, int round) throws Exception;
    }

    interface Events {
        void probe(int index, int round, int code, long ms, boolean cancelled);
        void summary(int round, int total, int auth, int port, boolean retry);
    }

    static <T> T run(int size, ExecutorService executor, Probe<T> probe, Events events,
                     BooleanSupplier live, BooleanSupplier retryAllowed, long budgetMs,
                     long pauseMs) throws InterruptedException, TimeoutException, Failure {
        if (size <= 0) throw new IllegalArgumentException("Empty candidate set");
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(budgetMs);
        for (int pass = 1; ; pass++) {
            checkLive(live);
            final int round = pass;
            AtomicInteger auth = new AtomicInteger();
            AtomicInteger port = new AtomicInteger();
            AtomicInteger quick = new AtomicInteger();
            List<Callable<T>> jobs = new ArrayList<>(size);
            for (int i = 0; i < size; i++) {
                final int index = i;
                jobs.add(() -> {
                    checkLive(live);
                    long start = System.nanoTime();
                    int code = INTERNAL_ERROR;
                    try {
                        T result = probe.run(index, round);
                        if (result == null) throw new Failure(INVALID_RESPONSE);
                        code = 200;
                        checkLive(live);
                        return result;
                    } catch (Failure failed) {
                        code = failed.code;
                        if (code == 401) auth.incrementAndGet();
                        if (code == 609) port.incrementAndGet();
                        throw failed;
                    } finally {
                        long ms = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
                        if (code == 609 && ms <= 2000) quick.incrementAndGet();
                        events.probe(index, round, code, ms, Thread.currentThread().isInterrupted() || !live.getAsBoolean());
                    }
                });
            }
            long left = deadline - System.nanoTime();
            if (left <= 0) throw new TimeoutException();
            try {
                T winner = executor.invokeAny(jobs, left, TimeUnit.NANOSECONDS);
                checkLive(live);
                return winner;
            } catch (ExecutionException failed) {
                checkLive(live);
                boolean retry = round == 1 && size <= FULL_POOL && quick.get() == size
                        && deadline - System.nanoTime() > TimeUnit.MILLISECONDS.toNanos(pauseMs)
                        && retryAllowed.getAsBoolean();
                events.summary(round, size, auth.get(), port.get(), retry);
                if (auth.get() == size) throw new Failure(401);
                if (!retry) throw new Failure(0);
                Thread.sleep(pauseMs);
                checkLive(live);
                if (!retryAllowed.getAsBoolean()) throw new Failure(0);
            }
        }
    }

    private static void checkLive(BooleanSupplier live) throws InterruptedException {
        if (Thread.currentThread().isInterrupted() || !live.getAsBoolean()) throw new InterruptedException();
    }
}

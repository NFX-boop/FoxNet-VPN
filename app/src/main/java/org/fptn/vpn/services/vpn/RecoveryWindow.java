package com.foxnet.app.services.vpn;

/**
 * Owned by one user start, shared across TUN replacement and server handoff.
 * A short-lived open must not buy another full set of attempts.
 */
final class RecoveryWindow {
    enum Action { SOCKET, LOGIN, REBUILD, SCAN, EXHAUSTED }

    private int used;
    private int onServer;

    synchronized int used() {
        return used;
    }

    // Only called on failure. Idle connections are never disconnected by a timer.
    synchronized boolean finishIfStable(long openMs, boolean received) {
        if (openMs <= 30_000 || (!received && openMs < 90_000)) return false;
        used = onServer = 0;
        return true;
    }

    synchronized Action next(int limit, int switchAt) {
        if (limit != Integer.MAX_VALUE && used >= limit) return Action.EXHAUSTED;
        if (used < Integer.MAX_VALUE) used++;
        if (onServer < Integer.MAX_VALUE) onServer++;
        if (switchAt > 0 && onServer >= switchAt) {
            onServer = 0;
            return Action.SCAN;
        }
        if (onServer == 3) return Action.LOGIN;
        if (onServer == 4) return Action.REBUILD;
        return Action.SOCKET;
    }
}

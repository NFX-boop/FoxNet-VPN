package com.foxnet.app.services.vpn;

/**
 * Owned by one user start, shared across TUN replacement and server handoff.
 * A short-lived open must not buy another full set of attempts.
 */
final class RecoveryWindow {
    enum Action { SOCKET, LOGIN, REBUILD, SCAN, EXHAUSTED }

    private int used;
    private int onServer;
    private int scanBackoff;
    private boolean selected;
    private Integer pinned;

    // null means the user picked Auto. Resolving Auto or resuming a wait
    // with a concrete node must never turn it into a manual selection.
    synchronized boolean selectOnce(Integer server) {
        if (selected) return false;
        pinned = server;
        selected = true;
        return true;
    }

    synchronized Integer pinnedServer() {
        return pinned;
    }

    synchronized int threshold(boolean enabled, int configured, int limit) {
        return selected && pinned == null && enabled ? Math.min(configured, limit) : 0;
    }

    synchronized Action nextRestore(int limit, int switchAt, boolean failedLogin) {
        // A failed login is already a live probe of this server. Charge the
        // next scan once, just as when the ordinary socket threshold is hit.
        if (!selected || pinned != null) switchAt = 0;
        return next(limit, failedLogin && switchAt > 0 ? 1 : switchAt);
    }

    // A VPN capability may carry one underlying transport. Use that solely
    // as a hint for an already failed socket, never to disconnect a live one.
    private enum Transport { UNKNOWN, WIFI, CELLULAR }
    private Transport atOpen = Transport.UNKNOWN;
    private Transport latest = Transport.UNKNOWN;

    synchronized void observePath(boolean wifi, boolean cell) {
        if (wifi == cell) return;
        latest = cell ? Transport.CELLULAR : Transport.WIFI;
        if (atOpen == Transport.UNKNOWN) atOpen = latest;
    }

    synchronized void opened() {
        atOpen = latest;
    }

    synchronized Action nextSocket(int limit, int switchAt) {
        Action action = next(limit, switchAt);
        if (atOpen != latest && action == Action.SOCKET) return Action.LOGIN;
        return action;
    }

    synchronized int used() {
        return used;
    }

    // Only repeated failed Auto scans are paced. A fresh route or a successful
    // login clears the delay, never the session's finite attempt counter.
    synchronized int failedScanDelaySeconds(int configured) {
        int seconds = Math.max(configured, 1 << scanBackoff);
        scanBackoff = Math.min(3, scanBackoff + 1);
        return seconds;
    }

    synchronized void resetScanDelay() {
        scanBackoff = 0;
    }

    // Only called on failure. Idle connections are never disconnected by a timer.
    synchronized boolean finishIfStable(long openMs, boolean received) {
        if (openMs <= 30_000 || (!received && openMs < 90_000)) return false;
        used = onServer = scanBackoff = 0;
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

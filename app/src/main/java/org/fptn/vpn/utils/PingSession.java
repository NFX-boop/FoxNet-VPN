package com.foxnet.app.utils;

import java.io.IOException;
import java.net.Socket;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

/** Only the visible list owns TCP probes. A service start also cancels them for tile/notification starts. */
public final class PingSession {
    private static final AtomicReference<PingSession> active = new AtomicReference<>();
    private final Set<Socket> sockets = new HashSet<>();

    public static PingSession begin() {
        PingSession next = new PingSession();
        PingSession previous = active.getAndSet(next);
        if (previous != null) previous.closeSockets();
        return next;
    }

    public static void cancelActive() {
        PingSession previous = active.getAndSet(null);
        if (previous != null) previous.closeSockets();
    }

    public boolean live() { return active.get() == this; }

    public synchronized boolean track(Socket socket) {
        return live() && sockets.add(socket);
    }

    public synchronized void forget(Socket socket) { sockets.remove(socket); }

    public void stop() {
        if (active.compareAndSet(this, null)) closeSockets();
    }

    private void closeSockets() {
        ArrayList<Socket> pending;
        synchronized (this) {
            pending = new ArrayList<>(sockets);
            sockets.clear();
        }
        for (Socket socket : pending) {
            try { socket.close(); } catch (IOException ignored) { }
        }
    }
}

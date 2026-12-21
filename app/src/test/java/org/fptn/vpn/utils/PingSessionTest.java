package com.foxnet.app.utils;

import java.net.Socket;
import org.junit.Test;
import static org.junit.Assert.*;

public class PingSessionTest {
    @Test public void startCancelsOnlyCurrentProbes() throws Exception {
        PingSession old = PingSession.begin();
        try (Socket first = new Socket(); Socket second = new Socket()) {
            assertTrue(old.track(first));
            PingSession next = PingSession.begin();
            assertTrue(first.isClosed());
            assertFalse(old.track(second));
            assertTrue(next.track(second));
            old.stop();
            assertTrue(next.live());
            assertFalse(second.isClosed());
            PingSession.cancelActive();
            assertTrue(second.isClosed());
            assertFalse(next.live());
        } finally {
            PingSession.cancelActive();
        }
    }
}

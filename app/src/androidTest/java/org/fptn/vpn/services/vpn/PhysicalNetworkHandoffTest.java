// SPDX-License-Identifier: GPL-3.0-or-later
package com.foxnet.app.services.vpn;

import static com.foxnet.app.enums.NetworkType.*;
import static com.foxnet.app.utils.NetworkAddressSnapshotTest.snapshot;
import static org.junit.Assert.*;

import androidx.test.ext.junit.runners.AndroidJUnit4;

import com.foxnet.app.services.vpn.FptnService.PhysicalNetwork;
import com.foxnet.app.utils.NetworkUtils.AddressSnapshot;

import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class PhysicalNetworkHandoffTest {
    private final PhysicalNetwork<String> path = new PhysicalNetwork<>();

    private final AddressSnapshot x;
    private final AddressSnapshot y;

    public PhysicalNetworkHandoffTest() throws Exception {
        x = snapshot("wlan0", "192.168.1.10");
        y = snapshot("wlan0", "192.168.1.11");
        path.available("A");
        path.capabilities("A", WIFI);
        path.properties("A", x);
        path.begin(1);
    }

    private boolean signal() {
        return path.observe(1, true, true, true);
    }

    @Test
    public void sameSsidRoamAndDifferentWifiWithSameAddressAreSilent() {
        path.available(new String("A"));
        path.properties("A", x);
        assertFalse(signal());
        path.available("B");
        assertTrue(path.matches(new String("B")));
        path.capabilities("B", WIFI);
        assertFalse(signal());
        path.properties("B", x);
        assertFalse(signal());
    }

    @Test
    public void wifiOnlyChangeAndLateEventsFromOldNetwork() {
        path.lost("A");
        assertFalse(signal());
        path.available("B");
        path.properties("B", y);
        assertFalse(signal());
        path.lost("A");
        path.capabilities("A", CELLULAR);
        path.properties("A", x);
        assertFalse(signal());
        path.capabilities("B", WIFI);
        assertTrue(signal());
        path.lost("A");
        assertTrue(path.matches("B"));
        assertFalse(signal());
    }

    @Test
    public void standbyDoesNothingUntilDefaultChangesAndEachDirectionSignalsOnce() throws Exception {
        AddressSnapshot mobile = snapshot("rmnet0", "100.64.10.1");
        path.capabilities("reserve", CELLULAR);
        path.properties("reserve", mobile);
        assertFalse(signal());
        path.available("reserve");
        path.capabilities("reserve", CELLULAR);
        assertFalse(signal());
        path.properties("reserve", mobile);
        assertTrue(signal());
        path.capabilities("reserve", CELLULAR);
        assertFalse(signal());
        path.available("A");
        path.capabilities("A", WIFI);
        assertFalse(signal());
        path.properties("A", x);
        assertTrue(signal());
        assertFalse(signal());
    }

    @Test
    public void typeHandoffDoesNotCountLaterDualStackCompletionTwice() throws Exception {
        path.properties("A", snapshot("wlan0", "192.168.1.10", "2001:db8:1::1"));
        assertFalse(signal());
        path.available("B");
        path.capabilities("B", CELLULAR);
        assertFalse(signal());
        path.properties("B", snapshot("rmnet0", "192.168.1.10"));
        assertTrue(signal());
        path.properties("B", snapshot("rmnet0", "192.168.1.10", "2001:db8:2::1"));
        assertFalse(signal());
    }

    @Test
    public void flagsSelectOnlyTheirOwnReason() {
        for (int mode = 0; mode < 4; mode++) {
            boolean ip = (mode & 2) != 0;
            boolean type = (mode & 1) != 0;
            path.available("A");
            path.capabilities("A", WIFI);
            path.properties("A", x);
            path.begin(1);
            path.properties("A", y);
            assertEquals(ip, path.observe(1, true, ip, type));
            path.available("B");
            path.capabilities("B", CELLULAR);
            assertFalse(path.observe(1, true, ip, type));
            path.properties("B", y);
            assertEquals(type, path.observe(1, true, ip, type));
            assertFalse(path.observe(1, true, ip, type));
        }
    }

    @Test
    public void unknownAndLostCannotEraseLastConfirmedSnapshot() throws Exception {
        path.properties("A", AddressSnapshot.UNKNOWN);
        assertFalse(signal());
        path.properties("A", y);
        assertTrue(signal());
        path.available("vpn");
        path.capabilities("vpn", UNKNOWN);
        path.properties("vpn", snapshot("tun0", "10.0.0.2"));
        assertFalse(signal());
        path.lost("vpn");
        path.properties("vpn", x);
        assertFalse(signal());
        path.available("B");
        path.capabilities("B", WIFI);
        path.properties("B", y);
        assertFalse(signal());
    }

    @Test
    public void newSessionDuringLossSeedsFromFirstCompletePair() {
        path.lost("A");
        path.begin(2);
        path.available("B");
        path.capabilities("B", ETHERNET);
        path.properties("B", y);
        assertFalse(signal()); // stale session
        assertFalse(path.observe(2, true, true, true));
        path.properties("B", x);
        assertTrue(path.observe(2, true, true, true));
    }

    @Test
    public void changesBeforeConnectedAreOnlyInitialization() throws Exception {
        path.properties("A", snapshot("wlan0", "fd01::1"));
        assertFalse(path.observe(1, false, true, true));
        assertFalse(signal());
        path.properties("A", snapshot("wlan0", "fd01::2"));
        assertTrue(signal());
        assertFalse(signal());
    }

    @Test
    public void sameNetworkRecoversWithoutAnotherLinkEvent() {
        path.capabilities("A", UNKNOWN);
        assertFalse(signal());
        path.capabilities("A", WIFI);
        assertFalse(signal());
        // A new connection must be seeded from the current link, not the old session.
        path.begin(2);
        path.properties("A", y);
        assertTrue(path.observe(2, true, true, false));
        assertFalse(path.observe(2, true, true, false));
    }

    @Test
    public void lastPropertiesDuringTemporaryUnknownAreUsedOnlyAfterConfirmation() {
        path.capabilities("A", UNKNOWN);
        path.properties("A", y);
        assertFalse(signal());
        path.capabilities("A", WIFI);
        assertTrue(signal());
        assertFalse(signal());
    }

    @Test
    public void unknownCannotResurrectAnExplicitlyEmptyLink() {
        path.capabilities("A", UNKNOWN);
        path.properties("A", AddressSnapshot.UNKNOWN);
        path.capabilities("A", WIFI);
        path.begin(2);
        path.properties("A", y);
        assertFalse(path.observe(2, true, true, true));
    }

    @Test
    public void newNetworkNeverBorrowsThePreviousLinksAddresses() {
        path.available("B");
        path.capabilities("B", CELLULAR);
        assertFalse(signal());
        path.properties("A", x);
        path.lost("A");
        assertFalse(signal());
        path.properties("B", y);
        assertTrue(signal());
        assertFalse(signal());
    }

    @Test
    public void typeChangeOnSameNetworkDoesNotNeedAnIdenticalLinkEvent() {
        path.capabilities("A", CELLULAR);
        assertTrue(path.observe(1, true, false, true));
        path.capabilities("A", CELLULAR);
        assertFalse(path.observe(1, true, false, true));
        path.properties("A", x);
        assertFalse(path.observe(1, true, false, true));
    }

    @Test
    public void typeAndAddressDeliveredSeparatelyGiveOnlyOneHandoff() {
        path.capabilities("A", CELLULAR);
        int signals = signal() ? 1 : 0;
        path.properties("A", y);
        if (signal()) signals++;
        assertEquals(1, signals);
        assertFalse(signal());
    }

    @Test
    public void ipOnlyStillSeesChangedAddressAfterTypeUpdate() {
        path.capabilities("A", CELLULAR);
        assertFalse(path.observe(1, true, true, false));
        path.properties("A", y);
        assertTrue(path.observe(1, true, true, false));
        assertFalse(path.observe(1, true, true, false));
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
package com.foxnet.app.utils;

import static com.foxnet.app.utils.NetworkUtils.AddressSnapshot.UNKNOWN;
import static org.junit.Assert.*;

import android.system.OsConstants;

import androidx.test.ext.junit.runners.AndroidJUnit4;

import com.foxnet.app.utils.NetworkUtils.AddressSnapshot;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.net.Inet6Address;
import java.net.InetAddress;

@RunWith(AndroidJUnit4.class)
public class NetworkAddressSnapshotTest {
    // Shared synthetic input for the handoff tests. No hidden LinkAddress constructor.
    public static AddressSnapshot snapshot(String iface, String... addresses) throws Exception {
        AddressSnapshot.Builder builder = new AddressSnapshot.Builder(iface);
        for (String text : addresses) {
            builder.add(InetAddress.getByName(text), text.contains(":") ? 64 : 24, 0);
        }
        return builder.build();
    }

    private static AddressSnapshot temporary(String ip, int prefix) throws Exception {
        return new AddressSnapshot.Builder("wlan0")
                .add(InetAddress.getByName(ip), prefix, OsConstants.IFA_F_TEMPORARY).build();
    }

    @Test
    public void orderDuplicatesAndScopeAreImmaterial() throws Exception {
        AddressSnapshot first = snapshot("wlan0", "fd00::2", "10.0.0.1", "fd00::1", "fd00::2");
        assertEquals(first.key(), snapshot("wlan1", "fd00::1", "fd00::2", "10.0.0.1").key());
        byte[] raw = InetAddress.getByName("fd00::1").getAddress();
        assertEquals(snapshot("wlan0", "fd00::1").key(), new AddressSnapshot.Builder("wlan0")
                .add(Inet6Address.getByAddress(null, raw, 9), 64, 0).build().key());
    }

    @Test
    public void december11LinkLocalToDummyCannotTriggerReconnect() throws Exception {
        AddressSnapshot wlan = snapshot("wlan1", "fe80::1");
        AddressSnapshot dummy = snapshot("dummy0", "fe80::2");
        assertSame(UNKNOWN, wlan);
        assertSame(UNKNOWN, dummy);
        assertFalse(wlan.changedTo(dummy));
        AddressSnapshot known = snapshot("wlan1", "192.168.3.2");
        assertSame(known, known.advance(wlan).advance(dummy));
        assertFalse(known.changedTo(snapshot("wlan1", "192.168.3.2", "fe80::2")));
    }

    @Test
    public void unusableAddressesAndVirtualLinksAreUnknown() throws Exception {
        for (String iface : new String[]{null, "", "tun0", "TUN2", "dummy0", "lo", "lo1"}) {
            assertSame(UNKNOWN, snapshot(iface, "10.0.0.1", "fd00::5"));
        }
        assertSame(UNKNOWN, snapshot("wlan0", "0.0.0.0", "127.0.0.1", "169.254.1.1",
                "224.0.0.1", "255.255.255.255", "::", "::1", "ff02::1", "fe80::1"));
        assertSame(UNKNOWN, AddressSnapshot.from(null));
        for (int bad : new int[]{OsConstants.IFA_F_TENTATIVE, OsConstants.IFA_F_DADFAILED,
                OsConstants.IFA_F_DEPRECATED}) {
            assertSame(UNKNOWN, new AddressSnapshot.Builder("wlan0")
                    .add(InetAddress.getByName("fd00::1"), 64, bad).build());
        }
    }

    @Test
    public void ipv4PrivateCgnatAndSecondaryRemainComparable() throws Exception {
        AddressSnapshot first = snapshot("wlan0", "10.1.1.2");
        assertTrue(first.changedTo(snapshot("wlan0", "10.1.1.3")));
        assertTrue(first.changedTo(snapshot("rmnet0", "100.64.0.2")));
        assertTrue(first.changedTo(snapshot("eth0", "172.16.0.5")));
        assertEquals(first.key(), new AddressSnapshot.Builder("wlan0")
                .add(InetAddress.getByName("10.1.1.2"), 24, OsConstants.IFA_F_SECONDARY).build().key());
    }

    @Test
    public void overlapDoesNotHideFinalReplacement() throws Exception {
        AddressSnapshot x = snapshot("eth0", "192.168.0.2");
        AddressSnapshot xy = snapshot("eth0", "192.168.0.2", "192.168.0.3");
        AddressSnapshot y = snapshot("eth0", "192.168.0.3");
        assertFalse(x.changedTo(xy));
        assertFalse(x.advance(xy).changedTo(x));
        assertTrue(x.advance(xy).advance(UNKNOWN).changedTo(y));
        assertFalse(x.advance(xy).advance(y).changedTo(y));
    }

    @Test
    public void stableUlaIpv6OnlyAndFamilyReplacement() throws Exception {
        AddressSnapshot x = snapshot("wlan0", "fd01::1");
        assertFalse(UNKNOWN.changedTo(x));
        assertFalse(x.changedTo(UNKNOWN));
        assertTrue(x.changedTo(snapshot("wlan0", "fd01::2")));
        assertTrue(x.changedTo(snapshot("wlan0", "2001:db8::1")));
        assertTrue(x.changedTo(snapshot("wlan0", "10.0.0.1")));
    }

    @Test
    public void privacyRotationUsesActualPrefixIncludingPartialByte() throws Exception {
        AddressSnapshot x = temporary("2001:db8:1:100::1", 57);
        assertTrue(x.isKnown());
        assertFalse(x.changedTo(temporary("2001:db8:1:17f::9", 57)));
        assertTrue(x.changedTo(temporary("2001:db8:1:180::9", 57)));
        assertFalse(temporary("2001:db8::1", 64).changedTo(temporary("2001:db8::2", 64)));
        assertSame(UNKNOWN, temporary("2001:db8::1", 128));
    }

    @Test
    public void dualStackTemporaryRotationAndPrefixReplacement() throws Exception {
        AddressSnapshot[] samples = new AddressSnapshot[3];
        int i = 0;
        for (String ip : new String[]{"2001:db8:a::1", "2001:db8:a::2", "2001:db8:b::2"}) {
            samples[i++] = new AddressSnapshot.Builder("wlan0")
                    .add(InetAddress.getByName("10.0.0.1"), 24, 0)
                    .add(InetAddress.getByName(ip), 64, OsConstants.IFA_F_TEMPORARY).build();
        }
        assertFalse(samples[0].changedTo(samples[1]));
        assertTrue(samples[0].advance(samples[1]).changedTo(samples[2]));
    }

    @Test
    public void unchangedIpv4CannotHideNewIpv6Prefix() throws Exception {
        AddressSnapshot a = snapshot("wlan0", "192.168.1.3", "2001:db8:a::1");
        AddressSnapshot b = snapshot("wlan0", "192.168.1.3", "2001:db8:b::1");
        assertTrue(a.changedTo(b));
        assertTrue(a.advance(snapshot("wlan0", "192.168.1.3")).changedTo(b));
    }
}

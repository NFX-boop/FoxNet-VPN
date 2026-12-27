package com.foxnet.app.services.vpn;

import org.junit.Test;
import static org.junit.Assert.*;

public class VpnDnsTest {
    @Test public void defaultPreservesNodeResolvers() {
        VpnDns v4 = new VpnDns(null, "10.0.0.53", " ");
        assertFalse(v4.custom);
        assertEquals("10.0.0.53", v4.ipv4);
        assertNull(v4.ipv6);
        assertFalse(v4.tunnelV6);
        VpnDns both = new VpnDns("", "10.0.0.53", "2001:db8::53");
        assertTrue(both.tunnelV6);
        assertFalse(both.custom);
        assertEquals("2001:db8::53", both.ipv6);
    }

    @Test public void overrideIsExclusiveEvenOnDualStackOrAfterSwitchingNodes() {
        for (String node : new String[]{"10.0.0.53", "1.1.1.1"}) {
            for (String ipv6 : new String[]{null, "2001:db8::53"}) {
                VpnDns plan = new VpnDns("1.1.1.1", node, ipv6);
                assertTrue(plan.custom);
                assertEquals("1.1.1.1", plan.ipv4);
                assertNull(plan.ipv6);
                assertEquals(ipv6 != null, plan.tunnelV6);
            }
        }
    }

    @Test public void onlyCanonicalAddressesAreAccepted() {
        for (String ip : new String[]{"9.9.9.9", "192.168.10.1", "10.0.0.53", "8.8.8.8"}) {
            assertTrue(VpnDns.validOverride(ip));
        }
        for (String ip : new String[]{null, "", "0.0.0.0", "127.0.0.1", "224.1.2.3", "255.255.255.255",
                "256.0.0.1", "1.1.1", "1.1.1.1.", "1.1.01.1", "1.1.1.-1", "name.org", "::1", "8.8.8.8:53"}) {
            assertFalse(VpnDns.validOverride(ip));
        }
    }

    @Test(expected = IllegalArgumentException.class)
    public void invalidImportedOverrideCannotSilentlyUseNode() {
        new VpnDns("127.0.0.1", "10.0.0.53", null);
    }

    @Test(expected = IllegalArgumentException.class)
    public void missingNodeResolverCannotBecomeSystemDns() {
        new VpnDns(null, null, null);
    }
}

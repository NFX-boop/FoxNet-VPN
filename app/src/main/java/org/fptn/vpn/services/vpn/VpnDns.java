package com.foxnet.app.services.vpn;

/** Explicit resolver selection, independent of the node's IPv6 tunnel support. */
public final class VpnDns {
    final String ipv4;
    final String ipv6;
    final boolean tunnelV6;
    final boolean custom;

    VpnDns(String override, String nodeV4, String nodeV6) {
        custom = override != null && !override.isEmpty();
        if (custom && !validOverride(override)) throw new IllegalArgumentException("Invalid custom DNS");
        ipv4 = custom ? override : nodeV4;
        if (ipv4 == null || ipv4.isEmpty()) throw new IllegalArgumentException("Missing DNS");
        tunnelV6 = nodeV6 != null && !nodeV6.trim().isEmpty();
        ipv6 = !custom && tunnelV6 ? nodeV6.trim() : null;
    }

    // No resolution on input. Accept canonical unicast IPv4, including private resolvers.
    public static boolean validOverride(String value) {
        if (value == null || value.length() < 7 || value.length() > 15) return false;
        String[] parts = value.split("\\.", -1);
        if (parts.length != 4) return false;
        for (int i = 0; i < parts.length; i++) {
            String part = parts[i];
            if (part.isEmpty() || part.length() > 3 || (part.length() > 1 && part.charAt(0) == '0')) return false;
            int n = 0;
            for (int j = 0; j < part.length(); j++) {
                char c = part.charAt(j);
                if (c < '0' || c > '9') return false;
                n = n * 10 + c - '0';
            }
            if (n > 255 || (i == 0 && (n == 0 || n == 127 || n >= 224))) return false;
        }
        return true;
    }
}

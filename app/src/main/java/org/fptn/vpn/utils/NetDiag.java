package com.foxnet.app.utils;

import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;

import com.elvishew.xlog.XLog;
import java.util.Locale;

/** Diagnostic events only contain local numeric IDs, counters and fixed vocabulary. */
public final class NetDiag {
    private NetDiag() {}

    public static void info(String format, Object... values) {
        XLog.tag("NetDiag").i(String.format(Locale.ROOT, format, values));
    }

    public static String country(String value) {
        return value != null && value.matches("[a-zA-Z]{2}") ? value.toUpperCase(Locale.ROOT) : "unknown";
    }

    public static String network(ConnectivityManager manager) {
        try {
            Network net = manager.getActiveNetwork();
            if (net == null) return "network=none";
            NetworkCapabilities caps = manager.getNetworkCapabilities(net);
            if (caps == null) return "network=unknown";
            return capabilities(caps);
        } catch (RuntimeException unavailable) {
            return "network=unknown";
        }
    }

    public static String capabilities(NetworkCapabilities caps) {
        return "network=" + NetworkUtils.getNetworkType(caps)
                + " wifi=" + caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                + " cell=" + caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
                + " vpn=" + caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                + " internet=" + caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                + " notSuspended=" + (android.os.Build.VERSION.SDK_INT < 28 ? "unknown"
                        : Boolean.toString(caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_SUSPENDED)))
                + " validated=" + caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
    }
}

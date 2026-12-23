/*
 * FPTN Android Client
 * Copyright (C) 2026  Skokov Stanislav, Enin Sergey
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 *
 * Website: https://fptn.org
 */

package com.foxnet.app.utils;

import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.system.OsConstants;

import com.elvishew.xlog.XLog;

import com.foxnet.app.enums.NetworkType;

import java.math.BigInteger;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.Collections;
import java.util.Enumeration;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

public class NetworkUtils {
    private static final String TAG = NetworkUtils.class.getSimpleName();

    public static final String UNKNOWN_IP = "UNKNOWN";

    /** Comparable addresses from one confirmed physical link. Never enumerate other interfaces. */
    public static final class AddressSnapshot {
        public static final AddressSnapshot UNKNOWN = new AddressSnapshot(
                Collections.emptySet(), Collections.emptySet(), Collections.emptySet());

        private final Set<String> ipv4;
        private final Set<String> stable6;
        private final Set<String> prefixes6;

        private AddressSnapshot(Set<String> ipv4, Set<String> stable6, Set<String> prefixes6) {
            this.ipv4 = ipv4;
            this.stable6 = stable6;
            this.prefixes6 = prefixes6;
        }

        public static AddressSnapshot from(LinkProperties link) {
            if (link == null) {
                return UNKNOWN;
            }
            Builder builder = new Builder(link.getInterfaceName());
            for (LinkAddress address : link.getLinkAddresses()) {
                builder.add(address.getAddress(), address.getPrefixLength(), address.getFlags());
            }
            return builder.build();
        }

        static final class Builder {
            private final boolean usable;
            private final Set<String> ipv4 = new TreeSet<>();
            private final Set<String> stable6 = new TreeSet<>();
            private final Set<String> prefixes6 = new TreeSet<>();

            Builder(String name) {
                String iface = name == null ? "" : name.trim().toLowerCase(Locale.ROOT);
                usable = !iface.isEmpty() && !iface.startsWith("tun") && !iface.startsWith("dummy")
                        && !iface.matches("lo[0-9]*");
            }

            Builder add(InetAddress address, int prefix, int flags) {
                if (!usable || address == null || address.isAnyLocalAddress() || address.isLoopbackAddress()
                        || address.isLinkLocalAddress() || address.isMulticastAddress()
                        || (flags & (OsConstants.IFA_F_TENTATIVE | OsConstants.IFA_F_DADFAILED
                        | OsConstants.IFA_F_DEPRECATED)) != 0) {
                    return this;
                }
                byte[] bytes = address.getAddress(); // Deliberately excludes IPv6 scope IDs.
                BigInteger value = new BigInteger(1, bytes);
                if (address instanceof Inet4Address) {
                    // IFA_F_TEMPORARY aliases IFA_F_SECONDARY for IPv4.
                    if (bytes[0] != 0 && (bytes[0] & 0xff) < 240) {
                        ipv4.add(value.toString(16));
                    }
                } else if (address instanceof Inet6Address && prefix > 0 && prefix <= 128) {
                    boolean temporary = (flags & OsConstants.IFA_F_TEMPORARY) != 0;
                    if (!temporary) {
                        stable6.add(value.toString(16));
                    }
                    // A temporary /128 provides no separable prefix for comparison.
                    if (!temporary || prefix < 128) {
                        prefixes6.add(value.shiftRight(128 - prefix).toString(16) + "/" + prefix);
                    }
                }
                return this;
            }

            AddressSnapshot build() {
                if (ipv4.isEmpty() && prefixes6.isEmpty()) {
                    return UNKNOWN;
                }
                return new AddressSnapshot(new TreeSet<>(ipv4), new TreeSet<>(stable6), new TreeSet<>(prefixes6));
            }
        }

        public boolean isKnown() {
            return this != UNKNOWN;
        }

        /** Deterministic local key for the existing connection field. Never log this value. */
        public String key() {
            return isKnown() ? ipv4 + "|" + stable6 + "|" + prefixes6 : UNKNOWN_IP;
        }

        private static boolean replaced(Set<String> old, Set<String> next) {
            return !old.isEmpty() && !next.isEmpty() && Collections.disjoint(old, next);
        }

        public boolean changedTo(AddressSnapshot next) {
            if (!isKnown() || !next.isKnown()) {
                return false;
            }
            boolean noSharedFamily = (ipv4.isEmpty() || next.ipv4.isEmpty())
                    && (prefixes6.isEmpty() || next.prefixes6.isEmpty());
            return noSharedFamily || replaced(ipv4, next.ipv4) || replaced(stable6, next.stable6)
                    || replaced(prefixes6, next.prefixes6);
        }

        // X -> {X,Y} keeps X as the comparison anchor until X actually disappears.
        private static Set<String> anchors(Set<String> old, Set<String> next) {
            if (old.isEmpty()) return next;
            if (next.isEmpty()) return old;
            Set<String> shared = new TreeSet<>(old);
            shared.retainAll(next);
            return shared;
        }

        public AddressSnapshot advance(AddressSnapshot next) {
            if (!next.isKnown()) return this;
            if (!isKnown() || changedTo(next)) return next;
            return new AddressSnapshot(anchors(ipv4, next.ipv4), anchors(stable6, next.stable6),
                    anchors(prefixes6, next.prefixes6));
        }
    }

    public static String getCurrentIPAddress() {
        try {
            Enumeration<NetworkInterface> networkInterfaceEnumeration = NetworkInterface.getNetworkInterfaces();
            while (networkInterfaceEnumeration.hasMoreElements()) {
                NetworkInterface networkInterface = networkInterfaceEnumeration.nextElement();
                Enumeration<InetAddress> inetAddressEnumeration = networkInterface.getInetAddresses();
                while (inetAddressEnumeration.hasMoreElements()) {
                    InetAddress inetAddress = inetAddressEnumeration.nextElement();
                    if (!inetAddress.isLoopbackAddress()
                            && (inetAddress instanceof Inet4Address || inetAddress instanceof Inet6Address)) {
                        XLog.tag(TAG).d("Current IP address [ip=%s, iface=%s]", inetAddress.getHostAddress(), networkInterface.getName());
                        return inetAddress.getHostAddress();
                    }
                }
            }
        } catch (SocketException e) {
            XLog.tag(TAG).e("Failed to resolve local IP address: %s", e.getMessage());
        }

        return UNKNOWN_IP;
    }

    public static NetworkType getActiveNetworkType(ConnectivityManager connectivityManager) {
        return Optional.ofNullable(connectivityManager.getActiveNetwork())
                .map(connectivityManager::getNetworkCapabilities)
                .map(NetworkUtils::getNetworkType)
                .orElse(NetworkType.UNKNOWN);
    }


    public static NetworkRequest createNetworkRequest() {
        return new NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
                .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
//                .addTransportType(NetworkCapabilities.TRANSPORT_USB)
//                .addTransportType(NetworkCapabilities.TRANSPORT_SATELLITE)
//                .addTransportType(NetworkCapabilities.TRANSPORT_BLUETOOTH)
//                .addTransportType(NetworkCapabilities.TRANSPORT_LOWPAN)
//                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI_AWARE)
                .build();
    }

    public static NetworkType getNetworkType(NetworkCapabilities capabilities) {
        if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
            return NetworkType.WIFI;
        } else if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) {
            return NetworkType.CELLULAR;
        } else if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) {
            return NetworkType.ETHERNET;
        } else {
            return NetworkType.UNKNOWN;
        }
    }

    /** A mobile call can suspend data while INTERNET and the IP stay assigned. */
    public static boolean cellularSuspended(NetworkCapabilities caps) {
        return android.os.Build.VERSION.SDK_INT >= 28 && caps != null
                && caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
                && !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                && !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                && !caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
                && !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_SUSPENDED);
    }

    public static boolean readyForRecovery(ConnectivityManager manager) {
        return Optional.ofNullable(manager.getActiveNetwork())
                .map(manager::getNetworkCapabilities)
                .map(caps -> caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                        && !cellularSuspended(caps))
                .orElse(false);
    }

    public static boolean isOnline(ConnectivityManager connectivityManager) {
        return Optional.ofNullable(connectivityManager.getActiveNetwork())
                .map(connectivityManager::getNetworkCapabilities)
                .map(networkCapabilities -> networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET))
                .orElse(false);
    }

}

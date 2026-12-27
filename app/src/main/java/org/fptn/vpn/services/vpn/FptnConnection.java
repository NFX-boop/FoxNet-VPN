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

package com.foxnet.app.services.vpn;

import static com.foxnet.app.enums.ConnectionSubnets.ALL_SUBNET;
import static com.foxnet.app.enums.ConnectionSubnets.FPTN_SERVER_SUBNET;
import static com.foxnet.app.enums.ConnectionSubnets.IP_V4_PREFIX_LENGTH;
import static com.foxnet.app.enums.ConnectionSubnets.IP_V6_PREFIX_LENGTH;
import static com.foxnet.app.enums.ConnectionSubnets.LOCAL_SUBNET;
import static com.foxnet.app.enums.ConnectionSubnets.LOCAL_TUN_INTERFACE_SUBNET;
import static com.foxnet.app.enums.ConnectionSubnets.TUN_ADDRESS;

import android.app.PendingIntent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.VpnService;
import android.os.Build;
import android.os.ParcelFileDescriptor;

import com.elvishew.xlog.XLog;

import com.foxnet.app.utils.AppExclusion;
import com.foxnet.app.network.DomainBlocker;
import com.foxnet.app.database.entity.ServerEntity;
import com.foxnet.app.enums.BypassCensorshipMethod;
import com.foxnet.app.enums.ConnectionSubnets;
import com.foxnet.app.enums.ConnectionStrategy;
import com.foxnet.app.enums.ConnectionState;
import com.foxnet.app.enums.NetworkType;
import com.foxnet.app.enums.PerAppVpnMode;
import com.foxnet.app.enums.SniSpoofingMode;
import com.foxnet.app.network.IPPacket;
import com.foxnet.app.network.Splitter;
import com.foxnet.app.services.websocket.DnsServers;
import com.foxnet.app.services.websocket.WebSocketAlreadyShutdownException;
import com.foxnet.app.services.websocket.WebSocketClientWrapper;
import com.foxnet.app.utils.DataRateCalculator;
import com.foxnet.app.utils.NetworkUtils;
import com.foxnet.app.utils.NetDiag;
import android.os.SystemClock;
import com.foxnet.app.utils.IPUtils;
import com.foxnet.app.ui.perappvpn.AppInfo;
import com.foxnet.app.exception.ErrorCode;
import com.foxnet.app.exception.PVNClientException;

import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.UnknownHostException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import inet.ipaddr.IPAddress;
import inet.ipaddr.IPAddressString;
import lombok.Getter;
import lombok.Setter;

public class FptnConnection extends Thread implements Splitter.Bridge {
    private static final String TAG = FptnConnection.class.getSimpleName();

    /**
     * Maximum packet size is constrained by the MTU
     */
    private static final int MAX_PACKET_SIZE = 1500;

    private static final ConnectionSubnets[] RESERVED_SUBNETS = {
            LOCAL_TUN_INTERFACE_SUBNET, FPTN_SERVER_SUBNET, LOCAL_SUBNET
    };

    /**
     * Google apps (YouTube, Gmail, ...) rely on these companion packages; without
     * them in the tunnel they break in allowed-only mode. Tunneled implicitly.
     */
    private static final String[] GOOGLE_SERVICE_PACKAGES = {
            "com.google.android.gms",   // Play Services
            "com.google.android.gsf",   // Services Framework
            "com.android.vending"       // Play Store
    };

    @Getter
    private final int connectionId;
    private final long createdMs = SystemClock.elapsedRealtime();
    private final AtomicLong openedMs = new AtomicLong();
    private volatile long lastInboundMs;
    private final AtomicLong firstRxPending = new AtomicLong();
    private final AtomicInteger readyChannels = new AtomicInteger();
    private int shortSessions;
    // Accessed only from the existing 1 s speed scheduler.
    private long sampleAtMs;
    private long sampleDown;
    private long sampleUp;
    private final FptnService service;

    @Getter
    private final ServerEntity serverEntity;
    private final WebSocketClientWrapper webSocketClient;

    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
    private final DataRateCalculator downloadRate = new DataRateCalculator(1000);
    private final DataRateCalculator uploadRate = new DataRateCalculator(1000);
    private final AtomicLong totalDownloadBytes = new AtomicLong(0);
    private final AtomicLong totalUploadBytes = new AtomicLong(0);
    private final Thread currentThread = this;

    @Getter
    private final AtomicInteger reconnectCount = new AtomicInteger(0);

    @Setter
    private PendingIntent configureVpnIntent;

    private final AtomicBoolean shutdownStarted = new AtomicBoolean();
    private volatile FptnService.Installation<ParcelFileDescriptor> working;
    private volatile FileOutputStream outputStream;

    private ParcelFileDescriptor workingDescriptor() {
        var generation = working;
        return generation == null ? null : generation.descriptor;
    }

    private volatile boolean tunNeedsRecreate = false;
    private volatile boolean connectedOnce = false;
    private volatile String pendingShutdownReason = null;

    @Getter
    private Instant connectionTime;
    private ScheduledFuture<?> onFailureScheduledTask;
    @Getter
    @Setter
    private String currentIPAddress;
    @Getter
    @Setter
    private NetworkType currentNetworkType;

    private final int maxReconnectCount;
    private final int fallbackThreshold; // 0 = disabled
    private final int delayBetweenAttempts;
    private final boolean restoreAttempt;
    private final PerAppVpnMode perAppVpnMode;
    private final List<AppInfo> appInfos;
    private final ConnectivityManager connectivityManager;
    private final DomainBlocker domainBlocker; // null when ad blocking and domain blacklist are disabled
    private final Set<String> bypassDomains; // null when split tunneling is off
    private final Map<Integer, Long> bypassAddresses; // outlives reconnects
    private volatile Splitter splitter;
    private final String customDnsIpv4; // null when custom DNS is disabled

    private List<String> allowedPackages;
    private List<String> disallowedPackages;

    public FptnConnection(final FptnService service,
                          final int connectionId,
                          final ServerEntity serverEntity,
                          final String currentIPAddress,
                          final NetworkType currentNetworkType,
                          final int maxReconnectCount,
                          final int fallbackThreshold,
                          final int delayBetweenAttempts,
                          final String sniHostName,
                          final BypassCensorshipMethod censorshipStrategy,
                          final SniSpoofingMode sniSpoofingMode,
                          final ConnectionStrategy connectionStrategy,
                          final PerAppVpnMode perAppVpnMode,
                          final List<AppInfo> appInfos,
                          final String preFetchedToken,
                          final ConnectivityManager connectivityManager,
                          final DomainBlocker domainBlocker,
                          final Set<String> bypassDomains,
                          final Map<Integer, Long> bypassAddresses,
                          final String customDnsIpv4,
                          final DnsServers preFetchedDnsServers,
                          final boolean restoreAttempt) {
        this.service = service;
        this.connectionId = connectionId;
        this.serverEntity = serverEntity;
        this.currentIPAddress = currentIPAddress;
        this.currentNetworkType = currentNetworkType;
        this.perAppVpnMode = perAppVpnMode;
        this.appInfos = appInfos;
        this.connectivityManager = connectivityManager;
        this.domainBlocker = domainBlocker;
        this.bypassDomains = bypassDomains;
        this.bypassAddresses = bypassAddresses;
        this.customDnsIpv4 = customDnsIpv4;
        this.maxReconnectCount = maxReconnectCount;
        this.fallbackThreshold = fallbackThreshold;
        this.delayBetweenAttempts = delayBetweenAttempts;
        this.restoreAttempt = restoreAttempt;
        this.webSocketClient = new WebSocketClientWrapper(
                this.serverEntity,
                TUN_ADDRESS.getIpV4Address(),
                TUN_ADDRESS.getIpV6Address(),
                this::onConnectionOpen,
                this::onMessageReceived,
                this::onConnectionFailure,
                this::protectSocket,
                sniHostName,
                censorshipStrategy,
                sniSpoofingMode,
                connectionStrategy,
                preFetchedToken,
                preFetchedDnsServers
        );
    }

    @Override
    public void run() {
        NetDiag.info("session_start connection=%d node=%d", connectionId, serverEntity.getId());
        try {
            if (shutdownStarted.get()) return;
            sendConnectionStateToService(ConnectionState.CONNECTING);

            // Leave the service's existing temporary TUN in place until the node
            // has answered. A recovery step owns exactly one login, including Auto.
            if (restoreAttempt && !prepareRecoveryLogin(false)) return;

            if (bypassDomains != null && !bypassDomains.isEmpty()) {
                Splitter created = new Splitter(bypassDomains, bypassAddresses, this);
                boolean accepted;
                synchronized (service.tuns) {
                    accepted = !shutdownStarted.get();
                    if (accepted) splitter = created;
                }
                if (!accepted) {
                    created.close();
                    return;
                }
            }

            setupTun();
            if (!service.tuns.working(service.tuns.current, working)) {
                throw new PVNClientException(ErrorCode.VPN_INTERFACE_ERROR);
            }
            webSocketClient.startWebSocket(this::isCurrentAttempt);
            configureConnectionTimeSpeedScheduler();

            byte[] byteBuffer = new byte[MAX_PACKET_SIZE];
            while (!currentThread.isInterrupted() && runTunReadLoop(byteBuffer)) {}
        } catch (PVNClientException e) {
            XLog.tag(TAG).w("[id=%d] VPN client error [code=%s, msg=%s]",
                    connectionId, e.errorCode, e.errorMessage);
            sendExceptionToService(e);
        } catch (IOException ex) {
            XLog.tag(TAG).w("[id=%d] VPN I/O error [%s]",
                    connectionId, ex.getMessage());
            pendingShutdownReason = FptnService.DISCONNECT_REASON_IO_ERROR;
        } catch (WebSocketAlreadyShutdownException e) {
            XLog.tag(TAG).w("[id=%d] WebSocket already shut down", connectionId);
            pendingShutdownReason = FptnService.DISCONNECT_REASON_CLOSED_UNEXPECTEDLY;
        } catch (InterruptedException e) {
            XLog.tag(TAG).i("[id=%d] Connection thread interrupted", connectionId);
        } catch (Exception e) {
            XLog.tag(TAG).e("[id=%d] Unexpected exception [type=%s, msg=%s, wsStarted=%b]",
                    connectionId, e.getClass().getSimpleName(), e.getMessage(), webSocketClient.isStarted());
            pendingShutdownReason = FptnService.DISCONNECT_REASON_UNEXPECTED_ERROR;
        } finally {
            // Give an already classified terminal loss a chance to replace W before close.
            try {
                sendConnectionStateToService(ConnectionState.DISCONNECTED, pendingShutdownReason);
            } finally {
                shutdown();
            }
        }
    }

    private boolean isCurrentAttempt() {
        var ticket = service.tuns.current;
        return !shutdownStarted.get() && ticket.owner == connectionId && service.tuns.live(ticket);
    }

    private boolean prepareRecoveryLogin(boolean refresh)
            throws PVNClientException, WebSocketAlreadyShutdownException {
        try {
            webSocketClient.prepareRestore(this::isCurrentAttempt, refresh);
            return true;
        } catch (PVNClientException e) {
            // Only a failed network login may accelerate Auto. A 401, DNS
            // failure or a socket error follows its own existing policy.
            if (e.errorCode != ErrorCode.CONNECT_TO_SERVER_ERROR) throw e;
            // A live socket retry already has a scheduler. Keep it when the
            // server is pinned, without charging a second attempt.
            if (refresh && fallbackThreshold <= 0) throw e;
            service.sendExceptionToService(e, connectionId, true);
            return false;
        }
    }

    private void setupTun() throws UnknownHostException, PVNClientException, WebSocketAlreadyShutdownException {
        var ledger = service.tuns;
        var ticket = ledger.current;
        if (!ledger.live(ticket) || ticket.owner != connectionId || shutdownStarted.get()) {
            throw new PVNClientException(ErrorCode.VPN_INTERFACE_ERROR);
        }
        VpnService.Builder builder;
        try {
            builder = prepareTun();
        } catch (SecurityException denied) {
            service.tuns.deny(connectionId);
            throw new PVNClientException(ErrorCode.VPN_INTERFACE_ERROR);
        } catch (UnknownHostException preparation) {
            // A failed address conversion before establish did not revoke a retry's B.
            if (ledger.live(ticket) && ticket.session.retryProtection && ledger.matches(ledger.selected, 0)) {
                throw new PVNClientException(ErrorCode.VPN_INTERFACE_ERROR);
            }
            throw preparation;
        }

        FptnService.Installation<ParcelFileDescriptor> previous = null;
        FptnService.Installation<ParcelFileDescriptor> before = null;
        FileOutputStream oldStream = null;
        try {
            synchronized (ledger) {
                if (shutdownStarted.get() || !ledger.live(ticket) || currentThread.isInterrupted()) {
                    throw new PVNClientException(ErrorCode.VPN_INTERFACE_ERROR);
                }
                before = ledger.selected;
                var next = ledger.install(ticket, connectionId, builder::establish);
                if (next == null) throw new PVNClientException(ErrorCode.VPN_INTERFACE_ERROR);

                previous = working;
                oldStream = outputStream;
                outputStream = null;
                working = next;
                if (!ledger.working(ticket, next)) throw new PVNClientException(ErrorCode.VPN_INTERFACE_ERROR);
                outputStream = new FileOutputStream(next.descriptor.getFileDescriptor());
                tunNeedsRecreate = false;
            }
        } catch (SecurityException denied) {
            ledger.deny(connectionId);
            throw new PVNClientException(ErrorCode.VPN_INTERFACE_ERROR);
        } finally {
            ledger.releaseReplacedBlocker(before);
            releaseTun(oldStream, previous);
        }
        NetDiag.info("tun_ready connection=%d node=%d elapsedMs=%d customDns=%b",
                connectionId, serverEntity.getId(), SystemClock.elapsedRealtime() - createdMs,
                customDnsIpv4 != null && !customDnsIpv4.isEmpty());
        XLog.tag(TAG).i("[id=%d] TUN interface established", connectionId);
    }

    private VpnService.Builder prepareTun() throws UnknownHostException, PVNClientException, WebSocketAlreadyShutdownException {
        VpnService.Builder builder = service.new Builder();
        builder.setMtu(MAX_PACKET_SIZE);
        builder.setBlocking(true);
        builder.setConfigureIntent(configureVpnIntent);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            builder.setMetered(false);
        }
        configurePerAppMode(builder);
        configureAddressesAndRoutes(builder);
        return builder;
    }

    private void releaseTun(FileOutputStream stream, FptnService.Installation<ParcelFileDescriptor> generation) {
        try {
            if (stream != null) stream.close();
        } catch (IOException | RuntimeException e) {
            XLog.tag(TAG).w("TUN output close failed");
        } finally {
            if (generation != null) generation.release();
        }
    }

    // Only the stream that actually failed may retire its generation.
    private void detachTun(FileOutputStream failed) {
        FileOutputStream stream;
        FptnService.Installation<ParcelFileDescriptor> generation;
        synchronized (service.tuns) {
            if (failed != null) {
                if (failed != outputStream || shutdownStarted.get() || currentThread.isInterrupted()
                        || working == null || service.tuns.selected != working) return;
                tunNeedsRecreate = true;
            }
            generation = working;
            working = null;
            stream = outputStream;
            outputStream = null;
            service.tuns.forget(generation);
        }
        releaseTun(stream, generation);
    }

    private FileInputStream openTunInput() {
        // Only borrow the descriptor while detachTun cannot retire it. Never read under this lock.
        synchronized (service.tuns) {
            ParcelFileDescriptor fd = workingDescriptor();
            return fd == null ? null : new FileInputStream(fd.getFileDescriptor());
        }
    }

    private boolean recreateDamagedTun() {
        synchronized (service.tuns) {
            var ticket = service.tuns.current;
            if (!tunNeedsRecreate || working != null || service.tuns.selected != null
                    || shutdownStarted.get() || currentThread.isInterrupted()
                    || ticket.owner != connectionId || !service.tuns.live(ticket)) return false;
            tunNeedsRecreate = false;
        }
        XLog.tag(TAG).i("[id=%d] TUN closed — recreating interface", connectionId);
        try {
            setupTun(); // Revalidates the ticket after preparation and before establish.
            XLog.tag(TAG).i("[id=%d] TUN interface recreated successfully", connectionId);
            return true;
        } catch (Exception e) {
            XLog.tag(TAG).e("[id=%d] Failed to recreate TUN: %s", connectionId, e.getMessage());
            return false;
        }
    }

    private boolean runTunReadLoop(byte[] byteBuffer) throws InterruptedException, WebSocketAlreadyShutdownException {
        try (FileInputStream inputStream = openTunInput()) {
            if (inputStream == null) return recreateDamagedTun();
            while (!currentThread.isInterrupted()) {
                int length = inputStream.read(byteBuffer);

                IPPacket packet = new IPPacket(byteBuffer, length);
                if (packet.isOk() && splitter != null && splitter.handleOutbound(packet)) {
                    continue;
                }

                if (packet.isOk() && domainBlocker != null) {
                    byte[] blockedResponse = domainBlocker.processPacket(packet);
                    if (blockedResponse == null) {
                        blockedResponse = domainBlocker.blockBySni(packet);
                    }
                    if (blockedResponse != null) {
                        FileOutputStream stream = outputStream;
                        if (stream != null) {
                            stream.write(blockedResponse);
                        }
                        continue;
                    }
                }

                uploadRate.update(length);
                totalUploadBytes.addAndGet(length);
                // If WebSocket isn't started (reconnecting), send() silently drops the packet.
                // No blocking/waiting on the native layer's reconnect state; the read loop
                // keeps draining the TUN interface regardless.
                webSocketClient.send(byteBuffer, length);

            }
        } catch (IOException ex) {
            if (tunNeedsRecreate) return recreateDamagedTun();
            XLog.tag(TAG).w("[id=%d] TUN interface closed: %s", connectionId, ex.getMessage());
        }
        return false;
    }

    boolean hasPackageRule(String name) {
        if (name == null) return false;
        for (AppInfo info : appInfos) {
            if (name.equals(info.getPackageName())) return true;
        }
        return false;
    }

    private void configurePerAppMode(VpnService.Builder builder) throws PVNClientException {
        boolean onlyAllowed = perAppVpnMode == PerAppVpnMode.ONLY_ALLOWED;
        boolean denyAll = onlyAllowed && appInfos.isEmpty();
        // An intentionally empty selection must also cover apps installed since the last TUN.
        if (allowedPackages == null || denyAll) {
            resolvePerAppLists();
        }
        int allowedCount = 0;
        for (String packageName : allowedPackages) {
            try {
                builder.addAllowedApplication(packageName);
                // Some Builders accept a package name even when it no longer resolves.
                service.getPackageManager().getApplicationInfo(packageName, 0);
                allowedCount++;
            } catch (PackageManager.NameNotFoundException e) {
                XLog.tag(TAG).w("[id=%d] Allowed package unavailable", connectionId);
            }
        }
        // Never establish an unrestricted TUN. A complete deny-all snapshot includes this service.
        if (onlyAllowed && (denyAll
                ? !disallowedPackages.contains(service.getPackageName())
                : allowedCount == 0)) {
            XLog.tag(TAG).w("[id=%d] Cannot apply per-app VPN selection", connectionId);
            throw new PVNClientException(ErrorCode.VPN_INTERFACE_ERROR);
        }
        for (String packageName : disallowedPackages) {
            try {
                builder.addDisallowedApplication(packageName);
            } catch (PackageManager.NameNotFoundException e) {
                if (denyAll) {
                    XLog.tag(TAG).w("[id=%d] Incomplete per-app VPN exclusion list", connectionId);
                    throw new PVNClientException(ErrorCode.VPN_INTERFACE_ERROR);
                }
                XLog.tag(TAG).w("[id=%d] Package not found, skipping [pkg=%s]", connectionId, packageName);
            }
        }
    }

    private void resolvePerAppLists() {
        allowedPackages = new ArrayList<>();
        disallowedPackages = new ArrayList<>();

        if (perAppVpnMode == PerAppVpnMode.OFF) {
            disallowedPackages.add(service.getPackageName());
            addAlwaysExcludedApps();
        } else if (perAppVpnMode == PerAppVpnMode.ONLY_ALLOWED) {
            if (appInfos.isEmpty()) {
                // No apps selected: disallow every installed app so no user traffic is tunneled
                for (ApplicationInfo appInfo : service.getPackageManager().getInstalledApplications(0)) {
                    disallowedPackages.add(appInfo.packageName);
                }
            } else {
                // Implicitly tunnel Google's companion services so Google apps
                // (YouTube, Gmail, ...) don't break in allowed-only mode.
                allowedPackages.addAll(Arrays.asList(GOOGLE_SERVICE_PACKAGES));
                AppExclusion exclusion = new AppExclusion(service);
                for (AppInfo appInfo : appInfos) {
                    String packageName = appInfo.getPackageName();
                    if (packageName.equalsIgnoreCase(service.getPackageName())) {
                        continue;
                    }
                    if (!serverEntity.isCensured() && exclusion.isExcluded(packageName)) {
                        continue;
                    }
                    allowedPackages.add(packageName);
                }
            }
        } else if (perAppVpnMode == PerAppVpnMode.EXCEPT_DISALLOWED) {
            disallowedPackages.add(service.getPackageName());
            for (AppInfo appInfo : appInfos) {
                disallowedPackages.add(appInfo.getPackageName());
            }
            addAlwaysExcludedApps();
        }
    }

    private void addAlwaysExcludedApps() {
        if (serverEntity.isCensured()) {
            return;
        }
        AppExclusion exclusion = new AppExclusion(service);
        for (ApplicationInfo appInfo : service.getPackageManager().getInstalledApplications(0)) {
            if (exclusion.isExcluded(appInfo.packageName)) {
                disallowedPackages.add(appInfo.packageName);
            }
        }
    }

    public void shutdown() {
        if (!shutdownStarted.compareAndSet(false, true)) return;
        XLog.tag(TAG).i("[id=%d] Shutting down [alreadyInterrupted=%b]",
                connectionId, currentThread.isInterrupted());
        if (!currentThread.isInterrupted()) currentThread.interrupt();
        detachTun(null);
        try {
            if (splitter != null) {
                splitter.close();
                splitter = null;
            }
        } finally {
            try {
                webSocketClient.shutdown();
            } finally {
                scheduler.shutdown();
            }
        }
    }

    private void configureConnectionTimeSpeedScheduler() {
        try {
            connectionTime = Instant.now();
            sampleAtMs = SystemClock.elapsedRealtime();
            scheduler.scheduleWithFixedDelay(() -> {
                long now = SystemClock.elapsedRealtime();
                if (now - sampleAtMs >= 15000) {
                    long down = totalDownloadBytes.get();
                    long up = totalUploadBytes.get();
                    long last = lastInboundMs;
                    NetDiag.info("traffic connection=%d node=%d windowMs=%d tunIn=%d tunOut=%d lastRxAgoMs=%d open=%b",
                            connectionId, serverEntity.getId(), now - sampleAtMs, down - sampleDown, up - sampleUp,
                            last == 0 ? -1 : Math.max(0, now - last), openedMs.get() != 0);
                    sampleAtMs = now;
                    sampleDown = down;
                    sampleUp = up;
                }
                String downloadSpeed = downloadRate.getFormatString();
                String uploadSpeed = uploadRate.getFormatString();
                long durationInSeconds = (int) Duration.between(connectionTime, Instant.now()).getSeconds();
                sendSpeedInfoAndDurationToService(downloadSpeed, uploadSpeed, durationInSeconds,
                        totalDownloadBytes.get(), totalUploadBytes.get(),
                        downloadRate.getRateForSecond(), uploadRate.getRateForSecond());
            }, 1, 1, TimeUnit.SECONDS);
        } catch (RejectedExecutionException e) {
            XLog.tag(TAG).i("update speed task rejected by scheduler", e);
        }
    }

    private void configureAddressesAndRoutes(VpnService.Builder builder) throws UnknownHostException, PVNClientException, WebSocketAlreadyShutdownException {
        configureDns(builder);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            addRoutesWithExclusions(builder);
        } else {
            addComplementRoutes(builder);
        }
    }

    private void configureDns(VpnService.Builder builder) throws PVNClientException, WebSocketAlreadyShutdownException {
        final DnsServers dnsServers = webSocketClient.getDnsServers(this::isCurrentAttempt, restoreAttempt);
        if (dnsServers == null) throw new PVNClientException(ErrorCode.DNS_SERVER_ERROR);
        // Keep the node metadata request: it also determines TUN address families.
        // Adding a second resolver would let Android use it even with an explicit override.
        final VpnDns dns;
        try {
            dns = new VpnDns(customDnsIpv4, dnsServers.getIpv4(), dnsServers.getIpv6());
            builder.addDnsServer(dns.ipv4);
            builder.addRoute(dns.ipv4, IP_V4_PREFIX_LENGTH);
            if (dns.ipv6 != null) {
                builder.addDnsServer(dns.ipv6);
                builder.addRoute(dns.ipv6, IP_V6_PREFIX_LENGTH);
            }
        } catch (IllegalArgumentException invalid) {
            throw new PVNClientException(ErrorCode.DNS_SERVER_ERROR);
        }
        builder.addAddress(TUN_ADDRESS.getIpV4Address(), IP_V4_PREFIX_LENGTH);
        if (dns.tunnelV6) builder.addAddress(TUN_ADDRESS.getIpV6Address(), IP_V6_PREFIX_LENGTH);
        service.cacheDnsServers(serverEntity.getId(), dnsServers);
        NetDiag.info("dns_config connection=%d mode=%s dnsV6=%b tunV6=%b perApp=%s",
                connectionId, dns.custom ? "CUSTOM" : "NODE", dns.ipv6 != null, dns.tunnelV6, perAppVpnMode.name());
    }

    @androidx.annotation.RequiresApi(api = Build.VERSION_CODES.TIRAMISU)
    private void addRoutesWithExclusions(VpnService.Builder builder) throws UnknownHostException {
        for (ConnectionSubnets subnet : RESERVED_SUBNETS) {
            builder.excludeRoute(subnet.getAsIpV4Prefix());
            builder.excludeRoute(subnet.getAsIpV6Prefix());
        }
        builder.addRoute(ALL_SUBNET.getIpV4Address(), ALL_SUBNET.getV4prefix());
        builder.addRoute(ALL_SUBNET.getIpV6Address(), ALL_SUBNET.getV6prefix());
    }

    private void addComplementRoutes(VpnService.Builder builder) {
        List<String> excludedV4 = new ArrayList<>();
        for (ConnectionSubnets subnet : RESERVED_SUBNETS) {
            excludedV4.add(subnet.getAsIpV4PrefixAsString());
        }
        addComplement(builder, ALL_SUBNET.getAsIpV4PrefixAsString(), excludedV4, IP_V4_PREFIX_LENGTH);

        List<String> excludedV6 = new ArrayList<>();
        for (ConnectionSubnets subnet : RESERVED_SUBNETS) {
            excludedV6.add(subnet.getAsIpV6PrefixAsString());
        }
        addComplement(builder, ALL_SUBNET.getAsIpV6PrefixAsString(), excludedV6, IP_V6_PREFIX_LENGTH);
    }

    private void addComplement(VpnService.Builder builder, String rootPrefix,
            List<String> excludedPrefixes, int maxPrefixLength) {
        IPAddress root = new IPAddressString(rootPrefix).getAddress();
        List<IPAddress> excluded = new ArrayList<>();
        for (String prefix : excludedPrefixes) {
            excluded.add(new IPAddressString(prefix).getAddress());
        }

        List<IPAddress> included = new ArrayList<>();
        IPUtils.exclude(root, excluded, included, maxPrefixLength);
        for (IPAddress subnet : included) {
            String hostIp = subnet.getLower().toAddressString().getHostAddress().toString();
            Integer prefixLength = subnet.getLower().toAddressString().getNetworkPrefixLength();
            builder.addRoute(hostIp, prefixLength != null ? prefixLength : maxPrefixLength);
        }
        XLog.tag(TAG).i("[id=%d] Routes computed [root=%s, excluded=%d, routes=%d]",
                connectionId, rootPrefix, excluded.size(), included.size());
    }

    private void onConnectionOpen() {
        XLog.tag(TAG).i("[id=%d] WebSocket connected [reconnectCount=%d]",
                connectionId, reconnectCount.get());
        var generation = working;
        if (generation == null || !isTunInterfaceValid(generation.descriptor)) {
            XLog.tag(TAG).i("[id=%d] WebSocket opened with unavailable TUN", connectionId);
            webSocketClient.stopWebSocket();
            service.disconnectSilently(connectionId, generation);
            return;
        }
        if (!service.tuns.working(service.tuns.current, generation)) return;
        long opened = SystemClock.elapsedRealtime();
        openedMs.set(opened);
        firstRxPending.set(opened);
        NetDiag.info("ws_open connection=%d node=%d retry=%d sessionMs=%d", connectionId,
                serverEntity.getId(), reconnectCount.get(), opened - createdMs);
        reconnectCount.set(0);
        connectedOnce = true;
        if (!currentThread.isInterrupted()) {
            service.updateConnectionState(ConnectionState.CONNECTED, reconnectCount.get(), connectionId, null, generation);
            cancelReconnectTask();
        }
    }

    private void onMessageReceived(byte[][] packets) {
        int written = 0;
        FileOutputStream stream = outputStream;

        try {
            for (byte[] data : packets) {
                if (data == null) {
                    continue;
                }
                IPPacket packet = new IPPacket(data, data.length);
                if (packet.isOk() && splitter != null) {
                    splitter.handleInbound(packet);
                }
                stream = outputStream;
                if (stream == null) {
                    break;
                }
                stream.write(data);
                written += data.length;
            }
            // Counted once per batch: both are hot on the receive path.
            downloadRate.update(written);
            totalDownloadBytes.addAndGet(written);
            if (written > 0) {
                lastInboundMs = SystemClock.elapsedRealtime();
                long start = firstRxPending.get();
                if (start != 0 && firstRxPending.compareAndSet(start, 0)) {
                    NetDiag.info("first_rx connection=%d node=%d afterMs=%d", connectionId,
                            serverEntity.getId(), Math.max(0, lastInboundMs - start));
                }
            }
        } catch (Exception e) {
            XLog.tag(TAG).w("[id=%d] Failed to write packet batch to TUN after %d bytes: %s",
                    connectionId, written, e.getMessage());
            if (stream != null) detachTun(stream);
        }
    }

    public void onConnectionFailure() {
        var ticket = service.tuns.current;
        if (ticket.owner != connectionId || !service.tuns.live(ticket) || shutdownStarted.get()) return;
        var generation = working;
        boolean tunValid = generation != null && isTunInterfaceValid(generation.descriptor);
        long now = SystemClock.elapsedRealtime();
        long opened = openedMs.getAndSet(0);
        long alive = opened == 0 ? -1 : Math.max(0, now - opened);
        if (alive >= 0) shortSessions = alive <= 30000 ? shortSessions + 1 : 0;
        long last = lastInboundMs;
        firstRxPending.set(0);
        RecoveryWindow recovery = ticket.session.recovery;
        if (recovery.finishIfStable(alive, opened != 0 && last >= opened)) {
            NetDiag.info("recovery action=STABLE connection=%d openMs=%d", connectionId, alive);
        }
        NetDiag.info("ws_failed connection=%d node=%d openMs=%d shortStreak=%d lastRxAgoMs=%d tunValid=%b retry=%d %s",
                connectionId, serverEntity.getId(), alive, shortSessions, last == 0 ? -1 : Math.max(0, now - last),
                tunValid, reconnectCount.get(), NetDiag.network(connectivityManager));
        XLog.tag(TAG).w("[id=%d] Connection failure detected [wsStarted=%b, tunValid=%b, reconnectActive=%b]",
                connectionId,
                webSocketClient.isStarted(),
                tunValid,
                onFailureScheduledTask != null && !onFailureScheduledTask.isCancelled());
        if (!tunValid) {
            XLog.tag(TAG).i("[id=%d] Disconnecting silently [tunValid=%b]", connectionId, tunValid);
            service.disconnectSilently(connectionId, generation);
            return;
        }
        if (!connectedOnce) {
            XLog.tag(TAG).e("[id=%d] Connection never established — giving up", connectionId);
            sendExceptionToService(new PVNClientException(ErrorCode.CONNECT_TO_SERVER_ERROR));
            onFailureInterrupt();
            return;
        }
        cancelReconnectTask();
        webSocketClient.stopWebSocket();
        try {
            onFailureScheduledTask = scheduler.scheduleWithFixedDelay(() -> {
                if (!isCurrentAttempt()) {
                    cancelReconnectTask();
                    return;
                }
                if (webSocketClient.isStarted()) {
                    XLog.tag(TAG).i("[id=%d] WebSocket already reconnected by native layer — cancelling Java retry", connectionId);
                    cancelReconnectTask();
                    return;
                }
                if (!NetworkUtils.readyForRecovery(connectivityManager)) {
                    XLog.tag(TAG).i("[id=%d] No internet — suspending reconnect, entering WAITING_FOR_NETWORK", connectionId);
                    cancelReconnectTask();
                    service.enterWaitingForNetwork(serverEntity.getId(), connectionId);
                    return;
                }
                RecoveryWindow.Action action = recovery.nextSocket(maxReconnectCount, fallbackThreshold);
                int currentCount = recovery.used();
                reconnectCount.set(currentCount);
                NetDiag.info("retry connection=%d node=%d attempt=%d max=%d threshold=%d action=%s",
                        connectionId, serverEntity.getId(), currentCount, maxReconnectCount, fallbackThreshold, action.name());
                XLog.tag(TAG).i("[id=%d] Reconnecting [attempt %d/%d]", connectionId, currentCount, maxReconnectCount);
                if (!currentThread.isInterrupted() && isTunInterfaceValid(workingDescriptor()) && action != RecoveryWindow.Action.EXHAUSTED) {
                    if (action == RecoveryWindow.Action.REBUILD) {
                        service.rebuildCurrentServer(this);
                        return;
                    }
                    if (action == RecoveryWindow.Action.SCAN) {
                        XLog.tag(TAG).i("[id=%d] Fallback triggered [attempt %d/%d] — requesting automatic server selection",
                                connectionId, currentCount, fallbackThreshold);
                        sendExceptionToService(new PVNClientException(ErrorCode.FALLBACK_TO_ALL_SERVERS));
                        onFailureInterrupt();
                        return;
                    }
                    try {
                        sendConnectionStateToService(ConnectionState.RECONNECTING, currentCount);
                        if (action == RecoveryWindow.Action.LOGIN && !prepareRecoveryLogin(true)) return;
                        webSocketClient.startWebSocket(this::isCurrentAttempt);
                        cancelReconnectTask();
                    } catch (PVNClientException e) {
                        if (e.errorCode == ErrorCode.ACCESS_TOKEN_ERROR) {
                            webSocketClient.invalidateAccessToken();
                        }
                        if (e.errorCode == ErrorCode.ACCESS_TOKEN_ERROR || currentCount == maxReconnectCount) {
                            sendExceptionToService(e);
                            onFailureInterrupt();
                        }
                    } catch (WebSocketAlreadyShutdownException e) {
                        XLog.tag(TAG).w("[id=%d] WebSocket already shut down — aborting reconnect", connectionId);
                        onFailureInterrupt();
                    }
                } else {
                    XLog.tag(TAG).e("[id=%d] Reconnect limit reached [%d/%d] — giving up",
                            connectionId, currentCount, maxReconnectCount);
                    sendExceptionToService(new PVNClientException(ErrorCode.RECONNECTING_FAILED));
                    onFailureInterrupt();
                }
            }, (long) delayBetweenAttempts, delayBetweenAttempts, TimeUnit.SECONDS);
        } catch (RejectedExecutionException exception) {
            XLog.tag(TAG).e("[id=%d] Reconnect task rejected by scheduler — connection lost", connectionId);
        }
    }

    private void onFailureInterrupt() {
        if (!currentThread.isInterrupted()) {
            currentThread.interrupt();
        }
        cancelReconnectTask();
    }

    private void cancelReconnectTask() {
        if (onFailureScheduledTask != null && !onFailureScheduledTask.isCancelled()) {
            onFailureScheduledTask.cancel(true);
            onFailureScheduledTask = null;
        }
    }

    private void sendExceptionToService(PVNClientException exception) {
        service.sendExceptionToService(exception, connectionId);
    }

    private void sendSpeedInfoAndDurationToService(String downloadSpeed, String uploadSpeed, long duration, long totalDownload, long totalUpload, long downloadBps, long uploadBps) {
        service.updateSpeedInfo(connectionId, downloadSpeed, uploadSpeed, duration, totalDownload, totalUpload, downloadBps, uploadBps);
    }

    private void sendConnectionStateToService(ConnectionState connectionState) {
        service.updateConnectionState(connectionState, reconnectCount.get(), connectionId, null, null);
    }

    private void sendConnectionStateToService(ConnectionState connectionState, String disconnectReason) {
        service.updateConnectionState(connectionState, reconnectCount.get(), connectionId, disconnectReason, null);
    }

    private void sendConnectionStateToService(ConnectionState connectionState, int count) {
        service.updateConnectionState(connectionState, count, connectionId, null, null);
    }

    private boolean isTunInterfaceValid(ParcelFileDescriptor vpnInterface) {
        try {
            return vpnInterface != null && vpnInterface.getFileDescriptor() != null && vpnInterface.getFileDescriptor().valid();
        } catch (IllegalStateException closed) {
            return false;
        }
    }

    @Override
    public void toTun(byte[] packet) {
        FileOutputStream stream = outputStream;
        if (stream == null) {
            return;
        }
        try {
            stream.write(packet);
        } catch (IOException e) {
            XLog.tag(TAG).w("[id=%d] Failed to write relay packet to TUN: %s", connectionId, e.getMessage());
        }
    }

    @Override
    public boolean protect(java.net.Socket socket) {
        return service.protect(socket);
    }

    @Override
    public boolean protect(java.net.DatagramSocket socket) {
        return service.protect(socket);
    }

    private void protectSocket(int fd) {
        boolean protectedSocket = service.protect(fd);
        NetDiag.info("channel_ready connection=%d node=%d index=%d sessionMs=%d protected=%b",
                connectionId, serverEntity.getId(), readyChannels.incrementAndGet(),
                SystemClock.elapsedRealtime() - createdMs, protectedSocket);
        if (!protectedSocket) {
            XLog.tag(TAG).w("[id=%d] VpnService.protect failed [fd=%d]", connectionId, fd);
        }
    }

    public void onNetworkChanged() {
        XLog.tag(TAG).i("[id=%d] Network changed — forcing clean reconnect [wsStarted=%b]",
                connectionId, webSocketClient.isStarted());
        reconnectCount.set(0);
        onConnectionFailure();
    }
}

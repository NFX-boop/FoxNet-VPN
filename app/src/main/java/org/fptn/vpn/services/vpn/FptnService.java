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

import static com.foxnet.app.Constants.SELECTED_SERVER;
import static com.foxnet.app.Constants.SELECTED_SERVER_ID_AUTO;
import static com.foxnet.app.Constants.START_FROM_TILE_AUTO;
import static com.foxnet.app.enums.ConnectionSubnets.ALL_SUBNET;
import static com.foxnet.app.enums.ConnectionSubnets.IP_V4_PREFIX_LENGTH;
import static com.foxnet.app.enums.ConnectionSubnets.IP_V6_PREFIX_LENGTH;
import static com.foxnet.app.enums.ConnectionSubnets.TUN_ADDRESS;
import static com.foxnet.app.utils.ResourcesUtils.getStringResourceByName;

import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.VpnService;
import android.os.Binder;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.PowerManager;
import android.service.quicksettings.TileService;
import android.text.format.Formatter;

import androidx.annotation.NonNull;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.Observer;

import com.elvishew.xlog.XLog;
import com.foxnet.app.utils.NetDiag;
import com.foxnet.app.utils.PingSession;

import com.foxnet.app.R;
import com.foxnet.app.network.DomainBlocker;
import com.foxnet.app.Constants;
import com.foxnet.app.database.AppDatabase;
import com.foxnet.app.database.entity.ServerEntity;
import com.foxnet.app.enums.BypassCensorshipMethod;
import com.foxnet.app.enums.ConnectionStrategy;
import com.foxnet.app.enums.ConnectionState;
import com.foxnet.app.enums.NetworkType;
import com.foxnet.app.enums.PerAppVpnMode;
import com.foxnet.app.enums.SniSpoofingMode;
import com.foxnet.app.services.snichecker.SniCheckerService;
import com.foxnet.app.services.snichecker.SniCheckerServiceState;
import com.foxnet.app.services.tile.FptnTileService;
import com.foxnet.app.services.websocket.DnsServers;
import com.foxnet.app.utils.NetworkUtils;
import com.foxnet.app.utils.NetworkUtils.AddressSnapshot;
import com.foxnet.app.utils.NotificationUtils;
import com.foxnet.app.utils.RemoteExclusionListSync;
import com.foxnet.app.utils.FavoriteServer;
import com.foxnet.app.utils.SharedPrefUtils;
import com.foxnet.app.ui.perappvpn.AppInfo;
import com.foxnet.app.services.speedtest.SpeedTestResult;
import com.foxnet.app.services.speedtest.SpeedTestUtils;
import com.foxnet.app.ui.MainActivity;
import com.foxnet.app.exception.ErrorCode;
import com.foxnet.app.exception.PVNClientException;

import java.io.Closeable;
import java.io.IOException;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import kotlin.Pair;
import kotlin.Triple;
import lombok.Getter;

@SuppressLint("VpnServicePolicy")
public class FptnService extends VpnService {
    private static final String TAG = FptnService.class.getSimpleName();

    public static final String ACTION_CONNECT = "FptnService:CONNECT";
    public static final String ACTION_DISCONNECT = "FptnService:DISCONNECT";
    public static final String ACTION_BIND = "FptnService:BIND";
    public static final String FPTN_SERVICE_POWER_LOCK = "FptnService::POWER_LOCK";

    public static final String DISCONNECT_REASON_SYSTEM_REVOKED = "reason:system_revoked";
    static final String DISCONNECT_REASON_IO_ERROR = "reason:io_error";
    public static final String DISCONNECT_REASON_CLOSED_UNEXPECTEDLY = "reason:closed_unexpectedly";
    public static final String DISCONNECT_REASON_UNEXPECTED_ERROR = "reason:unexpected_error";

    // The object identity of each successful establish is its generation. Never key by fd.
    static final class Installation<D extends Closeable> {
        final int owner; // 0 = service (blocking), otherwise the unique connection id
        final D descriptor;
        private final AtomicBoolean claimed = new AtomicBoolean();

        Installation(int owner, D descriptor) {
            this.owner = owner;
            this.descriptor = descriptor;
        }

        void release() {
            if (!claimed.compareAndSet(false, true)) return;
            try {
                descriptor.close();
            } catch (IOException | RuntimeException e) {
                XLog.tag(TAG).w("TUN close failed, release unconfirmed");
            }
        }
    }

    static final class Session {
        volatile boolean cancelled;
        volatile boolean denied;
        boolean sessionEstablished;
        volatile boolean retryProtection;
    }

    // One ticket per accepted start, wait, scan, connection or terminal decision.
    static final class Ticket {
        final Session session;
        final int owner;
        final boolean terminal;
        volatile boolean published;
        boolean hold;
        boolean protectionRequired;
        boolean protectionFailed;

        Ticket(Session session, int owner, boolean terminal) {
            this.session = session;
            this.owner = owner;
            this.terminal = terminal;
        }
    }

    static final class TunOwnership<D extends Closeable> {
        private final Predicate<D> valid;
        private final Object commands = new Object();
        volatile Ticket current = new Ticket(new Session(), 0, true);
        volatile Installation<D> selected;
        private boolean ready = true;
        private boolean destroyed;

        TunOwnership(Predicate<D> valid) {
            this.valid = valid;
            current.published = true;
        }

        // This short gate never encloses establish, shutdown or a call to an observer.
        Ticket begin(boolean retry, boolean enabled) {
            synchronized (commands) {
                if (!ready || destroyed) return null;
                Session session = new Session();
                session.retryProtection = retry && enabled && blocked(current, selected);
                ready = false;
                return current = new Ticket(session, 0, false);
            }
        }

        Session cancel(boolean destroy) {
            synchronized (commands) {
                destroyed |= destroy;
                ready = false;
                Session session = current.session;
                session.cancelled = true;
                return session;
            }
        }

        synchronized void deny(int owner) {
            if (owner == current.owner && !current.terminal) current.session.denied = true;
        }

        boolean live(Ticket ticket) {
            return ticket != null && ticket == current && !ticket.terminal
                    && !ticket.session.cancelled && !ticket.session.denied;
        }

        synchronized Ticket transfer(Ticket from, int owner) {
            if (!live(from)) return null;
            return current = new Ticket(from.session, owner, false);
        }

        boolean matches(Installation<D> generation, int owner) {
            return generation != null && generation == selected && generation.owner == owner
                    && !generation.claimed.get() && valid.test(generation.descriptor);
        }

        boolean blocked(Ticket ticket, Installation<D> generation) {
            return ticket == current && ticket.terminal && ticket.hold && !ticket.session.cancelled
                    && !ticket.session.denied && matches(generation, 0);
        }

        boolean working(Ticket ticket, Installation<D> generation) {
            return live(ticket) && ticket.owner != 0 && matches(generation, ticket.owner);
        }

        synchronized boolean opened(Ticket ticket, Installation<D> generation) {
            if (!working(ticket, generation)) return false;
            ticket.session.sessionEstablished = true;
            ticket.session.retryProtection = false;
            return true;
        }

        // Caller serializes the whole exchange including the owner's field swap on this monitor.
        // On null or an exception the predecessor remains owned until controlled cleanup.
        synchronized Installation<D> install(Ticket ticket, int owner, Supplier<D> establish) {
            if (!live(ticket) || (owner != 0 && owner != ticket.owner)) return null;
            try {
                D fd = establish.get();
                if (fd != null) {
                    // Android already switched, even if STOP raced the call or the fd is bad.
                    return selected = new Installation<>(owner, fd);
                }
                ticket.session.denied = true;
            } catch (SecurityException e) {
                ticket.session.denied = true;
                XLog.tag(TAG).e("TUN authorization unavailable");
            } catch (RuntimeException e) {
                XLog.tag(TAG).e("TUN establishment failed [%s]", e.getClass().getSimpleName());
            }
            return null;
        }

        void releaseReplacedBlocker(Installation<D> before) {
            if (before != null && before.owner == 0 && before != selected) before.release();
        }

        synchronized void forget(Installation<D> generation) {
            if (selected == generation) selected = null;
        }

        // Returns true only for a required protection that could not be established.
        synchronized boolean protectionFailed(Ticket ticket, boolean enabled, Supplier<D> establish) {
            Session session = ticket.session;
            if (!enabled) session.retryProtection = false;
            if (!session.sessionEstablished && !session.retryProtection) return false;
            if (live(ticket) && !matches(selected, 0)) install(ticket, 0, establish);
            return !session.cancelled && (!live(ticket) || !matches(selected, 0));
        }

        // Exactly one terminal decision. STOP may also retire an already published hold.
        synchronized Ticket finish(Ticket ticket, Session stop, boolean involuntary,
                                   boolean enabled, Supplier<D> establish) {
            if (stop != null) {
                if (current.session != stop || !stop.cancelled || (current.terminal && !current.published)) return null;
            } else if (ticket == null || ticket != current || ticket.terminal || ticket.session.cancelled) {
                return null;
            }
            Session session = current.session;
            boolean requested = stop == null && involuntary && enabled
                    && (session.sessionEstablished || session.retryProtection);
            boolean failed = requested && protectionFailed(ticket, enabled, establish);
            Ticket decision = new Ticket(session, 0, true);
            decision.protectionRequired = requested;
            decision.hold = requested && !failed && !session.cancelled && !session.denied;
            decision.protectionFailed = failed || (session.denied && stop == null);
            return current = decision;
        }

        boolean publish(Ticket ticket) {
            synchronized (commands) {
                if (ticket != current || !ticket.terminal || destroyed) return false;
                if (!ticket.published) {
                    ticket.published = true;
                    ready = true;
                }
                return true;
            }
        }
    }

    final TunOwnership<ParcelFileDescriptor> tuns = new TunOwnership<>(fd -> {
        try {
            return fd.getFileDescriptor() != null && fd.getFileDescriptor().valid();
        } catch (IllegalStateException closed) {
            return false;
        }
    });
    private final Handler stateHandler = new Handler(Looper.getMainLooper());
    // Separate from the TUN monitor. Serialize cancellation with the final handoff only.
    private final Object publication = new Object();

    // Guarded by publication. Ticket.published precedes notification and LiveData delivery.
    private Ticket deliveredDisconnect;

    private Session cancelSession(boolean destroy, String reason) {
        synchronized (publication) {
            Ticket last = tuns.current;
            if (!destroy) {
                // Keep the first accepted stop. A published hold still needs explicit release.
                if (last.session.cancelled || last == deliveredDisconnect) return null;
                pendingStopReason = reason;
            }
            return tuns.cancel(destroy);
        }
    }

    private void deliver(BooleanSupplier current, Runnable action) {
        synchronized (publication) {
            if (current.getAsBoolean()) action.run();
        }
    }

    private volatile boolean coldConnectAttempt = false;

    private final AtomicReference<FptnConnection> activeConnection = new AtomicReference<>();
    private final AtomicInteger nextConnectionId = new AtomicInteger(1);
    private final AtomicInteger remainingFallbackBudget = new AtomicInteger(0);

    private ConnectivityManager.NetworkCallback networkWaitCallback;
    private volatile int pendingServerId = SELECTED_SERVER_ID_AUTO;

    private volatile DnsServers cachedDnsServers = null;
    private volatile int cachedDnsServersServerId = -1;

    private volatile Set<String> bypassDomains = null;
    private final Map<Integer, Long> bypassAddresses = new ConcurrentHashMap<>();

    private volatile boolean restoringSession = false;
    // Number of reconnect attempts on the current server during a restore episode,
    // before escalating to an all-server scan ("change server on connection loss").
    private final AtomicInteger restoreRetryCount = new AtomicInteger(0);

    // Grace period to wait for a NET_CAPABILITY_VALIDATED network after it appears,
    // before attempting a connection anyway. Kept short so we never rely on Android's
    // validation probe (which is routinely blocked in censored networks) — it is only a hint.
    private static final long VALIDATED_GRACE_PERIOD_MS = 2000L;
    private final Handler restoreHandler = new Handler(Looper.getMainLooper());
    private final AtomicBoolean waitProceeded = new AtomicBoolean(false);
    private Runnable proceedAfterGraceRunnable;

    // Pending Intent for launch MainActivity when notification tapped
    private PendingIntent launchMainActivityPendingIntent;

    // Pending Intent to disconnect from notification
    private PendingIntent disconnectPendingIntent;

    // Pending Intent to reconnect from notification
    private PendingIntent reconnectPendingIntent;

    // Main watcher only. All ownership changes are guarded by the service monitor.
    private MainNetworkCallback networkCallback;
    private boolean networkCallbackRemovalPending;
    private boolean networkCallbackClosed;
    private ConnectivityManager connectivityManager;
    private volatile String pendingStopReason = null;

    @Getter
    private final MutableLiveData<FptnServiceState> serviceStateMutableLiveData = new MutableLiveData<>(FptnServiceState.INITIAL);
    @Getter
    private final MutableLiveData<Triple<String, String, Long>> speedAndDurationMutableLiveData = new MutableLiveData<>();
    @Getter
    private final MutableLiveData<Pair<Long, Long>> trafficBytesLiveData = new MutableLiveData<>(new Pair<>(0L, 0L));
    @Getter
    private final MutableLiveData<long[]> rawSpeedBpsLiveData = new MutableLiveData<>(new long[]{0L, 0L});

    @Getter
    private final ExecutorService executorService = Executors.newSingleThreadExecutor();
    private PowerManager.WakeLock wakeLock;

    private Observer<FptnServiceState> serviceStateObserver;

    private AppDatabase appDatabase;

    /**
     * LocalBinder - just the way to give HomeActivity link on FptnService object
     */
    private final IBinder binder = new LocalBinder();
    private volatile Future<?> submittedConnectionAttempt;

    public static void bindService(Context context, ServiceConnection connection) {
        Intent intent = new Intent(context, FptnService.class);
        intent.setAction(ACTION_BIND);
        context.bindService(intent, connection, BIND_AUTO_CREATE);
    }

    public class LocalBinder extends Binder {
        public FptnService getService() {
            return FptnService.this;
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        if (intent != null && ACTION_BIND.equals(intent.getAction())) {
            return binder;
        }
        return super.onBind(intent);
    }
    /* binder part END */

    public void updateSpeedInfo(int sender, String downloadSpeed, String uploadSpeed, long duration,
                                long totalDownload, long totalUpload, long downloadBps, long uploadBps) {
        Ticket ticket = tuns.current;
        var generation = tuns.selected;
        if (ticket.owner != sender || !tuns.working(ticket, generation)) return;
        postWorking(ticket, generation, () ->
                publishSpeed(() -> tuns.working(ticket, generation), downloadSpeed, uploadSpeed,
                        duration, totalDownload, totalUpload, downloadBps, uploadBps));
    }

    private void publishSpeed(BooleanSupplier current, String downloadSpeed, String uploadSpeed, long duration, long totalDownload, long totalUpload, long downloadBps, long uploadBps) {
        if (serviceStateMutableLiveData.getValue().getConnectionState() == ConnectionState.CONNECTED) {
            boolean showSpeed = SharedPrefUtils.getShowSpeedInNotification(getApplication());
            boolean showTraffic = SharedPrefUtils.getShowTrafficInNotification(getApplication());
            if (showSpeed || showTraffic) {
                StringBuilder message = new StringBuilder();
                if (showSpeed) {
                    message.append(String.format(getString(R.string.download_upload_speed_pattern), downloadSpeed, uploadSpeed));
                }
                if (showTraffic) {
                    if (message.length() > 0) {
                        message.append("\n");
                    }
                    message.append(String.format(getString(R.string.download_upload_traffic_pattern),
                            Formatter.formatFileSize(getApplication(), totalDownload),
                            Formatter.formatFileSize(getApplication(), totalUpload)));
                }
                updateNotificationWithMessage(
                        String.format("%s %s", getString(R.string.connected_to), getActionConnectServerInfo()),
                        message.toString(), current
                );
            }

            deliver(current, () -> speedAndDurationMutableLiveData.setValue(new Triple<>(downloadSpeed, uploadSpeed, duration)));
            deliver(current, () -> trafficBytesLiveData.setValue(new Pair<>(totalDownload, totalUpload)));
            deliver(current, () -> rawSpeedBpsLiveData.setValue(new long[]{downloadBps, uploadBps}));
        }
    }

    void disconnectSilently(int senderConnectionId, Installation<ParcelFileDescriptor> observed) {
        Ticket ticket = tuns.current;
        FptnConnection current = activeConnection.get();
        if (current == null || current.getConnectionId() != senderConnectionId
                || ticket.owner != senderConnectionId || ticket.session.cancelled) {
            return;
        }
        XLog.tag(TAG).w("TUN unavailable [connectionId=%d] — checking ownership", senderConnectionId);
        submitTask(() -> disconnect(ticket, null, getString(R.string.disconnect_reason_vpn_conflict),
                null, () -> tuns.selected == observed));
    }

    public void sendExceptionToService(PVNClientException exception, int senderConnectionId) {
        Ticket ticket = tuns.current;
        FptnConnection current = activeConnection.get();
        if (current == null || current.getConnectionId() != senderConnectionId
                || ticket.owner != senderConnectionId || ticket.session.cancelled) {
            XLog.tag(TAG).d("Ignoring stale exception [from=id%d, active=%s, code=%s]",
                    senderConnectionId,
                    current != null ? String.valueOf(current.getConnectionId()) : "none",
                    exception.errorCode);
            return;
        }
        if (ticket.session.denied) {
            disconnect(ticket, exception);
            return;
        }
        if (Objects.equals(exception.errorCode, ErrorCode.FALLBACK_TO_ALL_SERVERS)) {
            queueFallback(ticket);
            return;
        }
        if (restoringSession && Objects.equals(exception.errorCode, ErrorCode.CONNECT_TO_SERVER_ERROR)) {
            int failedServerId = current.getServerEntity().getId();
            // Network dropped again — stay in the waiting loop rather than giving up.
            if (!NetworkUtils.isOnline(connectivityManager)) {
                XLog.tag(TAG).i("Reconnect couldn't re-establish, offline — waiting for network [server=%d]",
                        failedServerId);
                enterWaitingForNetwork(failedServerId, ticket);
                return;
            }
            // Finite attempts budget spent — the episode is over, report honestly.
            if (remainingFallbackBudget.get() <= 0) {
                XLog.tag(TAG).e("Reconnect: attempts budget exhausted — giving up");
                disconnect(ticket, new PVNClientException(ErrorCode.RECONNECTING_FAILED));
                showReconnectionFailedNotification(ticket);
                return;
            }
            int attempt;
            synchronized (tuns) {
                if (!tuns.live(ticket)) return;
                attempt = restoreRetryCount.incrementAndGet();
            }
            boolean autoFallbackEnabled = SharedPrefUtils.getAutoFallbackEnabled(this)
                    && !current.getServerEntity().IsAuto();
            int maxReconnectCount = SharedPrefUtils.getReconnectAttemptsCount(this);
            int sameServerAttempts = autoFallbackEnabled
                    ? Math.min(SharedPrefUtils.getAutoFallbackThreshold(this), maxReconnectCount)
                    : maxReconnectCount;
            // Give the current server a fair number of retries before switching servers.
            // A single early failure (e.g. the link came up but isn't usable yet) must not
            // escalate straight into an all-server scan and a terminal disconnect.
            if (attempt <= sameServerAttempts) {
                XLog.tag(TAG).i("Reconnect: attempt %d/%d on server %d failed — retrying same server",
                        attempt, sameServerAttempts, failedServerId);
                scheduleRestoreRetry(failedServerId, attempt, ticket);
                return;
            }
            if (autoFallbackEnabled) {
                XLog.tag(TAG).i("Reconnect: server %d exhausted after %d attempts — scanning for a working server",
                        failedServerId, attempt);
                queueFallback(ticket);
                return;
            }
            // Server-change disabled (or Auto server): honour the reconnect-attempts budget and stop.
            XLog.tag(TAG).e("Reconnect: server %d unreachable after %d attempts and fallback disabled — giving up",
                    failedServerId, attempt);
            disconnect(ticket, exception);
            return;
        }
        disconnect(ticket, exception);
        if (Objects.equals(exception.errorCode, ErrorCode.RECONNECTING_FAILED)) {
            showReconnectionFailedNotification(ticket);
        }
    }

    void updateConnectionState(ConnectionState connectionState, int reconnectionCount, int senderConnectionId,
                               String disconnectReason, Installation<ParcelFileDescriptor> generation) {
        Ticket ticket = tuns.current;
        if (ticket.owner != senderConnectionId || senderConnectionId == 0) return;
        if (connectionState == ConnectionState.DISCONNECTED) {
            disconnect(ticket, null, disconnectReason, null);
        } else if (tuns.live(ticket)) {
            switchState(ticket, connectionState, reconnectionCount, generation);
        }
    }

    public void cacheDnsServers(int serverId, DnsServers dnsServers) {
        cachedDnsServers = dnsServers;
        cachedDnsServersServerId = serverId;
    }

    /* Static methods to start/stop service */
    public synchronized static void startToConnect(Context context, ServerEntity serverEntity) {
        if (SniCheckerService.getStaticState() == SniCheckerServiceState.ACTIVE) {
            XLog.tag(TAG).w("Refusing to connect — SNI check is in progress");
            return;
        }
        Intent intent = new Intent(context, FptnService.class);
        intent.setAction(ACTION_CONNECT);
        if (serverEntity != null) {
            intent.putExtra(SELECTED_SERVER, serverEntity.getId());
        }
        context.startService(intent);
    }

    public synchronized static void startToConnect(Context context) {
        if (SniCheckerService.getStaticState() == SniCheckerServiceState.ACTIVE) {
            XLog.tag(TAG).w("Refusing to connect — SNI check is in progress");
            return;
        }
        Intent intent = new Intent(context, FptnService.class);
        intent.setAction(ACTION_CONNECT);
        // Now it method called only from FptnTileService
        intent.putExtra(SELECTED_SERVER, START_FROM_TILE_AUTO);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) { // error occurs only on start from tile
            context.startForegroundService(intent);
        } else {
            context.startService(intent);
        }
    }

    @androidx.annotation.RequiresApi(api = Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    public synchronized static void startToConnectFromTile(android.service.quicksettings.TileService tileService) {
        if (SniCheckerService.getStaticState() == SniCheckerServiceState.ACTIVE) {
            XLog.tag(TAG).w("Refusing to connect — SNI check is in progress");
            return;
        }
        Intent intent = new Intent(tileService, FptnService.class);
        intent.setAction(ACTION_CONNECT);
        intent.putExtra(SELECTED_SERVER, START_FROM_TILE_AUTO);
        tileService.startForegroundService(intent);
    }

    public synchronized static void startToDisconnect(Context context) {
        Intent intent = new Intent(context, FptnService.class);
        intent.setAction(ACTION_DISCONNECT);
        context.startService(intent);
    }

    @Override
    public void onCreate() {
        XLog.tag(TAG).i("Service created [manufacturer=%s, brand=%s, model=%s, sdk=%d]",
                Build.MANUFACTURER, Build.BRAND, Build.MODEL, Build.VERSION.SDK_INT);

        // Configure notification channels
        NotificationUtils.configureNotificationChannels(this);

        // Get database instance (this need context! context may not exist earlier!)
        appDatabase = AppDatabase.getInstance(this);

        // pending intent for open MainActivity on tap
        launchMainActivityPendingIntent = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE);

        // pending intent for disconnect button in connected notification
        disconnectPendingIntent = PendingIntent.getService(this, 0,
                new Intent(this, FptnService.class)
                        .setAction(FptnService.ACTION_DISCONNECT),
                PendingIntent.FLAG_IMMUTABLE);

        // pending intent for reconnect button in error notification
        reconnectPendingIntent = PendingIntent.getService(this, 0,
                new Intent(this, FptnService.class)
                        .setAction(FptnService.ACTION_CONNECT),
                PendingIntent.FLAG_IMMUTABLE);

        connectivityManager = (ConnectivityManager) getApplicationContext().getSystemService(Context.CONNECTIVITY_SERVICE);

        serviceStateObserver = (fptnServiceState) -> {
            // setValue (not postValue) — observer runs on main thread via observeForever,
            // so the static LiveData must be updated synchronously before the requestListeningState
            // IPC fires onStartListening(), otherwise getValue() there reads stale state.
            ConnectionState newState = fptnServiceState.getConnectionState();
            FptnTileService.getServiceStateMutableLiveData().setValue(newState);
            // Only notify the tile for terminal states. Transient states (CONNECTING, RECONNECTING,
            // SEARCH_SNI) are skipped to prevent rapid back-to-back requestListeningState() calls
            // from being rate-limited/deduplicated by the system — which would cause the subsequent
            // DISCONNECTED call to be dropped and the tile to stay lit after a failed connection.
            if (newState == ConnectionState.CONNECTED || newState == ConnectionState.DISCONNECTED
                    || newState == ConnectionState.WAITING_FOR_NETWORK || newState == ConnectionState.BLOCKED) {
                notifyTileListeningState();
            }
        };
        serviceStateMutableLiveData.observeForever(serviceStateObserver);
        //send initial value
        FptnTileService.getServiceStateMutableLiveData().setValue(serviceStateMutableLiveData.getValue().getConnectionState());
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // A system restart says nothing about why the previous process ended.
        if (intent == null) {
            if (tuns.current.session.cancelled) return START_NOT_STICKY;
            Ticket ticket = tuns.begin(false, false);
            if (ticket == null) return START_NOT_STICKY;
            XLog.tag(TAG).w("Received null intent — service restarted by system; reconnecting");
            startForegroundWithNotification(getString(R.string.connecting));
            // Recover a sticky start through the existing restore cycle.
            PingSession.cancelActive();
            restoringSession = true;
            coldConnectAttempt = false;
            // Fresh process: the episode budget field is still 0 — fund the recovery episode,
            // otherwise the first escalation to a scan sees an exhausted budget and dies.
            remainingFallbackBudget.set(SharedPrefUtils.getReconnectAttemptsCount(this));
            startConnectionAttempt(SELECTED_SERVER_ID_AUTO, ticket);
            return START_NOT_STICKY;
        }

        ConnectionState currentState = serviceStateMutableLiveData.getValue().getConnectionState();
        boolean isActiveState = currentState.isActiveState();
        boolean acceptConnect = !isActiveState || currentState == ConnectionState.BLOCKED;
        XLog.tag(TAG).i("Received command [action=%s, state=%s]", intent.getAction(), currentState);

        if (ACTION_CONNECT.equals(intent.getAction()) && acceptConnect) {
            Ticket ticket = tuns.begin(currentState == ConnectionState.BLOCKED,
                    SharedPrefUtils.getKillSwitchEnabled(this));
            if (ticket == null) return tuns.current.session.cancelled ? START_NOT_STICKY : START_STICKY;
            pendingStopReason = null;
            restoringSession = false;
            restoreRetryCount.set(0);
            restoreHandler.removeCallbacksAndMessages(null);
            PingSession.cancelActive();
            coldConnectAttempt = true;
            // Withdraw any previous BLOCKED before the worker can replace that interface.
            serviceStateMutableLiveData.setValue(FptnServiceState.FAKE_CONNECTING);
            startForegroundWithNotification(getString(R.string.connecting));

            if (!NetworkUtils.isOnline(connectivityManager)) {
                XLog.tag(TAG).i("No internet — entering WAITING_FOR_NETWORK state");
                remainingFallbackBudget.set(SharedPrefUtils.getReconnectAttemptsCount(this));
                pendingServerId = intent.getIntExtra(SELECTED_SERVER, SELECTED_SERVER_ID_AUTO);
                updateNotificationWithMessage(getString(R.string.waiting_for_network), "", () -> tuns.live(ticket));
                postState(ticket, FptnServiceState.builder()
                        .connectionState(ConnectionState.WAITING_FOR_NETWORK).build(), null, null);
                registerNetworkWaitCallback(ticket);
                return START_STICKY;
            }

            startConnectionAttempt(intent.getIntExtra(SELECTED_SERVER, SELECTED_SERVER_ID_AUTO), ticket);

        } else if (ACTION_DISCONNECT.equals(intent.getAction()) && (isActiveState || !tuns.current.terminal)) {
            Session stop = cancelSession(false, ACTION_DISCONNECT);
            if (stop == null) return START_NOT_STICKY;
            XLog.tag(TAG).i("DISCONNECT command accepted");

            Future<?> pending = submittedConnectionAttempt;
            if (pending != null && !pending.isDone()) {
                pending.cancel(true);
                submittedConnectionAttempt = null;
                XLog.tag(TAG).i("Canceled connection attempt");
            }

            submitTask(() -> disconnect(null, null, ACTION_DISCONNECT, stop));
        } else if (ACTION_CONNECT.equals(intent.getAction())) {
            XLog.tag(TAG).w("Ignoring CONNECT — already in state [%s]", currentState);
        } else if (ACTION_DISCONNECT.equals(intent.getAction())) {
            XLog.tag(TAG).w("Ignoring DISCONNECT — service not active [%s]", currentState);
        }

        // STOP must not renew a sticky start while asynchronous cleanup is pending.
        return ACTION_DISCONNECT.equals(intent.getAction()) || tuns.current.session.cancelled
                ? START_NOT_STICKY : START_STICKY;
    }

    private Future<?> submitTask(Runnable task) {
        try {
            return executorService.submit(task);
        } catch (RejectedExecutionException closed) {
            if (!executorService.isShutdown()) throw closed;
            return null; // A late producer raced onDestroy.
        }
    }

    private void setSelectedServer(Integer serverId) throws ExecutionException, InterruptedException {
        appDatabase.serverDAO().setSelected(serverId);
    }

    private void resetSelectedServer() throws ExecutionException, InterruptedException {
        appDatabase.serverDAO().resetSelected();
    }

    private ServerEntity getSelectedServer() throws ExecutionException, InterruptedException {
        return appDatabase.serverDAO().getSelected();
    }

    @Override
    public void onRevoke() {
        String revoked = getString(R.string.disconnect_reason_vpn_revoked);
        Session stop = cancelSession(false, revoked);
        if (stop == null) return;
        XLog.tag(TAG).i("VPN permission revoked, disconnecting");
        Future<?> pending = submittedConnectionAttempt;
        if (pending != null) pending.cancel(true);
        submitTask(() -> disconnect(null, null, revoked, stop));
    }

    @Override
    public void onDestroy() {
        Session stop = cancelSession(true, null);
        closeNetworkCallback();
        XLog.tag(TAG).i("Service destroyed [state=%s]", serviceStateMutableLiveData.getValue().getConnectionState());

        // Sync tile synchronously before cleanup — queued state updates cannot reach
        // the observer once it's removed below (both run on main thread).
        FptnTileService.getServiceStateMutableLiveData().setValue(ConnectionState.DISCONNECTED);
        notifyTileListeningState();

        // Preserve a completed disconnect. A queued revoke may still need synchronous delivery.
        Ticket last = tuns.current;
        String revoked = resolveDisconnectReason(pendingStopReason);
        if (revoked != null && last != deliveredDisconnect) {
            serviceStateMutableLiveData.setValue(FptnServiceState.builder()
                    .connectionState(ConnectionState.DISCONNECTED)
                    .disconnectReason(revoked)
                    .build());
        }

        // Only a live attempt needs a terminal decision. Cleanup must not replace its cause.
        disconnect(null, null, pendingStopReason, stop, () -> !tuns.current.terminal);
        closeBlockingTun();

        if (serviceStateObserver != null) {
            serviceStateMutableLiveData.removeObserver(serviceStateObserver);
            serviceStateObserver = null;
        }
        // Drain already accepted work (including the selected-server reset), without joining main.
        executorService.shutdown();
    }


    synchronized void updateNetworkCallback(boolean watchIp, boolean watchNetwork) {
        if (networkCallbackClosed || (!watchIp && !watchNetwork)) {
            unregisterNetworkCallback();
            return;
        }
        if (networkCallbackRemovalPending) {
            // Retry the same instance first. A second failure follows the normal setup error path.
            removeRegisteredCallback();
        }
        // The request is identical for all enabled combinations. Events read both live preferences.
        if (networkCallback != null) {
            return;
        }
        MainNetworkCallback callback = new MainNetworkCallback();
        registerMainCallback(callback);
        networkCallback = callback;
    }

    // Only the default for this UID is observed. It does not identify an existing socket's route.
    // Guarded by the service monitor. K is Network in production, with value equality.
    static final class PhysicalNetwork<K> {
        private K selected;
        private NetworkType type;
        private NetworkType linkType;
        private boolean rejectProperties;
        private AddressSnapshot addresses = AddressSnapshot.UNKNOWN;
        private int session;
        private NetworkType lastType = NetworkType.UNKNOWN;
        private AddressSnapshot lastAddresses = AddressSnapshot.UNKNOWN;

        void available(K network) {
            if (!Objects.equals(selected, network)) {
                selected = network;
                linkType = null;
                rejectProperties = false;
                type = null; // No capabilities yet. Link properties may arrive first.
                addresses = AddressSnapshot.UNKNOWN;
            }
        }

        boolean matches(K network) {
            return selected != null && selected.equals(network);
        }

        void lost(K network) {
            if (matches(network)) available(null);
        }

        void capabilities(K network, NetworkType next) {
            if (!matches(network)) return;
            // A temporary UNKNOWN on the same non-VPN Network need not be followed by link properties.
            rejectProperties = false;
            type = next;
            if (linkType == null && next != NetworkType.UNKNOWN && addresses.isKnown()) linkType = next;
        }

        void untrusted(K network) {
            if (!matches(network)) return;
            rejectProperties = true;
            linkType = null;
            addresses = AddressSnapshot.UNKNOWN;
            type = NetworkType.UNKNOWN;
        }

        void properties(K network, AddressSnapshot next) {
            if (!matches(network) || rejectProperties) return;
            addresses = next;
            linkType = type == NetworkType.UNKNOWN ? null : type;
        }

        private boolean complete() {
            return selected != null && type != null && type != NetworkType.UNKNOWN && addresses.isKnown();
        }

        void begin(int id) {
            session = id;
            lastType = complete() ? type : NetworkType.UNKNOWN;
            lastAddresses = complete() && linkType == type ? addresses : AddressSnapshot.UNKNOWN;
        }

        boolean observe(int id, boolean connected, boolean watchIp, boolean watchType) {
            if (session != id || !complete()) return false;
            // A cached link can confirm a type change but cannot supply the new type's IP.
            AddressSnapshot current = linkType == type ? addresses : AddressSnapshot.UNKNOWN;
            boolean changed = connected && lastType != NetworkType.UNKNOWN
                    && ((watchType && lastType != type) || (watchIp && lastAddresses.changedTo(current)));
            lastType = type;
            // After a signalled handoff, late dual-stack completion belongs to the new path.
            lastAddresses = connected && !changed ? lastAddresses.advance(current) : current;
            return changed;
        }
    }

    private static int physicalTransportCount(NetworkCapabilities caps) {
        if (caps == null || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                || caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
            return 0;
        }
        return (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ? 1 : 0)
                + (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ? 1 : 0)
                + (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ? 1 : 0);
    }

    private final class MainNetworkCallback extends ConnectivityManager.NetworkCallback {
        private final PhysicalNetwork<Network> path = new PhysicalNetwork<>();
        private boolean awaitingConfirmation;

        @Override
        public void onAvailable(@NonNull Network network) {
            boolean previous;
            synchronized (FptnService.this) {
                if (!isCurrentNetworkCallback(this) || path.matches(network)) return;
                previous = path.selected != null;
                path.available(network);
                awaitingConfirmation = true;
            }
            XLog.tag(TAG).d("default selected previous=%s", previous ? "present" : "absent");
        }

        @Override
        public void onLost(@NonNull Network network) {
            synchronized (FptnService.this) {
                if (!isCurrentNetworkCallback(this) || !path.matches(network)) return;
                path.lost(network);
                awaitingConfirmation = false;
            }
            NetDiag.info("default_lost");
        }

        @Override
        public void onCapabilitiesChanged(@NonNull Network network, @NonNull NetworkCapabilities caps) {
            NetDiag.info("capabilities %s", NetDiag.capabilities(caps));
            update(network, () -> {
                int count = physicalTransportCount(caps);
                if (count == 0) {
                    path.untrusted(network);
                    return;
                }
                boolean usable = count == 1 && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
                path.capabilities(network, usable ? NetworkUtils.getNetworkType(caps) : NetworkType.UNKNOWN);
            });
        }

        @Override
        public void onLinkPropertiesChanged(@NonNull Network network, @NonNull LinkProperties properties) {
            update(network, () -> path.properties(network, AddressSnapshot.from(properties)));
        }

        private void update(Network network, Runnable event) {
            FptnConnection current;
            boolean requested = false;
            String confirmation = null;
            synchronized (FptnService.this) {
                if (!isCurrentNetworkCallback(this) || !path.matches(network)) return;
                event.run();
                if (!path.complete()) return;
                current = activeConnection.get();
                boolean hasSession = current != null && path.session == current.getConnectionId();
                boolean watchIp = hasSession && SharedPrefUtils.getReconnectOnChangeIPEnabled(FptnService.this);
                boolean watchType = hasSession && SharedPrefUtils.getReconnectOnChangeNetworkTypeEnabled(FptnService.this);
                boolean isConnected = hasSession && connected();
                NetworkType priorType = path.lastType;
                AddressSnapshot priorAddresses = path.lastAddresses;
                if (hasSession) {
                    requested = path.observe(current.getConnectionId(), isConnected, watchIp, watchType);
                    record(current, watchIp, watchType);
                }
                if (awaitingConfirmation) {
                    awaitingConfirmation = false;
                    boolean comparable = hasSession && priorType != NetworkType.UNKNOWN;
                    boolean ipComparable = comparable && priorAddresses.isKnown() && path.linkType == path.type;
                    confirmation = "default confirmed comparable=" + comparable
                            + " typeChanged=" + (comparable && priorType != path.type)
                            + " ipComparable=" + ipComparable
                            + " ipChanged=" + (ipComparable && priorAddresses.changedTo(path.addresses))
                            + (hasSession ? " connected=" + isConnected + " watchIp=" + watchIp
                                    + " watchType=" + watchType : " reason=no_session")
                            + " requested=" + requested;
                }
            }
            // The observer's decision precedes the final ownership check and transport call.
            if (confirmation != null) NetDiag.info("link %s", confirmation);
            if (!requested) return;
            // Recheck ownership after releasing the monitor. Never run transport code under it.
            synchronized (FptnService.this) {
                if (!isCurrentNetworkCallback(this) || !path.matches(network) || !path.complete()
                        || activeConnection.get() != current || !connected()) return;
            }
            XLog.tag(TAG).i("Confirmed network type or address changed — triggering reconnect");
            current.onNetworkChanged();
        }

        private boolean connected() {
            return Optional.ofNullable(serviceStateMutableLiveData.getValue())
                    .map(FptnServiceState::getConnectionState).orElse(null) == ConnectionState.CONNECTED;
        }

        private void record(FptnConnection connection, boolean watchIp, boolean watchType) {
            connection.setCurrentNetworkType(watchType ? path.lastType : NetworkType.UNKNOWN);
            connection.setCurrentIPAddress(watchIp ? path.lastAddresses.key() : NetworkUtils.UNKNOWN_IP);
        }
    }

    private synchronized boolean isCurrentNetworkCallback(ConnectivityManager.NetworkCallback callback) {
        return networkCallback == callback && !networkCallbackRemovalPending && !networkCallbackClosed;
    }

    synchronized void closeNetworkCallback() {
        networkCallbackClosed = true;
        unregisterNetworkCallback();
    }

    synchronized void unregisterNetworkCallback() {
        if (networkCallback == null) {
            return;
        }
        try {
            removeRegisteredCallback();
        } catch (RuntimeException e) {
            XLog.tag(TAG).w("Main network callback removal unconfirmed: %s", e.getClass().getSimpleName());
        }
    }

    private void removeRegisteredCallback() {
        networkCallbackRemovalPending = true;
        unregisterMainCallback(networkCallback);
        networkCallback = null;
        networkCallbackRemovalPending = false;
    }

    void registerMainCallback(ConnectivityManager.NetworkCallback callback) {
        connectivityManager.registerDefaultNetworkCallback(callback);
    }

    void unregisterMainCallback(ConnectivityManager.NetworkCallback callback) {
        connectivityManager.unregisterNetworkCallback(callback);
    }

    public void enterWaitingForNetwork(int serverId, int sender) {
        Ticket ticket = tuns.current;
        if (ticket.owner == sender && sender != 0) enterWaitingForNetwork(serverId, ticket);
    }

    private void enterWaitingForNetwork(int serverId, Ticket from) {
        String serverInfo = getActionConnectServerInfo();
        Ticket ticket = setActiveConnection(from, null);
        if (!tuns.live(ticket)) return;
        XLog.tag(TAG).i("Network offline — entering WAITING_FOR_NETWORK [pendingServerId=%d]", serverId);
        restoringSession = true;
        // A genuine network-loss episode gives the server a fresh set of retries once it returns.
        restoreRetryCount.set(0);
        // Drop ALL pending restore work: a delayed same-server retry firing while we sit in
        // WAITING_FOR_NETWORK would attempt offline and churn for nothing.
        restoreHandler.removeCallbacksAndMessages(null);

        pendingServerId = serverId;
        postState(ticket, FptnServiceState.builder()
                .connectionState(ConnectionState.WAITING_FOR_NETWORK)
                .serverInfo(serverInfo)
                .build(), getString(R.string.waiting_for_network), serverInfo);
        registerNetworkWaitCallback(ticket);
    }

    private synchronized void registerNetworkWaitCallback(Ticket ticket) {
        if (!tuns.live(ticket)) return;
        unregisterNetworkWaitCallback();
        waitProceeded.set(false);
        if (proceedAfterGraceRunnable != null) restoreHandler.removeCallbacks(proceedAfterGraceRunnable);
        Runnable grace = () -> proceedFromWait(ticket);
        proceedAfterGraceRunnable = grace;
        networkWaitCallback = new ConnectivityManager.NetworkCallback() {
            @Override
            public void onAvailable(@NonNull Network network) {
                NetworkCapabilities caps = connectivityManager.getNetworkCapabilities(network);
                if (caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
                    XLog.tag(TAG).i("Network available and validated — resuming connection");
                    proceedFromWait(ticket);
                } else {
                    // The link is up but Android hasn't validated it yet. Don't block on validation —
                    // it is frequently unreachable under censorship. Wait a short grace period for
                    // validation to arrive (onCapabilitiesChanged), then attempt anyway.
                    XLog.tag(TAG).i("Network available but not yet validated — attempting in up to %dms", VALIDATED_GRACE_PERIOD_MS);
                    restoreHandler.postDelayed(grace, VALIDATED_GRACE_PERIOD_MS);
                }
            }

            @Override
            public void onCapabilitiesChanged(@NonNull Network network, @NonNull NetworkCapabilities caps) {
                if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
                    XLog.tag(TAG).i("Network validated — resuming connection");
                    proceedFromWait(ticket);
                }
            }
        };
        connectivityManager.registerNetworkCallback(NetworkUtils.createNetworkRequest(), networkWaitCallback);
        NetDiag.info("wait_network node=%d %s", pendingServerId, NetDiag.network(connectivityManager));
        XLog.tag(TAG).i("Waiting for network connectivity [pendingServerId=%d]", pendingServerId);
    }

    // Resume a pending connection attempt once — guarded so the validated-now path and the
    // grace-period timeout can't both fire.
    private void proceedFromWait(Ticket ticket) {
        synchronized (this) {
            if (!tuns.live(ticket) || !waitProceeded.compareAndSet(false, true)) return;
            restoreHandler.removeCallbacks(proceedAfterGraceRunnable);
            unregisterNetworkWaitCallback();
        }
        if (!tuns.live(ticket)) return;
        notifyWhileLive(ticket, getString(R.string.connecting), "");
        startConnectionAttempt(pendingServerId, ticket);
    }

    // Sticky retry of the same server during a restore episode: schedule another attempt after
    // the configured delay instead of tearing the session down. Keeps restoringSession true so a
    // subsequent failure re-enters the restore logic (retry again, escalate, or wait for network).
    private void scheduleRestoreRetry(int failedServerId, int attempt, Ticket from) {
        String serverInfo = getActionConnectServerInfo(); // capture before teardown nulls the connection
        Ticket ticket = setActiveConnection(from, null);
        if (!tuns.live(ticket)) return;
        pendingServerId = failedServerId;
        int delaySeconds = Math.max(1, SharedPrefUtils.getDelayBetweenReconnect(this));

        String title = getString(R.string.reconnection_to) + serverInfo;
        String message = getString(R.string.try_number) + attempt;
        postState(ticket, FptnServiceState.builder()
                .connectionState(ConnectionState.RECONNECTING)
                .exception(new PVNClientException(message))
                .serverInfo(serverInfo)
                .build(), title, message);

        XLog.tag(TAG).i("Restore: retrying server %d in %ds [attempt %d]", failedServerId, delaySeconds, attempt);
        restoreHandler.postDelayed(() -> {
            if (restoringSession && tuns.live(ticket)) {
                startConnectionAttempt(failedServerId, ticket);
            }
        }, delaySeconds * 1000L);
    }

    private synchronized void unregisterNetworkWaitCallback() {
        if (networkWaitCallback != null) {
            try {
                connectivityManager.unregisterNetworkCallback(networkWaitCallback);
            } catch (Exception e) {
                XLog.tag(TAG).w("Failed to unregister network-wait callback: %s", e.getMessage());
            }
            networkWaitCallback = null;
        }
    }

    private void startConnectionAttempt(int initialServerId, Ticket ticket) {
        if (!tuns.live(ticket)) return;
        submittedConnectionAttempt = submitTask(() -> {
            try {
                if (!tuns.live(ticket)) return;
                NetDiag.info("connect_start requested=%d restore=%b %s", initialServerId,
                        restoringSession, NetDiag.network(connectivityManager));
                postState(ticket, FptnServiceState.FAKE_CONNECTING, null, null);

                NotificationManager notificationManager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
                notificationManager.cancel(Constants.ERROR_CONNECTED_NOTIFICATION_ID);

                String sniHostname = SharedPrefUtils.getSniHostname(getApplicationContext());
                BypassCensorshipMethod bypassCensorshipMethod = SharedPrefUtils.getBypassCensorshipMethod(this);

                SniSpoofingMode sniSpoofingMode = null;
                if (bypassCensorshipMethod == BypassCensorshipMethod.SNI_REALITY) {
                    sniSpoofingMode = SharedPrefUtils.getSniSpoofingMode(this);
                }

                int serverId = initialServerId;
                if (serverId == START_FROM_TILE_AUTO) {
                    XLog.tag(TAG).i("Connect requested from Quick Settings tile");
                    String key = FavoriteServer.read(this);
                    ServerEntity favorite = key == null ? null :
                            new FavoriteServer(appDatabase.serverDAO().getServerList()).resolve(key);
                    if (!tuns.live(ticket) || Thread.currentThread().isInterrupted()) return;
                    if (favorite != null) {
                        serverId = favorite.getId();
                    } else if (SharedPrefUtils.getResetSelectedServerEnabled(this)) {
                        serverId = SELECTED_SERVER_ID_AUTO;
                    } else {
                        ServerEntity server = getSelectedServer();
                        if (server != null) {
                            XLog.tag(TAG).i("Resuming previously selected server [id=%d, name=%s]", server.getId(), server.getName());
                            serverId = server.getId();
                        } else {
                            XLog.tag(TAG).i("No previously selected server — using auto-select");
                            serverId = SELECTED_SERVER_ID_AUTO;
                        }
                    }
                }

                ServerEntity selectedServer = null;
                if (serverId != SELECTED_SERVER_ID_AUTO) {
                    selectedServer = appDatabase.serverDAO().getById(serverId);
                    if (selectedServer == null) {
                        XLog.tag(TAG).w("Server [id=%d] no longer exists — falling back to auto-select", serverId);
                        serverId = SELECTED_SERVER_ID_AUTO;
                    }
                }

                if (serverId == SELECTED_SERVER_ID_AUTO) {
                    try {
                        XLog.tag(TAG).i("Auto-selecting fastest server via login");
                        notifyWhileLive(ticket, getString(R.string.connecting_auto), "");
                        List<ServerEntity> serverEntities = appDatabase.serverDAO().getServerList(false);
                        SpeedTestResult loginResult = SpeedTestUtils.findServerByLogin(serverEntities, sniHostname,
                                bypassCensorshipMethod, sniSpoofingMode, () -> tuns.live(ticket),
                                () -> coldConnectAttempt && !restoringSession && NetworkUtils.isOnline(connectivityManager));
                        if (!tuns.live(ticket) || Thread.currentThread().isInterrupted()) return;
                        ServerEntity server = loginResult == null ? null : loginResult.getServerEntity();
                        if (server == null) {
                            throw new PVNClientException(ErrorCode.ALL_SERVERS_UNREACHABLE);
                        }
                        XLog.tag(TAG).i("Auto-selected server [id=%d, name=%s]", server.getId(), server.getName());
                        setSelectedServer(server.getId());
                        connect(server, sniHostname, loginResult.getAccessToken(), ticket);
                    } catch (PVNClientException e) {
                        if (!tuns.live(ticket) || Thread.currentThread().isInterrupted()) return;
                        if (e.errorCode == ErrorCode.SERVER_LIST_NULL_OR_EMPTY) {
                            disconnect(ticket, e);
                            return;
                        }
                        // During a reconnect episode a failed scan is not terminal: the network may
                        // have just come back and not be usable yet. Keep recovering — only a cold
                        // user-initiated connect is allowed to fail hard.
                        if (restoringSession) {
                            XLog.tag(TAG).w("Auto-select failed during reconnect: %s — continuing recovery", e.getMessage());
                            if (!NetworkUtils.isOnline(connectivityManager)) {
                                enterWaitingForNetwork(SELECTED_SERVER_ID_AUTO, ticket);
                            } else {
                                queueFallback(ticket);
                            }
                            return;
                        }
                        if (ErrorCode.Companion.isServerUnreachable(e.errorCode)
                                && !NetworkUtils.isOnline(connectivityManager)) {
                            // Match an initially offline start, without entering restore or extending its budget.
                            if (!tuns.live(ticket)) return;
                            pendingServerId = SELECTED_SERVER_ID_AUTO;
                            remainingFallbackBudget.set(SharedPrefUtils.getReconnectAttemptsCount(this));
                            postState(ticket, FptnServiceState.builder()
                                    .connectionState(ConnectionState.WAITING_FOR_NETWORK).build(),
                                    getString(R.string.waiting_for_network), "");
                            registerNetworkWaitCallback(ticket);
                            return;
                        }
                        XLog.tag(TAG).e("Auto-select failed: %s", e.getMessage());
                        disconnect(ticket, e);
                    }
                } else {
                    XLog.tag(TAG).i("Connecting to server [id=%d]", serverId);
                    setSelectedServer(serverId);
                    connect(selectedServer, sniHostname, null, ticket);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (ExecutionException | RuntimeException | UnknownHostException e) {
                if (Thread.currentThread().isInterrupted()) {
                    return;
                }
                XLog.tag(TAG).e("Unexpected error during connect setup: %s", e.getMessage());
                disconnect(ticket, new PVNClientException(e.getMessage()));
            }
        });
    }

    private void switchState(Ticket ticket, ConnectionState connectionState, int reconnectCount,
                             Installation<ParcelFileDescriptor> generation) {
        NetDiag.info("state value=%s attempt=%d connection=%d", connectionState, reconnectCount, ticket.owner);
        XLog.tag(TAG).i("State transition -> %s%s", connectionState,
                reconnectCount > 0 ? " [attempt " + reconnectCount + "]" : "");
        switch (connectionState) {
            case CONNECTING -> postState(ticket, FptnServiceState.FAKE_CONNECTING, null, null);
            case CONNECTED -> {
                int attempts = SharedPrefUtils.getReconnectAttemptsCount(this);
                synchronized (tuns) {
                    if (!tuns.opened(ticket, generation)) return;
                    // Retire the restore episode only for the W observed by this open.
                    restoringSession = false;
                    restoreRetryCount.set(0);
                    remainingFallbackBudget.set(attempts);
                    restoreHandler.removeCallbacksAndMessages(null);
                    coldConnectAttempt = false;
                }
                SharedPrefUtils.saveConnectFailuresInRow(this, 0);
                String serverInfo = getActionConnectServerInfo();
                postConnected(ticket, generation, serverInfo,
                        () -> updateNotificationWithMessage(getString(R.string.connected_to) + serverInfo, "",
                                () -> tuns.working(ticket, generation)));
                RemoteExclusionListSync.syncIfDue(this);
            }
            case RECONNECTING -> {
                String title = getString(R.string.reconnection_to) + getActionConnectServerInfo();
                String errorMessage = getString(R.string.try_number) + reconnectCount;
                postState(ticket, FptnServiceState.builder().connectionState(ConnectionState.RECONNECTING)
                        .exception(new PVNClientException(errorMessage)).build(), title, errorMessage);
            }
        }
    }

    @NonNull
    public String getActionConnectServerInfo() {
        return Optional.ofNullable(activeConnection.get())
                .map(FptnConnection::getServerEntity)
                .map(ServerEntity::getServerInfo)
                .orElse("");
    }

    void postWorking(Ticket ticket, Installation<ParcelFileDescriptor> generation, Runnable publish) {
        stateHandler.post(() -> {
            if (tuns.working(ticket, generation)) publish.run();
        });
    }

    void postConnected(Ticket ticket, Installation<ParcelFileDescriptor> generation,
                       String serverInfo, Runnable notify) {
        postWorking(ticket, generation, () -> {
            notify.run();
            FptnServiceState state = FptnServiceState.builder()
                    .connectionState(ConnectionState.CONNECTED).serverInfo(serverInfo).build();
            deliver(() -> tuns.working(ticket, generation), () -> serviceStateMutableLiveData.setValue(state));
        });
    }

    private void postState(Ticket ticket, FptnServiceState state, String title, String message) {
        stateHandler.post(() -> {
            if (!tuns.live(ticket)) return;
            if (title != null) updateNotificationWithMessage(title, message, () -> tuns.live(ticket));
            deliver(() -> tuns.live(ticket), () -> serviceStateMutableLiveData.setValue(state));
        });
    }

    private void notifyWhileLive(Ticket ticket, String title, String message) {
        stateHandler.post(() -> {
            if (tuns.live(ticket)) updateNotificationWithMessage(title, message, () -> tuns.live(ticket));
        });
    }

    private void connect(ServerEntity serverEntity, String sniHostname, String preFetchedToken, Ticket ticket) throws UnknownHostException {
        if (!tuns.live(ticket)) return;
        // A cold connect opens a new episode with the full configured budget. During a restore
        // episode the remaining budget carries over, so the configured attempts count is honoured
        // across same-server retries, scans and handoffs. <= 0 means uninitialised (fresh process
        // restarted by the OS mid-episode) — start a full episode then.
        if (!restoringSession || remainingFallbackBudget.get() <= 0) {
            remainingFallbackBudget.set(SharedPrefUtils.getReconnectAttemptsCount(this));
        }
        int budget = remainingFallbackBudget.get();
        boolean autoFallbackEnabled = SharedPrefUtils.getAutoFallbackEnabled(this);
        int fallbackThreshold = (autoFallbackEnabled && !serverEntity.IsAuto())
                ? Math.min(SharedPrefUtils.getAutoFallbackThreshold(this), budget) : 0;
        connectInternal(serverEntity, sniHostname, preFetchedToken, budget, fallbackThreshold, ticket);
    }

    private void connectWithRemainingAttempts(ServerEntity serverEntity, String sniHostname, String preFetchedToken, Ticket ticket) throws UnknownHostException {
        if (!tuns.live(ticket)) return;
        // Handoff after a scan: continue the episode on the REMAINING budget. Resetting it here
        // (the old behaviour) made the drop→scan→handoff cycle unbounded for finite attempt
        // counts — the budget refilled to max on every handoff.
        int budget = Math.max(1, remainingFallbackBudget.get());
        boolean autoFallbackEnabled = SharedPrefUtils.getAutoFallbackEnabled(this);
        int fallbackThreshold = (autoFallbackEnabled && !serverEntity.IsAuto())
                ? Math.min(SharedPrefUtils.getAutoFallbackThreshold(this), budget) : 0;
        connectInternal(serverEntity, sniHostname, preFetchedToken, budget, fallbackThreshold, ticket);
    }

    private void connectInternal(ServerEntity serverEntity, String sniHostname, String preFetchedToken, int maxReconnectCount, int fallbackThreshold, Ticket ticket) throws UnknownHostException {
        if (!tuns.live(ticket)) return;
        NetDiag.info("connect_node node=%d country=%s autoLogin=%b %s", serverEntity.getId(),
                NetDiag.country(serverEntity.getCountryCode()), preFetchedToken != null, NetDiag.network(connectivityManager));
        notifyWhileLive(ticket, getString(R.string.connecting_to) + serverEntity.getServerInfo(), "");

        acquirePowerLock();

        boolean reconnectOnChangeIPEnabled = SharedPrefUtils.getReconnectOnChangeIPEnabled(this);
        boolean reconnectOnChangeNetworkTypeEnabled = SharedPrefUtils.getReconnectOnChangeNetworkTypeEnabled(this);
        updateNetworkCallback(reconnectOnChangeIPEnabled, reconnectOnChangeNetworkTypeEnabled);
        if (!reconnectOnChangeIPEnabled && !reconnectOnChangeNetworkTypeEnabled) {
            XLog.tag(TAG).d("Network change reconnect disabled in settings");
        }
        int delayBetweenAttempts = SharedPrefUtils.getDelayBetweenReconnect(this);

        FptnConnection connection;

        BypassCensorshipMethod bypassCensorshipMethod = SharedPrefUtils.getBypassCensorshipMethod(this);

        SniSpoofingMode sniSpoofingMode = null;
        if (bypassCensorshipMethod == BypassCensorshipMethod.SNI_REALITY) {
            sniSpoofingMode = SharedPrefUtils.getSniSpoofingMode(this);
        }

        ConnectionStrategy connectionStrategy = SharedPrefUtils.getConnectionStrategy(this);
        NetDiag.info("policy maxRetries=%d fallbackThreshold=%d retryDelaySec=%d watchIp=%b watchNetwork=%b",
                maxReconnectCount, fallbackThreshold, delayBetweenAttempts,
                reconnectOnChangeIPEnabled, reconnectOnChangeNetworkTypeEnabled);

        PerAppVpnMode perAppVpnMode = SharedPrefUtils.getPerAppVPNMode(this);
        List<AppInfo> appInfos = new ArrayList<>();
        if (perAppVpnMode == PerAppVpnMode.ONLY_ALLOWED || perAppVpnMode == PerAppVpnMode.EXCEPT_DISALLOWED) {
            List<AppInfo> packages = appDatabase.appInfoDAO().getAll().stream()
                    .filter(appInfoEntity -> {
                        if (perAppVpnMode == PerAppVpnMode.ONLY_ALLOWED) {
                            return appInfoEntity.isAllowed();
                        } else {
                            return appInfoEntity.isDisallowed();
                        }
                    }).map(
                            appInfo -> new AppInfo(appInfo.getPackageName())
                    ).collect(Collectors.toList());
            appInfos.addAll(packages);
        }

        boolean useDetectorDomains = !serverEntity.isCensured();
        boolean splitTunnelEnabled = SharedPrefUtils.getSplitTunnelDomainsEnabled(this);
        if (bypassDomains == null && useDetectorDomains && splitTunnelEnabled) {
            Set<String> domains = new HashSet<>();
            for (String domain : SharedPrefUtils.getSplitTunnelDomains(this).split("[\\n,]")) {
                String d = domain.trim().toLowerCase();
                if (d.contains(".")) {
                    domains.add(d);
                }
            }
            bypassDomains = domains;
        }
        Set<String> connectionDomains = (useDetectorDomains && splitTunnelEnabled) ? bypassDomains : null;

        boolean adBlockEnabled = SharedPrefUtils.getAdBlockEnabled(this);
        boolean domainBlacklistEnabled = SharedPrefUtils.getDomainBlacklistEnabled(this);
        String domainBlacklist = domainBlacklistEnabled ? SharedPrefUtils.getDomainBlacklistDomains(this) : null;
        DomainBlocker domainBlocker = new DomainBlocker(this, adBlockEnabled, domainBlacklist,
                useDetectorDomains && connectionDomains == null);

        boolean customDnsEnabled = SharedPrefUtils.getCustomDnsEnabled(this);
        String customDnsIpv4 = customDnsEnabled ? SharedPrefUtils.getCustomDnsIpv4(this) : null;

        DnsServers preFetchedDnsServers = (cachedDnsServers != null && cachedDnsServersServerId == serverEntity.getId())
                ? cachedDnsServers : null;

        connection = new FptnConnection(
                this,
                nextConnectionId.getAndIncrement(),
                serverEntity,
                NetworkUtils.UNKNOWN_IP,
                NetworkType.UNKNOWN,
                maxReconnectCount,
                fallbackThreshold,
                delayBetweenAttempts,
                sniHostname,
                bypassCensorshipMethod,
                sniSpoofingMode,
                connectionStrategy,
                perAppVpnMode,
                appInfos,
                preFetchedToken,
                connectivityManager,
                domainBlocker,
                connectionDomains,
                bypassAddresses,
                customDnsIpv4,
                preFetchedDnsServers
        );
        connection.setConfigureVpnIntent(launchMainActivityPendingIntent);
        Ticket installed = setActiveConnection(ticket, connection);
        if (!tuns.live(installed)) {
            connection.shutdown();
            return;
        }
        // Seed only from the same callback that will observe subsequent changes.
        synchronized (this) {
            if (networkCallback != null && isCurrentNetworkCallback(networkCallback)
                    && activeConnection.get() == connection) {
                networkCallback.path.begin(connection.getConnectionId());
                networkCallback.record(connection, reconnectOnChangeIPEnabled, reconnectOnChangeNetworkTypeEnabled);
            }
        }
        if (tuns.live(installed)) connection.start();
    }

    private void queueFallback(Ticket from) {
        Ticket ticket = setActiveConnection(from, null);
        if (tuns.live(ticket)) {
            submittedConnectionAttempt = submitTask(() -> handleFallbackToAllServers(ticket));
        }
    }

    private void handleFallbackToAllServers(Ticket ticket) {
        if (!tuns.live(ticket)) return;
        XLog.tag(TAG).i("Fallback: starting automatic server selection after repeated failures");
        try {
            String sniHostname = SharedPrefUtils.getSniHostname(getApplicationContext());
            BypassCensorshipMethod bypassCensorshipMethod = SharedPrefUtils.getBypassCensorshipMethod(this);
            SniSpoofingMode sniSpoofingMode = null;
            if (bypassCensorshipMethod == BypassCensorshipMethod.SNI_REALITY) {
                sniSpoofingMode = SharedPrefUtils.getSniSpoofingMode(this);
            }
            int fallbackThreshold = SharedPrefUtils.getAutoFallbackThreshold(this);
            int delayBetweenAttempts = SharedPrefUtils.getDelayBetweenReconnect(this);

            // Deduct the cost of reconnects that triggered this fallback (once)
            int remainingBudget = remainingFallbackBudget.addAndGet(-fallbackThreshold);
            if (remainingBudget <= 0) {
                XLog.tag(TAG).e("Fallback: reconnection budget exhausted");
                disconnect(ticket, new PVNClientException(ErrorCode.ALL_SERVERS_UNREACHABLE));
                return;
            }

            int maxReconnectCount = SharedPrefUtils.getReconnectAttemptsCount(this);
            while (tuns.live(ticket) && !Thread.currentThread().isInterrupted()) {
                // Offline: scanning 52 servers every second is pointless and drains the battery
                // (inviting an OEM process kill). Park in WAITING_FOR_NETWORK and resume via the
                // network callback instead.
                if (!NetworkUtils.isOnline(connectivityManager)) {
                    XLog.tag(TAG).i("Fallback: network offline — suspending scan, waiting for network");
                    enterWaitingForNetwork(SELECTED_SERVER_ID_AUTO, ticket);
                    return;
                }
                int currentAttempt = maxReconnectCount - remainingFallbackBudget.get() + 1;
                String errorMessage = getString(R.string.try_number_fallback) + currentAttempt;
                postState(ticket, FptnServiceState.builder()
                        .connectionState(ConnectionState.RECONNECTING)
                        .exception(new PVNClientException(errorMessage))
                        .serverInfo(getString(R.string.connecting_auto))
                        .build(), getString(R.string.connecting_auto), errorMessage);

                List<ServerEntity> serverEntities = appDatabase.serverDAO().getServerList(false);
                try {
                    SpeedTestResult loginResult = SpeedTestUtils.findServerByLogin(serverEntities, sniHostname,
                            bypassCensorshipMethod, sniSpoofingMode, () -> tuns.live(ticket), () -> false);
                    if (!tuns.live(ticket) || Thread.currentThread().isInterrupted()) return;
                    ServerEntity server = loginResult == null ? null : loginResult.getServerEntity();
                    if (server == null) {
                        throw new PVNClientException(ErrorCode.ALL_SERVERS_UNREACHABLE);
                    }
                    XLog.tag(TAG).i("Fallback: selected [id=%d, name=%s] with %d scan budget remaining",
                            server.getId(), server.getName(), remainingFallbackBudget.get());
                    setSelectedServer(server.getId());
                    // Handoff from scan to a full connection attempt. The login probe passed, but
                    // the full establish (TUN + DNS + WebSocket) can still fail. Keep the session
                    // in restore mode so that failure routes back into retry/fallback instead of a
                    // terminal disconnect — otherwise a single handoff miss kills the service even
                    // with unlimited reconnect attempts configured.
                    restoringSession = true;
                    restoreRetryCount.set(0);
                    connectWithRemainingAttempts(server, sniHostname, loginResult.getAccessToken(), ticket);
                    return;
                } catch (PVNClientException scanException) {
                    if (!tuns.live(ticket) || Thread.currentThread().isInterrupted()) return;
                    if (scanException.errorCode == ErrorCode.SERVER_LIST_NULL_OR_EMPTY) {
                        disconnect(ticket, scanException);
                        return;
                    }
                    int remaining = remainingFallbackBudget.addAndGet(-1);
                    XLog.tag(TAG).e("Fallback: scan failed [%s], remaining budget=%d — retrying after %ds",
                            scanException.getMessage(), remaining, delayBetweenAttempts);
                    if (remaining <= 0) {
                        XLog.tag(TAG).e("Fallback: reconnection budget exhausted");
                        disconnect(ticket, new PVNClientException(ErrorCode.ALL_SERVERS_UNREACHABLE));
                        return;
                    }
                    Thread.sleep((long) delayBetweenAttempts * 1000L);
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | RuntimeException | UnknownHostException e) {
            XLog.tag(TAG).e("Fallback: unexpected error: %s", e.getMessage());
            disconnect(ticket, new PVNClientException(e.getMessage()));
        }
    }

    private synchronized void acquirePowerLock() {
        // release previous power lock
        releasePowerLock();
        // we need this lock so our service gets not affected by Doze Mode
        PowerManager powerManager = (PowerManager) getSystemService(Context.POWER_SERVICE);
        try {
            wakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, FPTN_SERVICE_POWER_LOCK);
            wakeLock.acquire(5000);
        } catch (Exception e) {
            XLog.tag(TAG).e("Can't acquire power lock!", e);
        }
    }

    private synchronized void releasePowerLock() {
        if (wakeLock != null && wakeLock.isHeld()) {
            try {
                wakeLock.release();
            } catch (Exception e) {
                XLog.tag(TAG).e("Can't release power lock!", e);
            }
        }
    }

    private void notifyTileListeningState() {
        TileService.requestListeningState(this, new ComponentName(this, FptnTileService.class));
        // Delayed retry: the system may rate-limit or deduplicate rapid requestListeningState()
        // calls, causing a DISCONNECTED notification to be silently dropped. A second attempt
        // 500 ms later recovers from this without interfering with a new connection — the check
        // guards against calling when the user has already reconnected.
        final Context appCtx = getApplicationContext();
        final ComponentName tileName = new ComponentName(this, FptnTileService.class);
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            if (FptnTileService.getServiceStateMutableLiveData().getValue() == ConnectionState.DISCONNECTED) {
                TileService.requestListeningState(appCtx, tileName);
            }
        }, 500);
    }

    private Ticket setActiveConnection(Ticket from, FptnConnection connection) {
        boolean enabled = SharedPrefUtils.getKillSwitchEnabled(this);
        FptnConnection old;
        Ticket next;
        Installation<ParcelFileDescriptor> previous;
        boolean failed;
        synchronized (tuns) {
            if (!tuns.live(from)) return null;
            previous = tuns.selected;
            old = activeConnection.get();
            // The temporary wait/fallback hold for an established session is independent of KS.
            failed = old != null && tuns.protectionFailed(from, enabled, this::raiseBlockingTun);
            next = tuns.transfer(from, connection == null ? 0 : connection.getConnectionId());
            if (next != null) activeConnection.set(connection);
        }
        tuns.releaseReplacedBlocker(previous);
        if (next == null) {
            if (from.session.denied) disconnect(from, new PVNClientException(ErrorCode.VPN_INTERFACE_ERROR));
            return null;
        }
        if (failed) {
            XLog.tag(TAG).e("Temporary TUN protection unavailable");
            stateHandler.post(() -> {
                if (!tuns.live(next)) return;
                boolean warn = enabled && SharedPrefUtils.getKillSwitchEnabled(this);
                showErrorNotification(getString(warn ? R.string.kill_switch_activation_failed
                        : R.string.vpn_interface_error), () -> tuns.live(next));
            });
        }
        shutdownDetached(old);
        return next;
    }

    private void shutdownDetached(FptnConnection old) {
        if (old == null) return;
        try {
            old.shutdown();
        } catch (RuntimeException e) {
            XLog.tag(TAG).e("Detached connection cleanup incomplete [%s]", e.getClass().getSimpleName());
        }
    }

    private ParcelFileDescriptor raiseBlockingTun() {
        Builder builder = new Builder();
        builder.setConfigureIntent(launchMainActivityPendingIntent);
        builder.addAddress(TUN_ADDRESS.getIpV4Address(), IP_V4_PREFIX_LENGTH);
        builder.addAddress(TUN_ADDRESS.getIpV6Address(), IP_V6_PREFIX_LENGTH);
        builder.addRoute(ALL_SUBNET.getIpV4Address(), ALL_SUBNET.getV4prefix());
        builder.addRoute(ALL_SUBNET.getIpV6Address(), ALL_SUBNET.getV6prefix());
        try {
            builder.addDisallowedApplication(getPackageName());
        } catch (PackageManager.NameNotFoundException e) {
            XLog.tag(TAG).w("Package not found, skipping [pkg=%s]", getPackageName());
        }
        if (!tuns.live(tuns.current)) return null;
        ParcelFileDescriptor result = builder.establish();
        if (result != null) XLog.tag(TAG).i("Blocking TUN established");
        return result;
    }

    private void closeBlockingTun() {
        Installation<ParcelFileDescriptor> before;
        synchronized (tuns) {
            before = tuns.selected;
            if (before == null || before.owner != 0) return;
            tuns.forget(before);
        }
        before.release();
    }

    private void disconnect(Ticket ticket, PVNClientException exception) {
        disconnect(ticket, exception, null, null);
    }

    private String resolveDisconnectReason(String key) {
        if (key == null) return null;
        switch (key) {
            case ACTION_DISCONNECT: return null;
            case DISCONNECT_REASON_IO_ERROR: return getString(R.string.disconnect_reason_io_error);
            case DISCONNECT_REASON_SYSTEM_REVOKED:    return getString(R.string.disconnect_reason_system_revoked);
            case DISCONNECT_REASON_CLOSED_UNEXPECTEDLY: return getString(R.string.disconnect_reason_closed_unexpectedly);
            case DISCONNECT_REASON_UNEXPECTED_ERROR:  return getString(R.string.disconnect_reason_unexpected_error);
            default: return key;
        }
    }

    private void disconnect(Ticket ticket, PVNClientException exception, String disconnectReasonKey, Session stop) {
        disconnect(ticket, exception, disconnectReasonKey, stop, () -> true);
    }

    private void disconnect(Ticket ticket, PVNClientException exception, String disconnectReasonKey,
                            Session stop, BooleanSupplier stillApplies) {
        boolean involuntary = exception != null
                || DISCONNECT_REASON_CLOSED_UNEXPECTEDLY.equals(disconnectReasonKey)
                || DISCONNECT_REASON_UNEXPECTED_ERROR.equals(disconnectReasonKey);
        boolean enabled = SharedPrefUtils.getKillSwitchEnabled(this);
        Ticket decision;
        FptnConnection old;
        Installation<ParcelFileDescriptor> previous;
        Installation<ParcelFileDescriptor> generation;
        synchronized (tuns) {
            if (!stillApplies.getAsBoolean()) return;
            previous = tuns.selected;
            decision = tuns.finish(ticket, stop, involuntary, enabled, this::raiseBlockingTun);
            if (decision == null) return;
            generation = tuns.selected;
            old = activeConnection.getAndSet(null);
        }
        tuns.releaseReplacedBlocker(previous);
        if (decision.protectionFailed) XLog.tag(TAG).e("TUN protection unavailable at disconnect");
        shutdownDetached(old);
        if (!decision.hold) closeBlockingTun();

        // Cancel any pending restore work so a scheduled retry can't resurrect a torn-down session.
        restoringSession = false;
        restoreRetryCount.set(0);
        restoreHandler.removeCallbacksAndMessages(null);
        // Stop an in-flight scan/connect task too — otherwise it can outlive this disconnect
        // and re-establish a session nobody asked for. Self-cancel (when disconnect runs inside
        // that very task) is harmless: nothing below blocks on the interrupt flag.
        Future<?> pendingAttempt = submittedConnectionAttempt;
        if (pendingAttempt != null && !pendingAttempt.isDone()) {
            pendingAttempt.cancel(true);
        }
        NetDiag.info("disconnect reason=%s established=%b blocked=%b", exception != null
                ? exception.errorCode.name() : ACTION_DISCONNECT.equals(disconnectReasonKey) ? "STOP"
                : DISCONNECT_REASON_IO_ERROR.equals(disconnectReasonKey) ? "IO"
                : DISCONNECT_REASON_SYSTEM_REVOKED.equals(disconnectReasonKey) ? "REVOKED"
                : DISCONNECT_REASON_CLOSED_UNEXPECTEDLY.equals(disconnectReasonKey) ? "CLOSED"
                : DISCONNECT_REASON_UNEXPECTED_ERROR.equals(disconnectReasonKey) ? "UNEXPECTED"
                : stop != null ? "DESTROYED" : "OTHER", decision.session.sessionEstablished, decision.hold);
        String disconnectReason = resolveDisconnectReason(disconnectReasonKey);
        if (exception != null) {
            XLog.tag(TAG).w("DISCONNECT REASON: error [code=%s, message=%s]",
                    exception.errorCode, exception.errorMessage);
        } else if (disconnectReason != null) {
            XLog.tag(TAG).w("DISCONNECT REASON: %s", disconnectReason);
        } else if (stop != null && ACTION_DISCONNECT.equals(disconnectReasonKey)) {
            XLog.tag(TAG).w("DISCONNECT REASON: explicit STOP");
        } else {
            XLog.tag(TAG).w("DISCONNECT REASON: %s", stop != null ? "service destroyed" : "unspecified");
        }
        if (exception != null && coldConnectAttempt && !decision.session.sessionEstablished
                && ErrorCode.Companion.isServerUnreachable(exception.errorCode)) {
            coldConnectAttempt = false;
            int failuresInRow = SharedPrefUtils.getConnectFailuresInRow(this) + 1;
            SharedPrefUtils.saveConnectFailuresInRow(this, failuresInRow);
            XLog.tag(TAG).w("Connect from scratch failed [code=%s, failuresInRow=%d]",
                    exception.errorCode, failuresInRow);
        }

        // Release wakelock
        releasePowerLock();

        // unregister network callbacks
        unregisterNetworkWaitCallback();
        unregisterNetworkCallback();

        stateHandler.post(() -> publishTerminal(decision, generation, exception, disconnectReason, false));
        if (SharedPrefUtils.getResetSelectedServerEnabled(this)
                || (SharedPrefUtils.getResetSelectedServerOnExceptionEnabled(this) && exception != null)) {
            submitTask(() -> {
                try {
                    resetSelectedServer();

                    stateHandler.post(() -> publishTerminal(decision, generation, exception, disconnectReason, true));
                } catch (ExecutionException | InterruptedException e) {
                    XLog.tag(TAG).e("Failed to reset selected server: %s", e.getMessage());
                }
            });
        }
    }

    private void publishTerminal(Ticket decision, Installation<ParcelFileDescriptor> generation,
                                 PVNClientException cause, String reason, boolean refresh) {
        if (!tuns.publish(decision)) return;
        boolean enabled = SharedPrefUtils.getKillSwitchEnabled(this);
        boolean hold = enabled && tuns.blocked(decision, generation);
        boolean stopped = decision.session.cancelled;
        boolean failed = !stopped && (decision.protectionFailed || (enabled && decision.hold && !hold));
        boolean warn = failed && enabled && decision.protectionRequired;
        PVNClientException visible = stopped ? null : cause;
        if (failed) {
            // HomeScreen uses the typed code for its VPN setup dialog.
            visible = warn ? new PVNClientException(ErrorCode.VPN_INTERFACE_ERROR,
                    getString(R.string.kill_switch_activation_failed))
                    : new PVNClientException(ErrorCode.VPN_INTERFACE_ERROR);
        }
        String errorText = null;
        if (visible != null) {
            errorText = warn || visible.errorCode == ErrorCode.UNKNOWN_ERROR
                    ? visible.errorMessage : getStringResourceByName(getApplication(), visible.errorCode.getValue());
        }
        BooleanSupplier current = () -> tuns.current == decision && decision.session.cancelled == stopped
                && (!hold || tuns.blocked(decision, generation));
        if (stopped && pendingStopReason != null) reason = resolveDisconnectReason(pendingStopReason);
        if (hold) {
            if (!tuns.blocked(decision, generation)) return;
            if (!refresh) {
                String detail = errorText != null ? errorText : reason;
                updateNotificationWithMessage(getString(R.string.kill_switch_blocked), detail != null ? detail : "", current);
            }
        } else {
            closeBlockingTun();
            stopForeground(STOP_FOREGROUND_REMOVE);
            removeForegroundNotification();
        }
        if (!refresh && errorText != null) showErrorNotification(errorText, current);
        FptnServiceState state = FptnServiceState.builder()
                .connectionState(hold ? ConnectionState.BLOCKED : ConnectionState.DISCONNECTED)
                .exception(visible).disconnectReason(reason).build();
        deliver(current, () -> {
            if (!hold) deliveredDisconnect = decision;
            serviceStateMutableLiveData.setValue(state);
        });
        if (!hold && tuns.current == decision && (!refresh || decision.hold)) stopSelf();
    }

    private void removeForegroundNotification() {
        NotificationManager notificationManager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        notificationManager.cancel(Constants.MAIN_CONNECTED_NOTIFICATION_ID);
    }

    private void startForegroundWithNotification(String title) {
        Notification notification = createNotification(title, "");
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(Constants.MAIN_CONNECTED_NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED);
        } else {
            startForeground(Constants.MAIN_CONNECTED_NOTIFICATION_ID, notification);
        }
    }

    private void updateNotificationWithMessage(String title, String message, BooleanSupplier current) {
        NotificationManager notificationManager = (NotificationManager) getSystemService(
                NOTIFICATION_SERVICE);
        Notification notification = createNotification(title, message);
        deliver(current, () -> notificationManager.notify(Constants.MAIN_CONNECTED_NOTIFICATION_ID, notification));
    }

    private Notification createNotification(String title, String message) {
        // In Api level 24 an above, there is no icon in design!!!
        Notification.Action actionDisconnect = new Notification.Action.Builder(null, getString(R.string.disconnect_action), disconnectPendingIntent)
                .build();
        Notification.Builder builder = new Notification.Builder(this, Constants.MAIN_NOTIFICATION_CHANNEL_ID)
                .setSmallIcon(R.drawable.foxnet_icon_mono)
                .setContentTitle(title)
                .setContentText(message)
                .setStyle(new Notification.BigTextStyle().bigText(message))
                .setVisibility(Notification.VISIBILITY_PUBLIC) // Show this notification in its entirety on all lockscreens and while screen sharing.
                .setOnlyAlertOnce(true) // so when data is updated don't make sound and alert in android 8.0+
                .setAutoCancel(false) // for not remove notification after press it
                .setOngoing(true) // user can't close notification (works only when screen locked)
                .addAction(actionDisconnect)
                .setContentIntent(launchMainActivityPendingIntent);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE); // foreground service notification behavior
        }
        return builder.build();
    }

    private void showReconnectionFailedNotification(Ticket ticket) {
        if (ticket.session != tuns.current.session || ticket.session.cancelled) return;
        Notification notification = new Notification.Builder(this, Constants.MAIN_NOTIFICATION_CHANNEL_ID)
                .setSmallIcon(R.drawable.foxnet_icon_mono)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setContentTitle(getApplication().getString(R.string.reconnecting_failed))
                .setContentIntent(launchMainActivityPendingIntent)
                .setAutoCancel(true) // if you tap on notification - opens activity and notification dismissed
                .build();

        NotificationManager notificationManager = (NotificationManager) getSystemService(
                NOTIFICATION_SERVICE);
        notificationManager.notify(Constants.INFO_NOTIFICATION_NOTIFICATION_ID, notification);
    }

    private void showErrorNotification(String message, BooleanSupplier current) {
        Notification.Action actionDisconnect = new Notification.Action.Builder(null, getString(R.string.reconnect_action), reconnectPendingIntent)
                .build();
        Notification notification = new Notification.Builder(this, Constants.ERROR_NOTIFICATION_CHANNEL_ID)
                .setSmallIcon(R.drawable.foxnet_icon_mono)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setContentTitle(getApplication().getString(R.string.error))
                .setContentText(message)
                .setAutoCancel(true) // if you tap on notification - opens activity and notification dismissed
                .setContentIntent(launchMainActivityPendingIntent)
                .addAction(actionDisconnect)
                .build();

        NotificationManager notificationManager = (NotificationManager) getSystemService(
                NOTIFICATION_SERVICE);
        deliver(current, () -> notificationManager.notify(Constants.ERROR_CONNECTED_NOTIFICATION_ID, notification));
    }
}

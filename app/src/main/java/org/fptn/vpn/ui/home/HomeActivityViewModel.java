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

package com.foxnet.app.ui.home;

import static com.foxnet.app.utils.ResourcesUtils.getStringResourceByName;

import android.app.Application;
import android.content.Context;
import android.net.ConnectivityManager;

import androidx.annotation.NonNull;
import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.Observer;

import com.elvishew.xlog.XLog;

import com.foxnet.app.R;
import com.foxnet.app.database.AppDatabase;
import com.foxnet.app.database.entity.ServerEntity;
import com.foxnet.app.enums.ConnectionState;
import com.foxnet.app.services.vpn.FptnService;
import com.foxnet.app.services.vpn.FptnServiceState;

import com.foxnet.app.utils.NetworkUtils;
import com.foxnet.app.utils.NetDiag;
import com.foxnet.app.utils.PingSession;
import com.foxnet.app.utils.SharedPrefUtils;
import com.foxnet.app.utils.TimeUtils;
import com.foxnet.app.exception.ErrorCode;
import com.foxnet.app.exception.PVNClientException;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import kotlin.Pair;
import kotlin.Triple;

public class HomeActivityViewModel extends AndroidViewModel {
    private static final String TAG = HomeActivityViewModel.class.getSimpleName();

    private final MutableLiveData<FptnServiceState> serviceStateMutableLiveData = new MutableLiveData<>(FptnServiceState.INITIAL);

    /* Only for show on views */
    private final MutableLiveData<String> timerTextLiveData = new MutableLiveData<>(getApplication().getString(R.string.zero_time));
    private final MutableLiveData<String> downloadSpeedAsStringLiveData = new MutableLiveData<>(getApplication().getString(R.string.zero_speed));
    private final MutableLiveData<String> uploadSpeedAsStringLiveData = new MutableLiveData<>(getApplication().getString(R.string.zero_speed));
    private final MutableLiveData<String> errorTextLiveData = new MutableLiveData<>("");
    private final MutableLiveData<String> statusTextLiveData = new MutableLiveData<>(getApplication().getString(R.string.disconnected));
    private final MutableLiveData<List<ServerEntity>> serverDtoListLiveData = new MutableLiveData<>(List.of());
    private final MutableLiveData<String> connectedServerInfoLiveData = new MutableLiveData<>();
    private final MutableLiveData<String> downloadTrafficLiveData = new MutableLiveData<>("0 B");
    private final MutableLiveData<String> uploadTrafficLiveData = new MutableLiveData<>("0 B");
    private final MutableLiveData<long[]> speedSampleLiveData = new MutableLiveData<>();

    // Written out explicitly (instead of relying on Lombok's @Getter) for the LiveData fields
    // the Compose HomeScreen needs: Kotlin's Java-interop stub generation runs before the
    // Lombok annotation processor, so Kotlin call sites can't see Lombok-generated accessors.
    public MutableLiveData<FptnServiceState> getServiceStateMutableLiveData() {
        return serviceStateMutableLiveData;
    }

    public MutableLiveData<String> getTimerTextLiveData() {
        return timerTextLiveData;
    }

    public MutableLiveData<String> getDownloadSpeedAsStringLiveData() {
        return downloadSpeedAsStringLiveData;
    }

    public MutableLiveData<String> getUploadSpeedAsStringLiveData() {
        return uploadSpeedAsStringLiveData;
    }

    public MutableLiveData<String> getStatusTextLiveData() {
        return statusTextLiveData;
    }

    public MutableLiveData<List<ServerEntity>> getServerDtoListLiveData() {
        return serverDtoListLiveData;
    }

    public MutableLiveData<String> getConnectedServerInfoLiveData() {
        return connectedServerInfoLiveData;
    }

    public MutableLiveData<String> getDownloadTrafficLiveData() {
        return downloadTrafficLiveData;
    }

    public MutableLiveData<String> getUploadTrafficLiveData() {
        return uploadTrafficLiveData;
    }

    public MutableLiveData<long[]> getSpeedSampleLiveData() {
        return speedSampleLiveData;
    }

    private final ExecutorService executorService = Executors.newSingleThreadExecutor();
    private final AppDatabase appDatabase = AppDatabase.getInstance(getApplication());

    // observers
    private final Observer<FptnServiceState> serviceStateObserver;

    // Observers registered on the currently bound FptnService's LiveData by subscribeService();
    // kept here so unsubscribe() can remove them instead of leaking a new set on every rebind.
    private FptnService subscribedService;
    private Observer<Triple<String, String, Long>> speedAndDurationObserver;
    private Observer<Pair<Long, Long>> trafficBytesObserver;
    private Observer<long[]> rawSpeedBpsObserver;
    private Observer<FptnServiceState> serviceServiceStateObserver;

    // for pingers
    public static volatile List<ServerEntity> lastPingedServers = null;
    private final ConnectivityManager connectivityManager;
    private final ExecutorService pingExecutorService = Executors.newSingleThreadExecutor();
    private PingSession pingSession;
    public static final int PING_DELAY_MILLIS = 1000;
    public static final int BATCH_SIZE = 4;
    private static final long PING_CYCLE_INTERVAL_MILLIS = 5 * 60 * 1000L;
    private volatile long lastPingCycleTime = 0L;

    public HomeActivityViewModel(@NonNull Application application) {
        super(application);

        connectivityManager = (ConnectivityManager) application.getSystemService(Context.CONNECTIVITY_SERVICE);

        serviceStateObserver = fptnServiceState -> {
            if (fptnServiceState != null) {
                ConnectionState connectionState = fptnServiceState.getConnectionState();
                switch (connectionState) {
                    case DISCONNECTED -> {
                        String reason = fptnServiceState.getDisconnectReason();
                        String label = (reason != null && !reason.isEmpty())
                                ? reason
                                : getApplication().getString(R.string.disconnected);
                        statusTextLiveData.postValue(label);
                        resetErrorMessage();
                        refreshServerListFromDB();
                    }
                    case WAITING_FOR_NETWORK ->
                            statusTextLiveData.postValue(getApplication().getString(R.string.waiting_for_network));
                    case CONNECTING ->
                            statusTextLiveData.postValue(getApplication().getString(R.string.connecting));
                    case CONNECTED ->
                            statusTextLiveData.postValue(getApplication().getString(R.string.connected));
                    case BLOCKED ->
                            statusTextLiveData.postValue(getApplication().getString(R.string.kill_switch_blocked));
                    case RECONNECTING -> {} // text comes from exception below
                }

                PVNClientException exception = fptnServiceState.getException();
                if (exception != null && connectionState != ConnectionState.BLOCKED) {
                    handlePVNClientException(exception);
                }
            }
        };
        serviceStateMutableLiveData.observeForever(serviceStateObserver);
    }

    public synchronized void startCheckingPing() {
        if (pingSession != null && pingSession.live()) return;
        PingSession session = PingSession.begin();
        pingSession = session;
        pingExecutorService.submit(() -> {
            try {
                while (session.live()) {
                    long now = android.os.SystemClock.elapsedRealtime();
                    List<ServerEntity> servers = serverDtoListLiveData.getValue();
                    if (servers == null || servers.isEmpty() ||
                            (lastPingCycleTime != 0 && now - lastPingCycleTime < PING_CYCLE_INTERVAL_MILLIS)) {
                        Thread.sleep(PING_DELAY_MILLIS);
                        continue;
                    }
                    // Give a foreground connect (including a retry) priority over display-only pings.
                    Thread.sleep(800);
                    if (!session.live()) return;
                    if (servers != serverDtoListLiveData.getValue()) continue;
                    List<ServerEntity> targets = new ArrayList<>();
                    for (ServerEntity server : servers) {
                        if (server != ServerEntity.AUTO) targets.add(server);
                    }
                    if (targets.isEmpty() || !NetworkUtils.isOnline(connectivityManager)) {
                        Thread.sleep(PING_DELAY_MILLIS);
                        continue;
                    }
                    NetDiag.info("ping_start nodes=%d %s", targets.size(), NetDiag.network(connectivityManager));
                    ExecutorService workers = Executors.newFixedThreadPool(BATCH_SIZE);
                    try {
                        List<CompletableFuture<Void>> jobs = new ArrayList<>();
                        for (ServerEntity server : targets) {
                            if (!session.live()) break;
                            jobs.add(CompletableFuture.runAsync(() -> ping(server, session), workers));
                        }
                        CompletableFuture.allOf(jobs.toArray(new CompletableFuture[0])).join();
                    } finally {
                        workers.shutdownNow();
                    }
                    if (!session.live()) return;
                    if (servers != serverDtoListLiveData.getValue()) continue;
                    lastPingCycleTime = android.os.SystemClock.elapsedRealtime();
                    lastPingedServers = servers;
                    new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                        if (session.live() && servers == serverDtoListLiveData.getValue()) {
                            serverDtoListLiveData.setValue(servers);
                        }
                    });
                }
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
            } finally {
                session.stop();
            }
        });
    }

    private void ping(ServerEntity server, PingSession session) {
        if (!session.live()) return;
        long started = android.os.SystemClock.elapsedRealtime();
        Socket socket = new Socket();
        if (!session.track(socket)) {
            try { socket.close(); } catch (IOException ignored) { }
            return;
        }
        String outcome = "ok";
        try (Socket tracked = socket) {
            tracked.connect(new InetSocketAddress(server.getHost(), server.getPort()), 5000);
        } catch (IOException | RuntimeException error) {
            outcome = error.getClass().getSimpleName();
        } finally {
            session.forget(socket);
        }
        long ms = android.os.SystemClock.elapsedRealtime() - started;
        boolean active = session.live();
        if (active) server.setPingMs("ok".equals(outcome) ? ms : -1);
        NetDiag.info("ping_result node=%d ms=%d result=%s", server.getId(), ms, active ? outcome : "cancelled");
    }

    public synchronized void stopCheckingPing() {
        if (pingSession != null) pingSession.stop();
        pingSession = null;
    }

    public void refreshServerListFromDB() {
        executorService.submit(() -> {
            List<ServerEntity> serverList = new ArrayList<>();
            serverList.add(ServerEntity.AUTO);
            serverList.addAll(appDatabase.serverDAO().getServerList());

            // copy previous pings
            if (lastPingedServers != null) {
                for (ServerEntity loaded : serverList) {
                    for (ServerEntity pinged : lastPingedServers) {
                        if (loaded.getHost().equals(pinged.getHost()) && loaded.getPort() == pinged.getPort()) {
                            loaded.setPingMs(pinged.getPingMs());
                            break;
                        }
                    }
                }
            }
            serverDtoListLiveData.postValue(serverList);
        });
    }

    public boolean isKillSwitchActivationFailure(PVNClientException exception) {
        return exception != null && exception.errorCode == ErrorCode.VPN_INTERFACE_ERROR
                && getApplication().getString(R.string.kill_switch_activation_failed).equals(exception.errorMessage)
                && SharedPrefUtils.getKillSwitchEnabled(getApplication());
    }

    private void handlePVNClientException(PVNClientException exception) {
        ErrorCode errorCode = exception.errorCode;
        if (isKillSwitchActivationFailure(exception)) {
            statusTextLiveData.postValue(getApplication().getString(R.string.kill_switch_activation_failed));
        } else if (errorCode != ErrorCode.UNKNOWN_ERROR) {
            String msg = getStringResourceByName(getApplication(), errorCode.getValue());
            XLog.tag(TAG).e("VPN error [code=%s]: %s", errorCode, msg);
            statusTextLiveData.postValue(msg);
        } else {
            statusTextLiveData.postValue(exception.errorMessage);
        }
    }

    public void resetErrorMessage() {
        errorTextLiveData.postValue("");
    }

    @Override
    protected void onCleared() {
        super.onCleared();

        serviceStateMutableLiveData.removeObserver(serviceStateObserver);
        unsubscribe();
        executorService.shutdown();
        stopCheckingPing();
        pingExecutorService.shutdownNow();
    }

    public void subscribeService(FptnService service) {
        // Guard against leaking a duplicate set of observers if a new service connection comes
        // in (e.g. rebind) before the previous one was unsubscribed.
        unsubscribe();
        subscribedService = service;

        speedAndDurationObserver = speedAndDuration -> {
            if (speedAndDuration != null) {
                downloadSpeedAsStringLiveData.postValue(speedAndDuration.getFirst());
                uploadSpeedAsStringLiveData.postValue(speedAndDuration.getSecond());
                timerTextLiveData.postValue(TimeUtils.getTime(speedAndDuration.getThird()));
            }
        };
        service.getSpeedAndDurationMutableLiveData().observeForever(speedAndDurationObserver);

        trafficBytesObserver = traffic -> {
            if (traffic != null) {
                downloadTrafficLiveData.postValue(formatBytes(traffic.getFirst()));
                uploadTrafficLiveData.postValue(formatBytes(traffic.getSecond()));
            }
        };
        service.getTrafficBytesLiveData().observeForever(trafficBytesObserver);

        rawSpeedBpsObserver = bps -> {
            if (bps != null) {
                speedSampleLiveData.postValue(bps);
            }
        };
        service.getRawSpeedBpsLiveData().observeForever(rawSpeedBpsObserver);

        serviceServiceStateObserver = serverState -> {
            // A rebind after stopSelf can deliver a new service's empty initial value.
            // Keep the received warning until a real state (including STOP/revoke) replaces it.
            if (serverState == FptnServiceState.INITIAL) {
                FptnServiceState previous = serviceStateMutableLiveData.getValue();
                if (previous != null && isKillSwitchActivationFailure(previous.getException())) return;
            }
            serviceStateMutableLiveData.postValue(serverState);

            Optional.ofNullable(serverState).map(FptnServiceState::getConnectionState)
                    .filter(ConnectionState::isActiveState)
                    .ifPresent(state -> {
                        String info = serverState.getServerInfo() != null
                                ? serverState.getServerInfo()
                                : service.getActionConnectServerInfo();
                        connectedServerInfoLiveData.postValue(info);
                    });
        };
        service.getServiceStateMutableLiveData().observeForever(serviceServiceStateObserver);
    }

    public void unsubscribe() {
        if (subscribedService == null) {
            return;
        }
        subscribedService.getSpeedAndDurationMutableLiveData().removeObserver(speedAndDurationObserver);
        subscribedService.getTrafficBytesLiveData().removeObserver(trafficBytesObserver);
        subscribedService.getRawSpeedBpsLiveData().removeObserver(rawSpeedBpsObserver);
        subscribedService.getServiceStateMutableLiveData().removeObserver(serviceServiceStateObserver);
        subscribedService = null;
    }

    private static String formatBytes(long bytes) {
        if (bytes >= 1_000_000_000L) {
            return String.format("%.2f GB", bytes / 1_000_000_000.0);
        } else if (bytes >= 1_000_000L) {
            return String.format("%.2f MB", bytes / 1_000_000.0);
        } else if (bytes >= 1_000L) {
            return String.format("%.2f KB", bytes / 1_000.0);
        } else {
            return bytes + " B";
        }
    }
}

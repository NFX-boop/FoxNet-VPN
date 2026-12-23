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

package com.foxnet.app.services.websocket;

import com.elvishew.xlog.XLog;
import com.foxnet.app.utils.NetDiag;
import android.os.SystemClock;
import com.google.gson.Gson;

import com.foxnet.app.database.entity.ServerEntity;
import com.foxnet.app.enums.BypassCensorshipMethod;
import com.foxnet.app.enums.ConnectionStrategy;
import com.foxnet.app.enums.SniSpoofingMode;
import com.foxnet.app.services.websocket.callback.OnFailureCallback;
import com.foxnet.app.services.websocket.callback.OnMessageReceivedCallback;
import com.foxnet.app.services.websocket.callback.OnOpenCallback;
import com.foxnet.app.services.websocket.callback.OnSocketOpenedCallback;
import com.foxnet.app.exception.ErrorCode;
import com.foxnet.app.exception.PVNClientException;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.function.BooleanSupplier;

import lombok.Getter;

public class WebSocketClientWrapper {
    private static final String DNS_URL = "/api/v1/dns";
    private static final String LOGIN_URL = "/api/v1/login";
    private static final int MAX_API_ATTEMPTS = 5;

    private final ServerEntity serverEntity;

    private final String tunAddressIPv4;
    private final String tunAddressIPv6;

    private final OnOpenCallback onOpenCallback;
    private final OnMessageReceivedCallback onMessageReceivedCallback;
    private final OnFailureCallback onFailureCallback;
    private final OnSocketOpenedCallback onSocketOpenedCallback;
    private final NativeHttpsClientImpl nativeHttpsClient;
    private final String sniHostName;
    private final BypassCensorshipMethod censorshipStrategy;
    private final SniSpoofingMode sniSpoofingMode;
    private final ConnectionStrategy connectionStrategy;

    private NativeWebSocketClientImpl nativeWebSocketClient;
    private volatile OnFailureCallback currentFailure;
    private String cachedAccessToken = null;
    private DnsServers cachedDnsServers = null;

    @Getter
    private volatile boolean shutdown = false;

    public WebSocketClientWrapper(ServerEntity serverEntity,
                                  String tunAddressIPv4,
                                  String tunAddressIPv6,
                                  OnOpenCallback onOpenCallback,
                                  OnMessageReceivedCallback onMessageReceivedCallback,
                                  OnFailureCallback onFailureCallback,
                                  OnSocketOpenedCallback onSocketOpenedCallback,
                                  String sniHostName,
                                  BypassCensorshipMethod censorshipStrategy,
                                  SniSpoofingMode sniSpoofingMode,
                                  ConnectionStrategy connectionStrategy,
                                  String preFetchedToken,
                                  DnsServers preFetchedDnsServers) {
        this.serverEntity = serverEntity;
        this.tunAddressIPv4 = tunAddressIPv4;
        this.tunAddressIPv6 = tunAddressIPv6;
        this.onOpenCallback = onOpenCallback;
        this.onMessageReceivedCallback = onMessageReceivedCallback;
        this.onFailureCallback = onFailureCallback;
        this.onSocketOpenedCallback = onSocketOpenedCallback;

        // this is SNI spoofing
        this.sniHostName = sniHostName;
        this.censorshipStrategy = censorshipStrategy;
        this.sniSpoofingMode = sniSpoofingMode;
        this.connectionStrategy = connectionStrategy;

        this.cachedAccessToken = preFetchedToken;
        this.cachedDnsServers = preFetchedDnsServers;

        this.nativeHttpsClient = new NativeHttpsClientImpl(
                serverEntity.getHost(),
                serverEntity.getPort(),
                serverEntity.getMd5ServerFingerprint(),
                sniHostName,
                censorshipStrategy,
                sniSpoofingMode
        );
    }

    public boolean isStarted() {
        return nativeWebSocketClient != null && nativeWebSocketClient.isStarted();
    }

    public String getIPv4Address() {
        return this.nativeWebSocketClient.getIPv4Address();
    }

    public String getIPv6Address() {
        return this.nativeWebSocketClient.getIPv6Address();
    }

    public void startWebSocket(BooleanSupplier current) throws PVNClientException, WebSocketAlreadyShutdownException {
        startWebSocket(current, false);
    }

    public void startWebSocket(BooleanSupplier current, boolean refresh)
            throws PVNClientException, WebSocketAlreadyShutdownException {
        // Do not hold the shutdown monitor for an extra HTTPS request during recovery.
        if (isShutdown() || !current.getAsBoolean()) throw new WebSocketAlreadyShutdownException();
        String fresh = refresh ? getAccessToken(1) : null;
        openSocket(current, fresh);
    }

    private synchronized void openSocket(BooleanSupplier current, String fresh) throws PVNClientException, WebSocketAlreadyShutdownException {
        if (isShutdown() || !current.getAsBoolean()) {
            throw new WebSocketAlreadyShutdownException();
        }
        stopWebSocket();

        if (fresh != null) {
            cachedAccessToken = fresh;
        } else if (cachedAccessToken == null) {
            cachedAccessToken = getAccessToken(MAX_API_ATTEMPTS);
        } else {
            NetDiag.info("api_cached stage=login node=%d", serverEntity.getId());
            XLog.tag(getTag()).d("Re-using cached access token (skipping login)");
        }

        // A successful login may return after cancellation while shutdown waits for this monitor.
        if (!current.getAsBoolean()) throw new WebSocketAlreadyShutdownException();

        // The native adapter queues failures. Bind each delivery to this socket, even on a retry
        // that keeps the same service ticket. Never invoke the callback under a new lock.
        currentFailure = new OnFailureCallback() {
            @Override
            public void onFailure() {
                if (currentFailure == this && current.getAsBoolean()) onFailureCallback.onFailure();
            }
        };
        OnFailureCallback owner = currentFailure;
        nativeWebSocketClient = new NativeWebSocketClientImpl(
                serverEntity.getHost(),
                serverEntity.getPort(),
                tunAddressIPv4,
                tunAddressIPv6,
                cachedAccessToken,
                serverEntity.getMd5ServerFingerprint(),
                () -> {
                    if (currentFailure == owner && current.getAsBoolean()) onOpenCallback.onOpen();
                },
                packets -> {
                    if (currentFailure == owner) onMessageReceivedCallback.onMessageReceived(packets);
                },
                owner,
                onSocketOpenedCallback,
                sniHostName,
                censorshipStrategy,
                sniSpoofingMode,
                connectionStrategy
        );

        XLog.tag(getTag()).d("WebSocket start dispatched [thread=" + Thread.currentThread().getId() + "]");
        nativeWebSocketClient.start();
    }

    public synchronized void stopWebSocket() {
        currentFailure = null;
        XLog.tag(getTag()).d("stopWebSocket called [thread=" + Thread.currentThread().getId() + "]");
        if (nativeWebSocketClient != null) {
            if (nativeWebSocketClient.isStarted()) {
                XLog.tag(getTag()).i("Stopping active WebSocket [thread=" + Thread.currentThread().getId() + "]");
                nativeWebSocketClient.stop();
            }
            XLog.tag(getTag()).i("Releasing WebSocket resources [thread=" + Thread.currentThread().getId() + "]");
            nativeWebSocketClient.release();
            nativeWebSocketClient = null;
        }
    }

    public void send(byte[] bytes, long length) {
        if (nativeWebSocketClient != null
                && nativeWebSocketClient.isStarted()
                && length > 0) {
            nativeWebSocketClient.send(bytes, length);
        }
        // silently drop otherwise (reconnecting/not ready) — no exception, no log spam
    }

    public synchronized void shutdown() {
        stopWebSocket();
        shutdown = true;
    }

    public void invalidateAccessToken() {
        cachedAccessToken = null;
    }

    private String getAccessToken(int attempts) throws PVNClientException {
        LoginRequest loginRequest = new LoginRequest(
                serverEntity.getUsername(),
                serverEntity.getPassword()
        );
        String requestBody = new Gson().toJson(loginRequest);

        for (int attempt = 1; attempt <= attempts; attempt++) {
            if (isShutdown() || Thread.currentThread().isInterrupted()) {
                throw new PVNClientException(ErrorCode.CONNECT_TO_SERVER_ERROR);
            }
            long startedMs = SystemClock.elapsedRealtime();
            NativeResponse response = nativeHttpsClient.Post(LOGIN_URL, requestBody, 6);
            NetDiag.info("api stage=login node=%d attempt=%d code=%d ms=%d", serverEntity.getId(),
                    attempt, response == null ? -1 : response.code, SystemClock.elapsedRealtime() - startedMs);
            if (response != null) {
                if (response.code == 200) {
                    try {
                        JSONObject jsonResponse = new JSONObject(response.body);
                        String accessToken = jsonResponse.getString("access_token");
                        XLog.tag(getTag()).i("Access token acquired successfully [attempt=%d]", attempt);
                        return accessToken;
                    } catch (JSONException e) {
                        NetDiag.info("api_invalid stage=login node=%d", serverEntity.getId());
                    }
                } else if (response.code == 401) {
                    XLog.tag(getTag()).e("Authentication rejected by server [code=401]");
                    throw new PVNClientException(ErrorCode.ACCESS_TOKEN_ERROR);
                }
            }
            XLog.tag(getTag()).w("Access token request failed [attempt=%d/%d]", attempt, attempts);
            if (attempt < attempts) {
                try {
                    Thread.sleep(300);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new PVNClientException(ErrorCode.CONNECT_TO_SERVER_ERROR);
                }
            }
        }
        throw new PVNClientException(ErrorCode.CONNECT_TO_SERVER_ERROR);
    }

    public DnsServers getDnsServers() throws PVNClientException {
        if (cachedDnsServers != null) {
            NetDiag.info("api_cached stage=dns node=%d", serverEntity.getId());
            XLog.tag(getTag()).d("Re-using cached DNS servers (skipping /api/v1/dns request)");
            return cachedDnsServers;
        }
        for (int attempt = 1; attempt <= MAX_API_ATTEMPTS; attempt++) {
            if (isShutdown() || Thread.currentThread().isInterrupted()) {
                throw new PVNClientException(ErrorCode.CONNECT_TO_SERVER_ERROR);
            }
            long startedMs = SystemClock.elapsedRealtime();
            NativeResponse response = nativeHttpsClient.Get(DNS_URL, 6);
            NetDiag.info("api stage=dns node=%d attempt=%d code=%d ms=%d", serverEntity.getId(),
                    attempt, response == null ? -1 : response.code, SystemClock.elapsedRealtime() - startedMs);
            if (response != null && response.code == 200) {
                DnsServers dnsServers = new Gson().fromJson(response.body, DnsServers.class);
                XLog.tag(getTag()).i("DNS settings received");
                cachedDnsServers = dnsServers;
                return dnsServers;
            }
            XLog.tag(getTag()).w("DNS server request failed [attempt=%d/%d]", attempt, MAX_API_ATTEMPTS);
            if (attempt < MAX_API_ATTEMPTS) {
                try {
                    Thread.sleep(300);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new PVNClientException(ErrorCode.CONNECT_TO_SERVER_ERROR);
                }
            }
        }
        throw new PVNClientException(ErrorCode.CONNECT_TO_SERVER_ERROR);
    }


    private String getTag() {
        return this.getClass().getCanonicalName();
    }


}

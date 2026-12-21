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

package com.foxnet.app.services.speedtest;

import com.elvishew.xlog.XLog;

import com.foxnet.app.database.entity.ServerEntity;
import com.foxnet.app.enums.BypassCensorshipMethod;
import com.foxnet.app.enums.SniSpoofingMode;
import com.foxnet.app.utils.NetDiag;
import com.foxnet.app.exception.ErrorCode;
import com.foxnet.app.exception.PVNClientException;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;

public class SpeedTestUtils {
    private static final String TAG = SpeedTestUtils.class.getName();
    private static final long SEARCH_BEST_SERVER_MAX_TIMEOUT = 30L;
    private static final String PREMIUM_KEYWORD = "premium";

    public static ServerEntity findFastestServer(List<ServerEntity> serverEntityList, String sniHostName, BypassCensorshipMethod censorshipStrategy, SniSpoofingMode sniSpoofingMode) throws PVNClientException {
        XLog.tag(TAG).i("Speed test started [candidates=%d]", serverEntityList != null ? serverEntityList.size() : 0);

        if (serverEntityList != null && !serverEntityList.isEmpty()) {
            List<ServerEntity> selectedServers = selectServersForTesting(serverEntityList);
            XLog.tag(TAG).d("Testing %d/%d servers", selectedServers.size(), serverEntityList.size());

            ExecutorService executor = Executors.newFixedThreadPool(selectedServers.size());
            List<NativeSpeedTestTask> nativeSpeedTestTaskList = selectedServers.stream()
                    .map(fptnServerDto -> new NativeSpeedTestTask(fptnServerDto, sniHostName, censorshipStrategy, sniSpoofingMode))
                    .collect(Collectors.toList());
            try {
                NativeSpeedTestResult bestResult = executor.invokeAny(nativeSpeedTestTaskList, SEARCH_BEST_SERVER_MAX_TIMEOUT, TimeUnit.SECONDS);
                XLog.tag(TAG).i("Fastest server found [server=%s, latency=%dms]", bestResult.getServerEntity().getServerInfo(), bestResult.getDurationsMillis());
                XLog.tag(TAG).d("Speed test completed");
                return bestResult.getServerEntity();
            } catch (InterruptedException e) {
                // EXTERNAL STOP: The thread was interrupted from the outside
                XLog.tag(TAG).w("Speed test was externally cancelled");
                Thread.currentThread().interrupt(); // Restore interrupted status
            } catch (TimeoutException e) {
                // TIMEOUT: The timer expired before any server responded
                XLog.tag(TAG).e("Speed test timed out after %d seconds", SEARCH_BEST_SERVER_MAX_TIMEOUT);
                throw new PVNClientException(ErrorCode.FIND_FASTEST_SERVER_TIMEOUT);
            } catch (ExecutionException e) {
                // FAILURE: Tasks failed or crashed
                XLog.tag(TAG).e("Speed test execution failed: %s", e.getMessage());
                throw new PVNClientException(ErrorCode.ALL_SERVERS_UNREACHABLE);
            } finally {
                executor.shutdownNow();
            }
        } /* else {
            // Must never happen
            // throw new PVNClientException(ErrorCode.SERVER_LIST_NULL_OR_EMPTY);
        } */
        return null;
    }

    // A native call can outlive Future.cancel. Bound parallel logins across repeated user taps too.
    private static final ExecutorService LOGIN_POOL = Executors.newFixedThreadPool(LoginRace.WORKERS);
    private static final AtomicLong SCANS = new AtomicLong();

    public static SpeedTestResult findServerByLogin(List<ServerEntity> candidates, String sni,
            BypassCensorshipMethod method, SniSpoofingMode mode,
            BooleanSupplier live, BooleanSupplier retryAllowed) throws PVNClientException {
        if (candidates == null || candidates.isEmpty()) {
            throw new PVNClientException(ErrorCode.SERVER_LIST_NULL_OR_EMPTY);
        }
        List<ServerEntity> nodes = selectServersForTesting(candidates);
        long scan = SCANS.incrementAndGet();
        long started = System.nanoTime();
        NetDiag.info("auto_start scan=%d eligible=%d selected=%d workers=%d", scan,
                candidates.size(), nodes.size(), Math.min(nodes.size(), LoginRace.WORKERS));
        for (ServerEntity node : nodes) {
            NetDiag.info("candidate scan=%d node=%d country=%s", scan, node.getId(), NetDiag.country(node.getCountryCode()));
        }
        LoginRace.Events events = new LoginRace.Events() {
            @Override public void probe(int index, int round, int code, long ms, boolean cancelled) {
                NetDiag.info("auto_result scan=%d round=%d node=%d code=%d ms=%d cancelled=%b",
                        scan, round, nodes.get(index).getId(), code, ms, cancelled);
            }
            @Override public void summary(int round, int total, int auth, int port, boolean retry) {
                NetDiag.info("auto_failed scan=%d round=%d total=%d auth401=%d port609=%d other=%d retry=%b",
                        scan, round, total, auth, port, total - auth - port, retry);
            }
        };
        try {
            SpeedTestResult result = LoginRace.run(nodes.size(), LOGIN_POOL,
                    (index, round) -> {
                        ServerEntity server = nodes.get(index);
                        NetDiag.info("auto_probe scan=%d round=%d node=%d", scan, round, server.getId());
                        return NativeLoginTask.run(server, sni, method, mode);
                    }, events, live, retryAllowed, TimeUnit.SECONDS.toMillis(SEARCH_BEST_SERVER_MAX_TIMEOUT), 1000);
            NetDiag.info("auto_selected scan=%d node=%d ms=%d", scan, result.getServerEntity().getId(),
                    TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
            return result;
        } catch (InterruptedException stopped) {
            NetDiag.info("auto_cancelled scan=%d", scan);
            Thread.currentThread().interrupt();
            return null;
        } catch (TimeoutException expired) {
            NetDiag.info("auto_timeout scan=%d", scan);
            throw new PVNClientException(ErrorCode.FIND_FASTEST_SERVER_TIMEOUT);
        } catch (LoginRace.Failure failed) {
            throw new PVNClientException(failed.code == 401
                    ? ErrorCode.ACCESS_TOKEN_ERROR : ErrorCode.ALL_SERVERS_UNREACHABLE);
        }
    }

    static List<ServerEntity> selectServersForTesting(List<ServerEntity> servers) {
        if (servers.size() <= LoginRace.FULL_POOL) {
            return new ArrayList<>(servers);
        }

        // Select premium servers
        List<ServerEntity> premiumServers = new ArrayList<>();
        List<ServerEntity> regularServers = new ArrayList<>();
        for (ServerEntity server : servers) {
            if (server.getName() != null &&
                    server.getName().toLowerCase().contains(PREMIUM_KEYWORD.toLowerCase())) {
                premiumServers.add(server);
            } else {
                regularServers.add(server);
            }
        }

        XLog.tag(TAG).d("Server classification [premium=%d, regular=%d]", premiumServers.size(), regularServers.size());

        List<ServerEntity> selectedServers = new ArrayList<>(premiumServers);
        if (!regularServers.isEmpty()) {
            Collections.shuffle(regularServers);
            int regularCountToAdd = (int) Math.ceil(regularServers.size() * 0.5);
            selectedServers.addAll(regularServers.subList(0, regularCountToAdd));
        }
        XLog.tag(TAG).d("Selected %d servers for testing [premium=%d, regular=%d]", selectedServers.size(), premiumServers.size(), selectedServers.size() - premiumServers.size());
        return selectedServers;
    }
}

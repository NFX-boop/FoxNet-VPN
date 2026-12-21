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

import com.google.gson.Gson;

import com.foxnet.app.database.entity.ServerEntity;
import com.foxnet.app.enums.BypassCensorshipMethod;
import com.foxnet.app.enums.SniSpoofingMode;
import com.foxnet.app.services.websocket.LoginRequest;
import com.foxnet.app.services.websocket.NativeHttpsClientImpl;
import com.foxnet.app.services.websocket.NativeResponse;
import org.json.JSONObject;

final class NativeLoginTask {
    private static final String LOGIN_URL = "/api/v1/login";

    static SpeedTestResult run(ServerEntity server, String sniHost, BypassCensorshipMethod strategy,
                               SniSpoofingMode spoofing) throws Exception {
        // Allocate on the worker, never for queued jobs cancelled before they start.
        NativeHttpsClientImpl client = new NativeHttpsClientImpl(server.getHost(), server.getPort(),
                server.getMd5ServerFingerprint(), sniHost, strategy, spoofing);
        try {
            String body = new Gson().toJson(new LoginRequest(server.getUsername(), server.getPassword()));
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
            NativeResponse response = client.Post(LOGIN_URL, body, 10);
            if (response == null) throw new LoginRace.Failure(-1);
            if (response.code != 200) throw new LoginRace.Failure(response.code);
            try {
                Object token = new JSONObject(response.body).opt("access_token");
                if (token instanceof String && !((String) token).trim().isEmpty()) {
                    return new SpeedTestResult(server, (String) token);
                }
            } catch (org.json.JSONException | RuntimeException ignored) {
                // Do not put response bodies into exceptions or logs.
            }
            throw new LoginRace.Failure(LoginRace.INVALID_RESPONSE);
        } finally {
            // Cancellation never destroys a handle while nativePost is still using it.
            client.release();
        }
    }
}

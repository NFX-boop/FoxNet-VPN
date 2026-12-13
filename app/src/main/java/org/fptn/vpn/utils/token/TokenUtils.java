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

package com.foxnet.app.utils.token;

import com.elvishew.xlog.XLog;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;

import com.foxnet.app.database.entity.ServerEntity;
import com.foxnet.app.utils.BrotliUtils;
import com.foxnet.app.utils.CountryFlags;
import com.foxnet.app.exception.ErrorCode;
import com.foxnet.app.exception.PVNClientException;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Optional;

public final class TokenUtils {
    private static final String TAG = TokenUtils.class.getSimpleName();

    private static final ObjectMapper OBJECT_MAPPER;

    static {
        OBJECT_MAPPER = new ObjectMapper();
        OBJECT_MAPPER.configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
        OBJECT_MAPPER.configure(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, true);
    }

    private TokenUtils() {
    }

    public static List<ServerEntity> parseToken(String token) throws PVNClientException {
        List<ServerEntity> serverDtoList = new ArrayList<>();

        if (token == null) {
            throw new PVNClientException(ErrorCode.ACCESS_TOKEN_FORMAT_ERROR);
        }
        // Strip a single leading scheme. Preserve legacy plain Base64 input.
        String normalized = token.replaceAll("\\s+", "");
        if (normalized.isEmpty()) {
            throw new PVNClientException(ErrorCode.ACCESS_TOKEN_FORMAT_ERROR);
        }
        boolean compressed = normalized.startsWith("fptnb:");
        String clearedToken = normalized.replaceFirst("^(?:fptn://|fptn:|fptnb:)", "");
        try {
            String decodedToken;
            if (compressed) {
                decodedToken = BrotliUtils.decodeBrotliString(clearedToken);
            } else {
                decodedToken = new String(Base64.getDecoder().decode(clearedToken));
            }

            Token fptnToken = OBJECT_MAPPER.readValue(decodedToken, Token.class);
            TokenValidationUtils.validate(fptnToken);

            String username = fptnToken.getUsername();
            String password = fptnToken.getPassword();
            // add normal servers
            List<ServerFromToken> servers = fptnToken.getServers();
            if (servers != null && !servers.isEmpty()) {
                for (ServerFromToken server : servers) {
                    ServerEntity serverEntity = createServerEntity(server, username, password, false);
                    serverDtoList.add(serverEntity);
                    XLog.tag(TAG).d("Server parsed from token [server=%s]", serverEntity.getServerInfo());
                }
            }
            // add censured servers
            List<ServerFromToken> censoredServers = fptnToken.getCensoredServers();
            if (censoredServers != null && !censoredServers.isEmpty()) {
                for (ServerFromToken server : censoredServers) {
                    ServerEntity serverEntity = createServerEntity(server, username, password, true);
                    serverDtoList.add(serverEntity);
                    XLog.tag(TAG).d("Censored server parsed from token [server=%s]", serverEntity.getServerInfo());
                }
            }
        } catch (IOException | IllegalArgumentException e) {
            XLog.tag(TAG).e("Failed to decode/parse FPTN token");
            throw new PVNClientException(ErrorCode.ACCESS_TOKEN_FORMAT_ERROR);
        }

        if (serverDtoList.isEmpty()) {
            XLog.tag(TAG).e("Token contains no server entries");
            throw new PVNClientException(ErrorCode.ACCESS_TOKEN_FORMAT_ERROR);
        }

        return serverDtoList;
    }

    private static ServerEntity createServerEntity(ServerFromToken server, String username, String password, boolean censured) {
        String countryCode = Optional.ofNullable(server.getCountryCode())
                .orElse(CountryFlags.getCountryCodeFromHostName(server.getName()));

        return ServerEntity.builder()
                .id(0)
                .name(server.getName())
                .host(server.getHost())
                .port(server.getPort())
                .countryCode(countryCode)
                .username(username)
                .password(password)
                .md5ServerFingerprint(server.getMd5Fingerprint())
                .selected(false)
                .censured(censured)
                .build();
    }

}

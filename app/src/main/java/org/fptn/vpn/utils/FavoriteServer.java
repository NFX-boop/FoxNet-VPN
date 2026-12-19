package com.foxnet.app.utils;

import android.content.Context;

import com.foxnet.app.Constants;
import com.foxnet.app.database.entity.ServerEntity;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Snapshot of one directory. Room ids are only valid inside this snapshot. */
public final class FavoriteServer {
    private static final String PREFERENCE = "favorite_endpoint_v1";
    private final Map<String, ServerEntity> byKey = new HashMap<>();
    private final Map<Integer, String> byId = new HashMap<>();

    public FavoriteServer(List<ServerEntity> servers) {
        for (ServerEntity server : servers) {
            if (server.IsAuto() || server.getId() <= 0 || server.getHost() == null
                    || server.getPort() < 1 || server.getPort() > 65535) continue;
            String host = server.getHost().trim().toLowerCase(Locale.ROOT);
            if (host.isEmpty()) continue;
            String key = digest(host.length() + ":" + host + ":" + server.getPort() + ":" + server.isCensured());
            // A second (or later) match disables this key for the whole snapshot.
            byKey.put(key, byKey.containsKey(key) ? null : server);
        }
        byKey.forEach((key, server) -> {
            if (server != null) byId.put(server.getId(), key);
        });
    }

    public ServerEntity resolve(String key) {
        return byKey.get(key);
    }

    public String keyFor(ServerEntity server) {
        return byId.get(server.getId());
    }

    public static String read(Context context) {
        return context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE)
                .getString(PREFERENCE, null);
    }

    public static void save(Context context, String key) {
        context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE)
                .edit().putString(PREFERENCE, key).apply();
    }

    private static String digest(String value) {
        try {
            byte[] bytes = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(bytes);
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }
}

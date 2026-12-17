package org.telegram.tgnet.elsewire;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.UserConfig;

import java.util.concurrent.atomic.AtomicBoolean;

/** Confined to one account's serial worker. Never log the command, state or result. */
final class Session {
    private final int account;
    private final AtomicBoolean stopping = new AtomicBoolean();
    private Vault vault;
    private String server;
    private String state = "";
    private String deviceKey = "";
    private JSONObject snapshot;
    private boolean restored;
    volatile SecretRoutes routes;
    volatile long login;
    private long securityCursor;
    private JSONArray recovery = new JSONArray();

    Session(int account) {
        this.account = account;
    }

    private Vault vault() {
        if (vault == null) vault = new Vault(ApplicationLoader.applicationContext, account);
        return vault;
    }

    JSONObject current() throws Exception {
        if (!restored) {
            String saved = vault().read();
            if (!saved.isEmpty()) {
                JSONObject data = new JSONObject(saved);
                server = data.getString("server");
                securityCursor = data.optLong("security_cursor");
                state = data.getString("state");
                deviceKey = data.optString("device_key");
                if (data.has("recovery")) recovery = data.getJSONArray("recovery");
                snapshot = invoke(command("view"));
                requireSuccess(snapshot);
                routes = routes(snapshot);
            }
            MediaFiles.clean(account, snapshot);
            restored = true;
        }
        return snapshot;
    }

    boolean expired() {
        return snapshot != null && snapshot.optLong("expires_at_ms") == 0;
    }

    long self() throws JSONException {
        return snapshot == null ? 0 : snapshot.getJSONObject("me").getLong("id");
    }

    static JSONObject command(String op, Object... fields) throws JSONException {
        JSONObject command = new JSONObject().put("op", op);
        for (int i = 0; i < fields.length; i += 2) {
            command.put((String) fields[i], fields[i + 1]);
        }
        return command;
    }

    JSONObject openVoice(long peer, boolean contact) throws JSONException {
        return command("voice", "action", "open", "server", server, "state", state,
                "peer", peer, "contact", contact);
    }

    private JSONObject invoke(JSONObject command) throws JSONException {
        command.put("server", server).put("state", state);
        String request = command.toString();
        return new JSONObject(switch (command.getString("op")) {
            case "queue", "retry", "download" -> NativeBridge.transfer(request, stopping);
            default -> NativeBridge.call(request);
        });
    }

    private void save(String origin, JSONObject result) throws Exception {
        save(origin, result, deviceKey);
    }

    private void save(String origin, JSONObject result, String binding) throws Exception {
        String next = result.getString("state");
        if (next.isEmpty()) throw new Failure("invalid_state", 0);
        // The native event history and the foreground alert watermark must commit together.
        JSONObject security = result.optJSONObject("security");
        long cursor = securityCursor;
        if (security != null) {
            JSONArray events = security.getJSONArray("events");
            for (int i = 0; i < events.length(); i++) {
                cursor = Math.max(cursor, events.getJSONObject(i).getLong("cursor"));
            }
        }
        if (!state.equals(next) || cursor != securityCursor || !origin.equals(server) || !binding.equals(deviceKey)) {
            String value = new JSONObject().put("server", origin).put("state", next)
                    .put("device_key", binding).put("security_cursor", cursor).put("recovery", recovery).toString();
            vault().write(value);
            securityCursor = cursor;
        }
        server = origin;
        state = next;
        deviceKey = binding;
        snapshot = result;
        routes = routes(result);
    }

    private static SecretRoutes routes(JSONObject view) {
        JSONObject secret = view.optJSONObject("secret");
        JSONObject me = view.optJSONObject("me");
        if (secret == null || me == null || view.optLong("expires_at_ms") == 0) return null;
        SecretRoutes routes = new SecretRoutes(me.optLong("id"), view.optLong("expires_at_ms"),
                secret.optBoolean("enabled"));
        JSONArray peers = secret.optJSONArray("peers");
        if (peers != null) {
            for (int i = 0; i < peers.length(); i++) routes.pin(peers.optLong(i));
        }
        JSONArray messages = view.optJSONArray("messages");
        if (messages != null && (secret.optBoolean("enabled") || peers != null && peers.length() > 0)) {
            for (int i = 0; i < messages.length(); i++) {
                JSONObject row = messages.optJSONObject(i);
                routes.message(row.optLong("sender"), row.optLong("recipient"));
            }
        }
        return routes;
    }

    long securityCursor() {
        return securityCursor;
    }

    String origin() throws Exception {
        current();
        return server;
    }

    JSONObject auth(JSONObject command, byte[] passphrase, byte[] encrypted, AtomicBoolean cancelled) throws Exception {
        current();
        String origin = command.getString("server");
        // Rust checks the stored canonical origin before any network call. Existing
        // sessions may use a spelling such as localhost or a trailing slash.
        if (snapshot != null && !origin.equals(server) && !command.getString("op").equals("capabilities")) {
            throw new Failure("invalid_state", 0);
        }
        String op = command.getString("op");
        if (snapshot != null && (op.equals("code") || op.equals("signup") || op.equals("key_signup"))) {
            throw new Failure("invalid_state", 0);
        }
        String request = command.put("state", state).toString();
        JSONObject result = new JSONObject(passphrase == null ? NativeBridge.call(request)
                : NativeBridge.key(request, passphrase, encrypted, cancelled));
        requireSuccess(result);
        if (snapshot != null && op.equals("capabilities")) server = result.getString("origin");
        return result;
    }

    String deviceKey() {
        return deviceKey;
    }

    void install(String origin, JSONObject result, String binding) throws Exception {
        long userId = result.getJSONObject("me").getLong("id");
        long slotUser = UserConfig.getInstance(account).getClientUserId();
        if ((slotUser != 0 && slotUser != userId) || (snapshot != null && (self() != userId ||
                !snapshot.getJSONObject("me").getString("instance")
                        .equals(result.getJSONObject("me").getString("instance"))))) {
            NativeBridge.call(command("logout", "server", origin, "state", result.getString("state")).toString());
            throw new Failure("invalid_state", 0);
        }
        save(origin, result, binding);
        login++;
    }

    /** Identity equality means no durable change, including receipt bookkeeping. */
    JSONObject poll() throws Exception {
        JSONObject before = current();
        if (before == null) throw new Failure("unauthenticated", 0);
        JSONObject result = call("poll");
        return result.optBoolean("unchanged") ? before : result;
    }

    JSONObject call(String op, Object... fields) throws Exception {
        if (current() == null) throw new Failure("unauthenticated", 0);
        JSONObject request = command(op, fields);
        JSONObject result = invoke(request);
        // Documents lack a stock pending row. Commit their retry key with the native outbox
        // before any network call, so idle polls need not scan the full conversation history.
        if (op.equals("queue") && request.has("attachment") && !result.optString("request_id").isEmpty()) {
            recovery.put(result.getString("request_id"));
        }
        // A failed retry can change the outbox. Preserve it before notifying the caller.
        if (result.has("state")) save(server, result);
        requireSuccess(result);
        return result;
    }

    /** Recover uploads and sends whose local rows were removed by expired account cleanup. */
    JSONObject recover(JSONObject synced) throws Exception {
        JSONArray rows = synced.getJSONArray("messages");
        while (recovery.length() > 0) {
            String key = recovery.getString(0);
            for (int i = 0; i < rows.length(); i++) {
                JSONObject row = rows.getJSONObject(i);
                if (key.equals(row.getString("request_id")) && row.getLong("sender") == self()
                        && "pending".equals(row.getString("status"))) {
                    try {
                        return call("retry", "request_id", key);
                    } finally {
                        if (row.has("attachment_path")) MediaFiles.clean(account, snapshot);
                    }
                }
            }
            recovery.remove(0);
        }
        return synced;
    }

    // Called outside the worker. Only the Java atomic flag crosses the thread boundary.
    void stopTransfers() {
        stopping.set(true);
    }

    void logout(boolean expired) throws Exception {
        try {
            if (current() != null && expired) {
                JSONObject result = invoke(command("expire"));
                requireSuccess(result);
                if (!result.getString("state").isEmpty()) {
                    recovery = new JSONArray();
                    JSONArray rows = result.getJSONArray("messages");
                    for (int i = 0; i < rows.length(); i++) {
                        JSONObject row = rows.getJSONObject(i);
                        if ("pending".equals(row.getString("status"))) recovery.put(row.getString("request_id"));
                    }
                    save(server, result);
                    return;
                }
            }
            clearLocal(!expired);
        } catch (Exception | LinkageError failure) {
            clearLocal(false);
            throw failure;
        } finally {
            stopping.set(false);
        }
    }

    private void clearLocal(boolean revoke) throws Exception {
        try {
            vault().clear();
            new DeviceProof(account).delete();
            if (revoke && snapshot != null) invoke(command("logout"));
        } finally {
            snapshot = null;
            routes = null;
            MediaFiles.clean(account, null);
            state = "";
            deviceKey = "";
            server = null;
            securityCursor = 0;
            recovery = new JSONArray();
            restored = true;
        }
    }

    private static void requireSuccess(JSONObject result) throws JSONException, Failure {
        String error = result.getString("error");
        if (!error.isEmpty()) throw new Failure(error, result.optInt("retry_after_seconds"));
    }

    static final class Failure extends Exception {
        final String code;
        final int delay;

        Failure(String code, int delay) {
            this.code = code;
            this.delay = delay;
        }
    }
}

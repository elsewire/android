package org.telegram.tgnet.elsewire;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.UserConfig;

/** Confined to one account's serial worker. Never log the command, state or result. */
final class Session {
    private final int account;
    private Vault vault;
    private String server;
    private String state = "";
    private JSONObject snapshot;
    private boolean restored;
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
                state = data.getString("state");
                if (data.has("recovery")) recovery = data.getJSONArray("recovery");
                snapshot = invoke(command("view"));
                requireSuccess(snapshot);
            }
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

    private JSONObject invoke(JSONObject command) throws JSONException {
        command.put("server", server).put("state", state);
        return new JSONObject(NativeBridge.call(command.toString()));
    }

    private void save(String origin, JSONObject result) throws Exception {
        String next = result.getString("state");
        if (next.isEmpty()) throw new Failure("invalid_state", 0);
        if (!state.equals(next)) {
            String value = new JSONObject().put("server", origin).put("state", next)
                    .put("recovery", recovery).toString();
            vault().write(value);
        }
        server = origin;
        state = next;
        snapshot = result;
    }

    JSONObject provision(JSONObject command) throws Exception {
        String op = command.getString("op");
        if (!op.equals("code") && !op.equals("signup") && !op.equals("login")) {
            throw new Failure("invalid_request", 0);
        }
        current();
        String origin = command.getString("server");
        if (snapshot != null && (!origin.equals(server) || !op.equals("login"))) {
            throw new Failure("invalid_state", 0);
        }
        command.put("state", state);
        JSONObject result = new JSONObject(NativeBridge.call(command.toString()));
        requireSuccess(result);
        if (op.equals("code")) return null;
        long userId = result.getJSONObject("me").getLong("id");
        long slotUser = UserConfig.getInstance(account).getClientUserId();
        if ((slotUser != 0 && slotUser != userId) || (snapshot != null && (self() != userId ||
                !snapshot.getJSONObject("me").getString("instance")
                        .equals(result.getJSONObject("me").getString("instance"))))) {
            NativeBridge.call(command("logout", "server", origin, "state", result.getString("state")).toString());
            throw new Failure("invalid_state", 0);
        }
        save(origin, result);
        return result;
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
        JSONObject result = invoke(command(op, fields));
        // A failed retry can change the outbox. Preserve it before notifying the caller.
        if (result.has("state")) save(server, result);
        requireSuccess(result);
        return result;
    }

    /** Recover sends whose stock local rows were removed by the expired account cleanup. */
    JSONObject recover(JSONObject synced) throws Exception {
        JSONArray rows = synced.getJSONArray("messages");
        while (recovery.length() > 0) {
            String key = recovery.getString(0);
            for (int i = 0; i < rows.length(); i++) {
                JSONObject row = rows.getJSONObject(i);
                if (key.equals(row.getString("request_id")) && row.getLong("sender") == self()
                        && "pending".equals(row.getString("status"))) {
                    return call("retry", "request_id", key);
                }
            }
            recovery.remove(0);
        }
        return synced;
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
        }
    }

    private void clearLocal(boolean revoke) throws Exception {
        try {
            vault().clear();
            if (revoke && snapshot != null) invoke(command("logout"));
        } finally {
            snapshot = null;
            state = "";
            server = null;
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

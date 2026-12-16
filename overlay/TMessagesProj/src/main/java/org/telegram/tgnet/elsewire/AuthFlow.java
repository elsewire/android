package org.telegram.tgnet.elsewire;

import android.content.ContentResolver;
import android.net.Uri;
import android.util.Base64;

import org.json.JSONObject;
import org.telegram.messenger.ApplicationLoader;

import java.io.InputStream;
import java.io.OutputStream;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/** One origin, slot and UI lifetime. All JNI calls run on the account worker. */
public final class AuthFlow {
    public enum Step { CAPABILITIES, LEGACY, CODE_SENT, PROVIDER, TOTP_REQUIRED, TOTP_SETUP,
        SECURITY, AUTHENTICATED, OK, RESET, FAILURE }

    public static final class Result {
        public final Step step;
        public final JSONObject data;
        public final String error;

        private Result(Step step, JSONObject data, String error) {
            this.step = step;
            this.data = data;
            this.error = error;
        }

        static Result failure(String code) {
            return new Result(Step.FAILURE, null, code);
        }
    }

    private final ElsewireRpc client;
    private final Session session;
    private final int account;
    private final int generation;
    private final AtomicBoolean cancelled = new AtomicBoolean();
    private String origin, instance, ticket;
    private String deviceKey = "";
    private JSONObject provider;
    private boolean legacy;

    public AuthFlow(int account, String origin) {
        this.account = account;
        this.origin = origin;
        client = ElsewireRpc.slot(account);
        session = client.session;
        generation = client.generation.get();
    }

    private boolean valid() {
        return !cancelled.get() && client.generation.get() == generation;
    }

    private void check() throws Session.Failure {
        if (!valid()) throw new Session.Failure("invalid_state", 0);
    }

    public void cancel() {
        if (cancelled.getAndSet(true)) return;
        client.worker.execute(() -> {
            provider = null;
            ticket = null;
            try {
                NativeBridge.call(Session.command("auth_cancel", "server", origin).toString());
            } catch (Exception | LinkageError ignored) {
                // A cancelled flow never reuses a native continuation.
            }
        });
    }

    public void send(String op, Consumer<Result> done, Object... fields) {
        submit(op, done, null, null, fields);
    }

    /** Takes ownership of passphrase and clears it on every exit. */
    public void key(String op, Uri uri, byte[] passphrase, Consumer<Result> done, Object... fields) {
        submit(op, done, uri, passphrase, fields);
    }

    private void submit(String op, Consumer<Result> done, Uri uri, byte[] passphrase, Object[] fields) {
        client.worker.execute(() -> {
            Result reply;
            try {
                check();
                if (origin == null) origin = session.origin();
                if (origin == null) throw new Session.Failure("invalid_state", 0);
                reply = run(op, Session.command(op, fields), uri, passphrase);
            } catch (Session.Failure failure) {
                reply = Result.failure(failure.code);
            } catch (Exception | LinkageError failure) {
                reply = Result.failure("storage");
            } finally {
                if (passphrase != null) Arrays.fill(passphrase, (byte) 0);
            }
            Result result = reply;
            org.telegram.messenger.AndroidUtilities.runOnUIThread(() -> {
                if (valid()) done.accept(result);
            });
        });
    }

    private JSONObject call(JSONObject command) throws Exception {
        check();
        return session.auth(command.put("server", origin), null, null, cancelled);
    }

    private Result run(String op, JSONObject command, Uri uri, byte[] passphrase) throws Exception {
        switch (op) {
            case "capabilities":
                JSONObject capabilities;
                try {
                    capabilities = call(command);
                } catch (Session.Failure failure) {
                    if (!failure.code.equals("invalid_request") && !failure.code.equals("unsupported_version")) throw failure;
                    legacy = true;
                    return new Result(Step.LEGACY, null, "");
                }
                // Rust has checked this exact canonical origin against the transport and snapshot.
                origin = capabilities.getString("origin");
                instance = capabilities.getString("instance");
                return new Result(Step.CAPABILITIES, capabilities, "");
            case "security":
                return new Result(Step.SECURITY, client.security(generation), "");
            case "code":
                call(command);
                return new Result(Step.CODE_SENT, null, "");
            case "login":
                if (!legacy) throw new Session.Failure("invalid_request", 0);
                // Only an explicit legacy capability response permits password login here.
            case "signup":
                return install(call(command), "");
            case "credential":
                JSONObject continuation = provider;
                provider = null;
                if (continuation == null) throw new Session.Failure("invalid_state", 0);
                return finish(call(continuation.put("credential_json", command.getString("credential_json"))));
            case "verify_totp":
                String handle = ticket;
                ticket = null;
                if (handle == null) throw new Session.Failure("invalid_state", 0);
                return finish(call(command.put("handle", handle)));
            case "password_login": case "key_signup": case "key_login": case "passkey_login":
            case "totp_enroll": case "totp_confirm": case "passkey_enroll": case "device_revoke":
            case "recovery_start": case "recovery_cancel": case "recovery_finish":
                break;
            default:
                throw new Session.Failure("invalid_request", 0);
        }
        if (instance == null || legacy) throw new Session.Failure("invalid_state", 0);
        DeviceProof device = new DeviceProof(account);
        deviceKey = device.prepare(session.deviceKey(), op.endsWith("_login") || op.equals("key_signup"));
        command.put("device_key", deviceKey).put("instance", instance);
        Object password = command.remove("password"), code = command.remove("code");
        JSONObject challenge = uri == null ? call(command) : keyBegin(command, uri, passphrase);
        check();
        if (!"device_proof".equals(challenge.getString("step"))) throw new Session.Failure("invalid_state", 0);
        JSONObject next = Session.command("auth_continue", "handle", challenge.getString("handle"),
                "device_signature", device.sign(challenge.getString("transcript")), "password", password, "code", code);
        if (op.startsWith("passkey_")) {
            provider = next;
            return new Result(Step.PROVIDER, challenge, "");
        }
        Result reply = finish(call(next));
        if (op.equals("recovery_finish") && reply.step == Step.OK) return new Result(Step.RESET, null, "");
        return reply;
    }

    private JSONObject keyBegin(JSONObject command, Uri uri, byte[] passphrase) throws Exception {
        if (!"content".equals(uri.getScheme())) throw new Session.Failure("file", 0);
        ContentResolver resolver = ApplicationLoader.applicationContext.getContentResolver();
        byte[] expected = null;
        if (!command.getString("op").equals("key_login")) {
            JSONObject generated = session.auth(Session.command("key_generate", "server", origin,
                    "instance", instance), passphrase, new byte[0], cancelled);
            command.put("public_key", generated.getString("public_key"));
            expected = Base64.decode(generated.getString("encrypted_file"), Base64.NO_WRAP);
        }
        check();
        byte[] bytes;
        try {
            if (expected != null) {
                try (OutputStream out = resolver.openOutputStream(uri, "wt")) {
                    if (out == null) throw new java.io.IOException();
                    out.write(expected);
                }
            }
            try (InputStream input = resolver.openInputStream(uri)) {
                bytes = AuthData.read(input);
            }
            if (expected != null && !Arrays.equals(expected, bytes)) throw new java.io.IOException();
        } catch (Exception failure) {
            throw new Session.Failure("file", 0);
        }
        check();
        return session.auth(command.put("server", origin), passphrase, bytes, cancelled);
    }

    private Result finish(JSONObject result) throws Exception {
        switch (result.getString("step")) {
            case "authenticated": return install(result, deviceKey);
            case "totp_required":
                ticket = result.getString("handle");
                return new Result(Step.TOTP_REQUIRED, result, "");
            case "totp_setup": return new Result(Step.TOTP_SETUP, result, "");
            case "ok": return new Result(Step.OK, null, "");
            default: throw new Session.Failure("invalid_state", 0);
        }
    }

    private Result install(JSONObject result, String binding) throws Exception {
        check();
        session.install(origin, result, binding);
        check();
        client.authenticated(generation, result);
        return new Result(Step.AUTHENTICATED, null, "");
    }
}

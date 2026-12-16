package org.telegram.tgnet.elsewire;

import android.net.Uri;
import android.widget.Toast;

import org.json.JSONException;
import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.Utilities;
import org.telegram.messenger.elsewire.TelegramData;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.QuickAckDelegate;
import org.telegram.tgnet.RequestDelegate;
import org.telegram.tgnet.RequestDelegateTimestamp;
import org.telegram.tgnet.TLObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.WriteToSocketDelegate;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Owns the entire app RPC path. Unsupported methods fail locally. */
public final class ElsewireRpc {
    private static final ElsewireRpc[] slots = new ElsewireRpc[UserConfig.MAX_ACCOUNT_COUNT];
    final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor();
    final AtomicInteger generation = new AtomicInteger();
    private final ConcurrentHashMap<Integer, Pending> requests = new ConcurrentHashMap<>();
    private final int account;
    final Session session;
    private final PollSchedule cadence = new PollSchedule();
    private ScheduledFuture<?> nextPoll;
    private boolean active;
    private boolean started;

    private ElsewireRpc(int account) {
        this.account = account;
        session = new Session(account);
    }

    static synchronized ElsewireRpc slot(int account) {
        if (slots[account] == null) slots[account] = new ElsewireRpc(account);
        return slots[account];
    }

    public static void start(int account) {
        ElsewireRpc client = slot(account);
        int epoch = client.generation.get();
        client.worker.execute(() -> {
            if (client.started || client.generation.get() != epoch) return;
            try {
                JSONObject saved = client.session.current();
                if (saved != null && !client.session.expired() && !UserConfig.getInstance(account).isClientActivated()) {
                    client.activate(epoch, saved);
                }
                client.started = true;
                client.schedule(0);
            } catch (Exception | LinkageError unavailable) {
                // Storage may be locked before first device unlock. Retry on foreground.
            }
        });
    }

    private void activate(int epoch, JSONObject result) {
        AndroidUtilities.runOnUIThread(() -> {
            if (epoch == generation.get()) {
                TelegramData.signedIn(account, result);
                ConnectionsManager.getInstance(account).reportReachability(true);
            }
        });
    }

    void authenticated(int epoch, JSONObject result) {
        activate(epoch, result);
        cadence.reset();
        schedule(1);
        scheduleSecurity(1);
    }

    private ScheduledFuture<?> securityPoll;
    private String pending;

    private void scheduleSecurity(int seconds) {
        if (securityPoll != null) securityPoll.cancel(false);
        securityPoll = active ? worker.schedule(this::pollSecurity, seconds, TimeUnit.SECONDS) : null;
    }

    private void pollSecurity() {
        int epoch = generation.get();
        int delay = 30;
        try {
            if (session.current() == null || session.expired() ||
                    session.self() != UserConfig.getInstance(account).getClientUserId()) return;
            if (security(epoch).optBoolean("more")) delay = 0;
        } catch (Session.Failure failure) {
            if (failure.code.equals("invalid_request") || failure.code.equals("unsupported_version")) return;
            delay = Math.max(delay, failure.delay);
        } catch (Exception | LinkageError unavailable) {
            delay = 60;
        }
        if (epoch == generation.get()) scheduleSecurity(delay);
    }

    JSONObject security(int epoch) throws Exception {
        long before = session.securityCursor();
        JSONObject snapshot = session.call("security");
        JSONObject security = snapshot.getJSONObject("security");
        JSONObject recovery = security.optJSONObject("pending");
        JSONObject current = security.optJSONObject("current");
        String request = recovery == null ? "" : recovery.getString("request_id");
        if (current != null && !new DeviceProof(account).matches(session.deviceKey())) {
            current = null;
            security.remove("current");
        }
        security.put("session_expires_at_ms", snapshot.getLong("expires_at_ms"));
        if (recovery != null && !request.equals(pending) &&
                (current == null || !current.getString("id").equals(recovery.getString("device_id")))) {
            notice(epoch, R.string.ElsewireRecoveryAlert);
        } else if (session.securityCursor() > before) {
            notice(epoch, R.string.ElsewireSecurityAlert);
        }
        pending = request;
        return security;
    }

    public static void setActive(int account, boolean active) {
        ElsewireRpc client = slot(account);
        if (active) start(account);
        client.worker.execute(() -> {
            if (client.active == active) return;
            client.active = active;
            client.pending = null;
            client.scheduleSecurity(0);
            client.cadence.reset();
            client.schedule(0);
        });
    }

    private void schedule(int delay) {
        if (nextPoll != null) nextPoll.cancel(false);
        nextPoll = active ? worker.schedule(this::poll, delay, TimeUnit.SECONDS) : null;
    }

    private void poll() {
        int delay;
        int epoch = generation.get();
        try {
            JSONObject before = session.current();
            if (before == null || session.expired() || session.self() != UserConfig.getInstance(account).getClientUserId()) return;
            JSONObject after = session.poll();
            if (generation.get() != epoch) return;
            ConnectionsManager.getInstance(account).reportReachability(true);
            if (after != before) {
                TelegramData.synced(account, before, after);
                MediaFiles.clean(account, after);
            }
            delay = cadence.success(after == before, after != before && after.optBoolean("more"));
            if (delay != 0) {
                JSONObject recovered = session.recover(after);
                if (recovered != after && generation.get() == epoch) {
                    TelegramData.synced(account, after, recovered);
                    delay = cadence.success(false, true);
                }
            }
        } catch (Session.Failure failure) {
            if (epoch != generation.get()) return;
            if (failure.code.equals("network") || failure.code.equals("unavailable")) {
                ConnectionsManager.getInstance(account).reportReachability(false);
            }
            if (failure.code.equals("unauthenticated")) {
                AndroidUtilities.runOnUIThread(() -> {
                    if (generation.get() == epoch) {
                        org.telegram.messenger.MessagesController.getInstance(account).performLogout(0);
                    }
                });
                return;
            }
            // The picker already closed when an offline upload was queued. Report a
            // permanent storage refusal when the foreground worker finally retries it.
            if (failure.code.equals("quota_exceeded")) notice(epoch, R.string.ElsewireQuotaExceeded);
            if (failure.code.equals("file_too_large")) notice(epoch, R.string.ElsewireFileTooLarge);
            delay = cadence.failure(failure.delay);
        } catch (Exception | LinkageError unavailable) {
            delay = cadence.failure(0);
        }
        schedule(delay);
    }

    /** Bound to the login that opened the room list, including across account slot reuse. */
    public static final class Rooms {
        public enum Action {
            LIST("room_list"), CREATE("room_create"), OPEN("room_open"), LOOKUP("lookup"),
            MEMBER("room_set_member"), LEAVE("room_set_member"), POST("room_post"), DELETE("room_delete_post");

            final String op;
            Action(String op) { this.op = op; }
        }

        public interface Callback {
            void complete(JSONObject result, String error, int retrySeconds);
        }

        private final ElsewireRpc client;
        private final int epoch;
        public final long self;

        public Rooms(int account) {
            client = slot(account);
            epoch = client.generation.get();
            self = UserConfig.getInstance(account).getClientUserId();
        }

        public boolean current() {
            return epoch == client.generation.get() && self > 0 && client.account == UserConfig.selectedAccount
                    && self == UserConfig.getInstance(client.account).getClientUserId();
        }

        public void call(Action action, Callback callback, Object... fields) {
            client.worker.execute(() -> {
                Session session = client.session;
                try {
                    if (!current() || session.current() == null || session.expired() || session.self() != self) {
                        deliver(callback, null, "unauthenticated", 0);
                        return;
                    }
                    JSONObject result = session.call(action.op, fields);
                    // Never pass the durable direct snapshot to the room screen.
                    deliver(callback, action == Action.LOOKUP ? result.getJSONObject("found") : result, "", 0);
                } catch (Session.Failure failure) {
                    deliver(callback, null, failure.code, failure.delay);
                } catch (Exception | LinkageError failure) {
                    deliver(callback, null, "unavailable", 0);
                }
            });
        }

        private void deliver(Callback callback, JSONObject result, String error, int delay) {
            AndroidUtilities.runOnUIThread(() -> {
                if (current()) callback.complete(result, error, delay);
                else callback.complete(null, "unauthenticated", 0);
            });
        }
    }

    /** Capture the slot before leaving the app. A late picker result cannot cross a logout. */
    public static final class DocumentRequest {
        private final ElsewireRpc client;
        private final int epoch;
        private final long peer;
        private final int message;

        public DocumentRequest(int account, long peer, int message) {
            client = slot(account);
            epoch = client.generation.get();
            this.peer = peer;
            this.message = message;
        }

        public void submit(Uri uri) {
            if (client.generation.get() != epoch) return;
            notice(message == 0 ? R.string.ElsewireSendingFile : R.string.ElsewireSavingFile);
            client.worker.execute(() -> {
                int account = client.account;
                if (client.generation.get() != epoch) return;
                try {
                    Session session = client.session;
                    JSONObject before = session.current();
                    if (before == null || session.expired() || peer <= 0 || peer == session.self()
                            || session.self() != UserConfig.getInstance(account).getClientUserId()) {
                        notice(R.string.ElsewireAccountError);
                        return;
                    }
                    JSONObject after = MediaFiles.transfer(account, session, peer, message, uri,
                            () -> client.generation.get() == epoch);
                    if (client.generation.get() != epoch) return;
                    TelegramData.synced(account, before, after);
                    client.cadence.reset();
                    client.schedule(1);
                    notice(message == 0 ? R.string.ElsewireFileSent : R.string.ElsewireFileSaved);
                } catch (DocumentStreams.TooLarge tooLarge) {
                    notice(R.string.ElsewireFileTooLarge);
                } catch (Session.Failure failure) {
                    if (client.generation.get() != epoch) return;
                    int error = switch (failure.code) {
                        case "file_too_large" -> R.string.ElsewireFileTooLarge;
                        case "quota_exceeded" -> R.string.ElsewireQuotaExceeded;
                        case "network", "unavailable", "rate_limited" -> message == 0
                                ? R.string.ElsewireFilePending : R.string.ElsewireFileError;
                        default -> R.string.ElsewireFileError;
                    };
                    notice(error);
                    client.schedule(client.cadence.failure(failure.delay));
                } catch (Exception | LinkageError failure) {
                    notice(R.string.ElsewireFileError);
                }
            });
        }

        private void notice(int resource) {
            client.notice(epoch, resource);
        }
    }

    private void notice(int epoch, int resource) {
        AndroidUtilities.runOnUIThread(() -> {
            if (generation.get() == epoch) {
                Toast.makeText(ApplicationLoader.applicationContext, LocaleController.getString(resource),
                        Toast.LENGTH_SHORT).show();
            }
        });
    }

    public static void logout(int account, int type) {
        ElsewireRpc client = slot(account);
        client.generation.incrementAndGet();
        client.session.stopTransfers();
        client.requests.clear();
        client.worker.execute(() -> {
            if (client.nextPoll != null) client.nextPoll.cancel(false);
            if (client.securityPoll != null) client.securityPoll.cancel(false);
            client.pending = null;
            try {
                client.session.logout(type == 0);
            } catch (Exception | LinkageError failure) {
                // Never send an outstanding request with an old session after logout.
            }
        });
    }

    private static final class Pending {
        volatile int guid;
    }

    /** The true result tells ConnectionsManager that this call must never reach MTProto. */
    public static boolean dispatch(int account, int token, TLObject request, RequestDelegate completion,
            RequestDelegateTimestamp timed, QuickAckDelegate quick, WriteToSocketDelegate written) {
        ElsewireRpc client = slot(account);
        int epoch = client.generation.get();
        Pending pending = new Pending();
        client.requests.put(token, pending);
        client.worker.execute(() -> {
            TLObject response = null;
            TLRPC.TL_error error = null;
            try {
                if (client.requests.get(token) != pending || epoch != client.generation.get()) return;
                response = Methods.handle(account, client.session, request);
                if (request instanceof TLRPC.TL_messages_sendMessage) {
                    client.cadence.reset();
                    client.schedule(1);
                }
            } catch (Session.Failure failure) {
                error = Methods.error(failure);
            } catch (Exception | LinkageError unavailable) {
                error = Methods.error(new Session.Failure("internal", 0));
            } finally {
                request.freeResources();
            }
            TLObject result = response;
            TLRPC.TL_error problem = error;
            Utilities.stageQueue.postRunnable(() -> {
                try {
                    if (!client.requests.remove(token, pending) || epoch != client.generation.get()) return;
                    if (problem == null && written != null) written.run();
                    if (problem == null && quick != null) quick.run();
                    if (completion != null) completion.run(result, problem);
                    else if (timed != null) timed.run(result, problem, System.currentTimeMillis());
                } finally {
                    if (result != null) result.freeResources();
                }
            });
        });
        return true;
    }

    public static boolean cancel(int account, int token, Runnable onCancelled) {
        Utilities.stageQueue.postRunnable(() -> {
            slot(account).requests.remove(token);
            if (onCancelled != null) onCancelled.run();
        });
        return true;
    }

    public static boolean bind(int account, int token, int guid) {
        Utilities.stageQueue.postRunnable(() -> {
            Pending pending = slot(account).requests.get(token);
            if (pending != null) pending.guid = guid;
        });
        return true;
    }

    public static boolean cancelGuid(int account, int guid) {
        if (guid != 0) Utilities.stageQueue.postRunnable(() -> {
            ElsewireRpc client = slot(account);
            for (java.util.Map.Entry<Integer, Pending> request : client.requests.entrySet()) {
                Pending pending = request.getValue();
                if (pending.guid == guid) client.requests.remove(request.getKey(), pending);
            }
        });
        return true;
    }
}

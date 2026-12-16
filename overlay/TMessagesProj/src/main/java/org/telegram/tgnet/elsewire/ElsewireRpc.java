package org.telegram.tgnet.elsewire;

import org.json.JSONException;
import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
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
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor();
    private final AtomicInteger generation = new AtomicInteger();
    private final ConcurrentHashMap<Integer, Pending> requests = new ConcurrentHashMap<>();
    private final int account;
    private final Session session;
    private final PollSchedule cadence = new PollSchedule();
    private ScheduledFuture<?> nextPoll;
    private boolean active;
    private boolean started;

    private ElsewireRpc(int account) {
        this.account = account;
        session = new Session(account);
    }

    private static synchronized ElsewireRpc slot(int account) {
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

    /** Blocking authentication entry point. Call off the main and stage queues. */
    public static String provision(int account, String commandJson) {
        if (account < 0 || account >= slots.length) return "invalid_request";
        ElsewireRpc client = slot(account);
        int epoch = client.generation.get();
        try {
            return client.worker.submit(() -> {
                if (epoch != client.generation.get()) return "invalid_state";
                try {
                    JSONObject result = client.session.provision(new JSONObject(commandJson));
                    if (epoch != client.generation.get()) return "invalid_state";
                    if (result != null) {
                        client.activate(epoch, result);
                        client.cadence.reset();
                        client.schedule(1);
                    }
                    return "";
                } catch (Session.Failure failure) {
                    return failure.code;
                } catch (JSONException malformed) {
                    return "invalid_request";
                } catch (Exception unavailable) {
                    return "storage";
                }
            }).get();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return "internal";
        } catch (Exception unavailable) {
            return "internal";
        }
    }

    public static void setActive(int account, boolean active) {
        ElsewireRpc client = slot(account);
        if (active) start(account);
        client.worker.execute(() -> {
            if (client.active == active) return;
            client.active = active;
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
            if (after != before) TelegramData.synced(account, before, after);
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
            delay = cadence.failure(failure.delay);
        } catch (Exception | LinkageError unavailable) {
            delay = cadence.failure(0);
        }
        schedule(delay);
    }

    public static void logout(int account, int type) {
        ElsewireRpc client = slot(account);
        client.generation.incrementAndGet();
        client.requests.clear();
        client.worker.execute(() -> {
            if (client.nextPoll != null) client.nextPoll.cancel(false);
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

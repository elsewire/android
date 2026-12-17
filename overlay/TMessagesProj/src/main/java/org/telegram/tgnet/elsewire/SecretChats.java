package org.telegram.tgnet.elsewire;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.UserConfig;

import java.util.HashMap;
import java.util.Map;

/** Device-local text chats. No Telegram message, draft, user or dialog projection. */
public final class SecretChats {
    public enum Action {
        OPEN(null), INIT("secret_init"), LOOKUP("lookup"), PAIR("secret_pair"),
        PREFERENCE("secret_preference"), QUEUE("secret_queue"), RETRY("secret_retry"), POLL("secret_poll");

        final String op;
        Action(String op) { this.op = op; }
    }

    public interface Callback {
        void complete(View view, String error, int retrySeconds);
    }

    public static final class View {
        public final JSONObject secret;
        public final Map<Long, String> usernames = new HashMap<>();
        public final JSONObject found;
        public final String requestId;
        public final boolean more;

        private View(JSONObject snapshot, JSONObject result) throws JSONException {
            secret = snapshot.getJSONObject("secret");
            JSONArray profiles = snapshot.getJSONArray("peers");
            for (int i = 0; i < profiles.length(); i++) {
                JSONObject profile = profiles.getJSONObject(i);
                usernames.put(profile.getLong("id"), profile.getString("username"));
            }
            found = result.optJSONObject("found");
            requestId = result.optString("request_id");
            more = result.optBoolean("more");
        }
    }

    private final ElsewireRpc client;
    private final int account, epoch;
    private final long login;
    public final long self;

    public SecretChats(int account) {
        this.account = account;
        client = ElsewireRpc.slot(account);
        epoch = client.generation.get();
        login = client.session.login;
        self = UserConfig.getInstance(account).getClientUserId();
    }

    public static boolean opensSecret(int account, long peer) {
        if (peer <= 0 || peer == UserConfig.getInstance(account).getClientUserId()) return false;
        SecretRoutes routes = ElsewireRpc.slot(account).session.routes;
        // Never assume a cloud default while encrypted storage is unavailable.
        return routes == null || routes.remaining(UserConfig.getInstance(account).getClientUserId(),
                System.currentTimeMillis()) == 0 || routes.opensSecret(peer);
    }

    public boolean current() {
        return epoch == client.generation.get() && login == client.session.login
                && account == UserConfig.selectedAccount && self > 0
                && self == UserConfig.getInstance(account).getClientUserId();
    }

    public long remainingMillis() {
        SecretRoutes routes = client.session.routes;
        return current() && routes != null ? routes.remaining(self, System.currentTimeMillis()) : 0;
    }

    public VoiceCall voice(long peer, boolean contact, VoiceCall.Listener listener) {
        VoiceCall voice = new VoiceCall(this, listener);
        client.worker.execute(() -> {
            try {
                Session session = client.session;
                if (remainingMillis() == 0 || session.self() != self) throw new IllegalStateException();
                voice.open(session.openVoice(peer, contact));
            } catch (Exception failure) {
                voice.fail();
            }
        });
        return voice;
    }

    public void call(Action action, Callback callback, Object... fields) {
        client.worker.execute(() -> {
            Session session = client.session;
            try {
                if (!current() || session.current() == null || remainingMillis() == 0 || session.self() != self) {
                    deliver(callback, null, "unauthenticated", 0);
                    return;
                }
                JSONObject result = action == Action.OPEN ? new JSONObject() : session.call(action.op, fields);
                View view = result.optBoolean("unchanged") ? null : new View(session.current(), result);
                deliver(callback, view, "", 0);
            } catch (Session.Failure failure) {
                deliver(callback, null, failure.code, failure.delay);
            } catch (Exception | LinkageError failure) {
                deliver(callback, null, "unavailable", 0);
            }
        });
    }

    private void deliver(Callback callback, View view, String error, int delay) {
        AndroidUtilities.runOnUIThread(() -> {
            if (current() && (view == null || remainingMillis() > 0)) callback.complete(view, error, delay);
            else callback.complete(null, "unauthenticated", 0);
        });
    }
}

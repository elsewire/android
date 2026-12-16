package org.telegram.tgnet.elsewire;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.elsewire.TelegramData;
import org.telegram.tgnet.TLObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.Vector;
import org.telegram.tgnet.tl.TL_account;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;

import static org.telegram.tgnet.elsewire.Session.Failure;

/** Maps only the standalone client's direct-text operations. Never serialize TL on the wire. */
final class Methods {
    private Methods() {}

    static TLObject handle(int account, Session session, TLObject request) throws Exception {
        // performLogout clears the durable session even when this delayed RPC is cancelled.
        if (request instanceof TLRPC.TL_auth_logOut) return new TLRPC.TL_auth_loggedOut();
        JSONObject snapshot = session.current();
        long self = session.self();
        if (snapshot == null || session.expired() || self != UserConfig.getInstance(account).getClientUserId()) {
            throw new Failure("unauthenticated", 0);
        }

        if (request instanceof TLRPC.TL_messages_sendMessage send) return send(session, send);
        if (request instanceof TLRPC.TL_contacts_search search) {
            TLRPC.TL_contacts_found result = new TLRPC.TL_contacts_found();
            if (search.broadcasts || search.bots || search.limit <= 0) return result;
            try {
                TLRPC.User user = lookup(session, search.q);
                result.users.add(user);
                result.results.add(peer(user.id));
            } catch (Failure failure) {
                if (!failure.code.equals("not_found") && !failure.code.equals("invalid_request")) throw failure;
            }
            return result;
        }
        if (request instanceof TLRPC.TL_contacts_resolveUsername resolve) {
            TLRPC.User user = lookup(session, resolve.username);
            TLRPC.TL_contacts_resolvedPeer result = new TLRPC.TL_contacts_resolvedPeer();
            result.peer = peer(user.id);
            result.users.add(user);
            return result;
        }
        if (request instanceof TLRPC.TL_users_getUsers users) {
            Vector<TLRPC.User> result = new Vector<>(TLRPC.User::TLdeserialize);
            ArrayList<TLRPC.User> known = TelegramData.users(snapshot);
            for (TLRPC.InputUser id : users.id) {
                long user = id instanceof TLRPC.TL_inputUserSelf ? self : id.user_id;
                for (TLRPC.User candidate : known) {
                    if (candidate.id == user) result.objects.add(candidate);
                }
            }
            return result;
        }
        if (request instanceof TLRPC.TL_users_getFullUser full) {
            long user = full.id instanceof TLRPC.TL_inputUserSelf ? self : full.id.user_id;
            TLRPC.TL_users_userFull result = TelegramData.profile(snapshot, user);
            if (result == null) throw new Failure("invalid_peer", 0);
            return result;
        }
        if (request instanceof TL_account.checkUsername check) {
            try {
                if (lookup(session, check.username).id != self) throw new Failure("username_taken", 0);
            } catch (Failure failure) {
                if (!failure.code.equals("not_found")) throw failure;
            }
            return new TLRPC.TL_boolTrue();
        }
        if (request instanceof TL_account.updateProfile || request instanceof TL_account.updateUsername) {
            JSONObject me = snapshot.getJSONObject("me");
            String name = me.getString("display_name");
            String username = me.getString("username");
            String bio = me.getString("bio");
            if (request instanceof TL_account.updateUsername change) username = change.username;
            if (request instanceof TL_account.updateProfile edit) {
                if ((edit.flags & 1) != 0) name = edit.first_name;
                if ((edit.flags & 2) != 0) name = (name + " " + edit.last_name).trim();
                if ((edit.flags & 4) != 0) bio = edit.about;
            }
            return TelegramData.user(session.call("update", "display_name", name,
                    "username", username, "bio", bio).getJSONObject("me"), true);
        }
        if (request instanceof TLRPC.TL_messages_getHistory history) {
            if (!(history.peer instanceof TLRPC.TL_inputPeerUser)) throw new Failure("invalid_peer", 0);
            return TelegramData.history(snapshot, history.peer.user_id,
                    history.offset_id, history.add_offset, history.limit);
        }
        if (request instanceof TLRPC.TL_messages_getDialogs get) {
            // Return one complete local page. No archived or pinned folders in version 1.
            if (get.folder_id != 0 || get.offset_id > 0) return new TLRPC.TL_messages_dialogs();
            return TelegramData.dialogs(account, snapshot);
        }
        if (request instanceof TLRPC.TL_messages_getPeerDialogs get) {
            Set<Long> wanted = new HashSet<>();
            for (TLRPC.InputDialogPeer input : get.peers) {
                if (input instanceof TLRPC.TL_inputDialogPeer direct) wanted.add(direct.peer.user_id);
            }
            TLRPC.messages_Dialogs dialogs = TelegramData.dialogs(account, snapshot);
            TLRPC.TL_messages_peerDialogs result = new TLRPC.TL_messages_peerDialogs();
            result.state = localState();
            Set<Long> missing = new HashSet<>(wanted);
            for (TLRPC.Dialog dialog : dialogs.dialogs) {
                missing.remove(dialog.id);
                if (wanted.contains(dialog.id)) result.dialogs.add(dialog);
            }
            // Stock history loading continues only after a peer dialog is returned.
            // A known peer with no messages has top_message zero, even on first open.
            for (TLRPC.User user : dialogs.users) {
                if (!missing.remove(user.id)) continue;
                TLRPC.TL_dialog empty = new TLRPC.TL_dialog();
                empty.id = user.id;
                empty.peer = peer(user.id);
                empty.notify_settings = new TLRPC.TL_peerNotifySettings();
                result.dialogs.add(empty);
            }
            for (TLRPC.Message message : dialogs.messages) {
                if (wanted.contains(message.dialog_id)) result.messages.add(message);
            }
            result.users.addAll(dialogs.users);
            return result;
        }
        if (request instanceof TLRPC.TL_messages_getPinnedDialogs) {
            TLRPC.TL_messages_peerDialogs result = new TLRPC.TL_messages_peerDialogs();
            result.state = localState();
            return result;
        }

        // The real inbox cursor lives in the encrypted Rust snapshot. Keep Telegram's
        // difference tracker stable while the serial poller feeds processUpdateArray.
        if (request instanceof TLRPC.TL_updates_getState) return localState();
        if (request instanceof TLRPC.TL_updates_getDifference) {
            TLRPC.TL_updates_differenceEmpty empty = new TLRPC.TL_updates_differenceEmpty();
            empty.date = now();
            return empty;
        }
        if (request instanceof TLRPC.TL_messages_readHistory) {
            // Local read bookkeeping must never send a read or a delivery receipt.
            TLRPC.TL_messages_affectedMessages result = new TLRPC.TL_messages_affectedMessages();
            result.pts = 1;
            return result;
        }
        if (request instanceof TLRPC.TL_contacts_getContacts) return new TLRPC.TL_contacts_contacts();
        if (request instanceof TLRPC.TL_messages_getDialogFilters) return new TLRPC.TL_messages_dialogFilters();
        if (request instanceof TLRPC.TL_messages_getAllDrafts) return new TLRPC.TL_updates();
        if (request instanceof TLRPC.TL_messages_getScheduledHistory) return new TLRPC.TL_messages_messages();
        if (request instanceof TL_account.getNotifySettings) return new TLRPC.TL_peerNotifySettings();
        throw new Failure("unsupported", 0);
    }

    private static TLRPC.TL_updateShortSentMessage send(Session session, TLRPC.TL_messages_sendMessage send)
            throws Exception {
        if (!(send.peer instanceof TLRPC.TL_inputPeerUser) || send.random_id == 0) {
            throw new Failure("invalid_peer", 0);
        }
        // The stock sender populates send_as with its own user ID even for plain text.
        if (send.send_as != null && !(send.send_as instanceof TLRPC.TL_inputPeerSelf)
                && (!(send.send_as instanceof TLRPC.TL_inputPeerUser) || send.send_as.user_id != session.self())) {
            throw new Failure("invalid_peer", 0);
        }
        if (send.schedule_date != 0 || send.quick_reply_shortcut != null
                || send.ephemeralReceiverBotId != 0 || send.rich_message != null || send.reply_to != null) {
            throw new Failure("unsupported", 0);
        }
        // The caller's random ID survives a process restart. The Rust client also
        // binds it to the original recipient and text, rejecting conflicting reuse.
        JSONObject queued = session.call("queue", "peer", send.peer.user_id, "text", send.message,
                "client_tag", Long.toString(send.random_id));
        String key = queued.getString("request_id");
        JSONArray messages = session.call("retry", "request_id", key).getJSONArray("messages");
        for (int i = messages.length() - 1; i >= 0; i--) {
            JSONObject m = messages.getJSONObject(i);
            if (m.getLong("sender") != session.self() || !key.equals(m.getString("request_id"))) continue;
            TLRPC.TL_updateShortSentMessage result = new TLRPC.TL_updateShortSentMessage();
            result.id = TelegramData.messageId(m.getLong("id"));
            result.date = (int) (m.getLong("accepted_at_ms") / 1000L);
            result.out = true;
            result.pts = 1;
            return result;
        }
        throw new Failure("invalid_response", 0);
    }

    private static TLRPC.User lookup(Session session, String username) throws Exception {
        JSONObject profile = session.call("lookup", "username", username.trim()).getJSONObject("found");
        return TelegramData.user(profile, profile.getLong("id") == session.self());
    }

    private static TLRPC.TL_peerUser peer(long id) {
        TLRPC.TL_peerUser result = new TLRPC.TL_peerUser();
        result.user_id = id;
        return result;
    }

    private static int now() {
        return (int) (System.currentTimeMillis() / 1000L);
    }

    private static TLRPC.TL_updates_state localState() {
        TLRPC.TL_updates_state state = new TLRPC.TL_updates_state();
        state.date = now();
        state.pts = 1;
        return state;
    }

    static TLRPC.TL_error error(Failure failure) {
        TLRPC.TL_error error = new TLRPC.TL_error();
        error.code = 400;
        switch (failure.code) {
            case "unauthenticated":
                error.code = 401;
                error.text = "AUTH_KEY_UNREGISTERED";
                break;
            case "rate_limited":
                error.code = 420;
                error.text = "FLOOD_WAIT_" + Math.max(1, failure.delay);
                break;
            case "not_found": error.text = "USERNAME_NOT_OCCUPIED"; break;
            case "username_taken": error.text = "USERNAME_OCCUPIED"; break;
            case "conflict": error.text = "RANDOM_ID_DUPLICATE"; break;
            case "invalid_peer": error.text = "PEER_ID_INVALID"; break;
            case "invalid_request": error.text = "INPUT_REQUEST_INVALID"; break;
            case "unsupported": error.text = "METHOD_INVALID"; break;
            default:
                error.code = 500;
                error.text = "INTERNAL";
        }
        return error;
    }
}

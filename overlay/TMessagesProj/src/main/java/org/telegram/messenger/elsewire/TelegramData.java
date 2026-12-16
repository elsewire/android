package org.telegram.messenger.elsewire;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.MessagesStorage;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.TLObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.elsewire.DocumentStreams;
import org.telegram.tgnet.tl.TL_update;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Maps a single Elsewire instance and authenticated account to one Telegram account slot. */
public final class TelegramData {
    private static final String DOCUMENT_TYPE = "application/x-elsewire-file";

    private TelegramData() {}

    public static boolean isAttachment(TLRPC.Message message) {
        return message != null && message.id > 0 && message.media != null && message.media.document != null
                && message.media.document.id == message.id && DOCUMENT_TYPE.equals(message.media.document.mime_type);
    }

    private static long id(JSONObject profile) {
        long id = profile == null ? 0 : profile.optLong("id");
        if (id <= 0) throw new IllegalArgumentException("Invalid profile ID");
        return id;
    }

    private static JSONObject me(JSONObject snapshot) {
        JSONObject profile = snapshot.optJSONObject("me");
        if (profile == null) throw new IllegalArgumentException("Missing authenticated profile");
        return profile;
    }

    private static JSONArray array(JSONObject snapshot, String field) {
        JSONArray values = snapshot.optJSONArray(field);
        if (values == null) throw new IllegalArgumentException("Missing " + field);
        return values;
    }

    private static TLRPC.Peer peer(long id) {
        TLRPC.TL_peerUser peer = new TLRPC.TL_peerUser();
        peer.user_id = id;
        return peer;
    }

    /** The stock message table uses positive signed int IDs. Truncation would alias older messages. */
    public static int messageId(long nativeId) {
        if (nativeId <= 0 || nativeId > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Message ID outside the supported range");
        }
        return (int) nativeId;
    }

    public static TLRPC.User user(JSONObject profile, boolean self) {
        TLRPC.TL_user result = new TLRPC.TL_user();
        result.id = id(profile);
        result.self = self;
        result.username = profile.optString("username");
        if (result.username.isEmpty()) throw new IllegalArgumentException("Missing local username");
        result.first_name = profile.optString("display_name");
        if (result.first_name.isEmpty()) result.first_name = result.username;
        result.last_name = "";
        result.phone = "";
        result.flags = TLObject.FLAG_1 | TLObject.FLAG_3;
        return result;
    }

    public static ArrayList<TLRPC.User> users(JSONObject snapshot) {
        ArrayList<TLRPC.User> result = new ArrayList<>();
        JSONObject self = me(snapshot);
        result.add(user(self, true));
        JSONArray peers = array(snapshot, "peers");
        for (int i = 0; i < peers.length(); i++) {
            JSONObject profile = peers.optJSONObject(i);
            if (profile == null || !self.optString("instance").equals(profile.optString("instance"))) {
                throw new IllegalArgumentException("Mismatched profile instance");
            }
            if (id(profile) != id(self)) result.add(user(profile, false));
        }
        return result;
    }

    /** Returns null for a user absent from this account's snapshot. */
    public static TLRPC.TL_users_userFull profile(JSONObject snapshot, long peer) {
        JSONObject profile = me(snapshot);
        boolean self = id(profile) == peer;
        if (!self) {
            JSONArray peers = array(snapshot, "peers");
            int i = 0;
            while (i < peers.length() && id(peers.optJSONObject(i)) != peer) i++;
            if (i == peers.length()) return null;
            profile = peers.optJSONObject(i);
            if (!me(snapshot).optString("instance").equals(profile.optString("instance"))) return null;
        }
        TLRPC.TL_users_userFull result = new TLRPC.TL_users_userFull();
        TLRPC.TL_userFull full = new TLRPC.TL_userFull();
        full.id = peer;
        full.about = profile.optString("bio");
        if (!full.about.isEmpty()) full.flags |= TLObject.FLAG_1;
        full.settings = new TLRPC.TL_peerSettings();
        full.notify_settings = new TLRPC.TL_peerNotifySettings();
        result.users.add(user(profile, self));
        result.full_user = full;
        return result;
    }

    /** Only accepted messages belong here. SendMessagesHelper owns local pending and failed IDs. */
    public static TLRPC.Message message(JSONObject json, long self) {
        long sender = json.optLong("sender");
        long recipient = json.optLong("recipient");
        if (sender <= 0 || recipient <= 0 || sender == recipient || (sender != self && recipient != self)) {
            throw new IllegalArgumentException("Message outside authenticated account");
        }
        TLRPC.TL_message result = new TLRPC.TL_message();
        result.id = messageId(json.optLong("id"));
        result.date = (int) (json.optLong("accepted_at_ms") / 1000L);
        result.out = sender == self;
        result.from_id = peer(sender);
        result.peer_id = peer(recipient);
        result.dialog_id = result.out ? recipient : sender;
        result.flags = TLRPC.MESSAGE_FLAG_HAS_FROM_ID;
        result.message = json.optString("text");
        JSONObject attachment = json.optJSONObject("attachment");
        if (attachment == null) {
            result.media = new TLRPC.TL_messageMediaEmpty();
        } else {
            // The chat should render a stock file cell for every format, including images and
            // audio. Only the authenticated download path is allowed to fetch these bytes.
            TLRPC.TL_document document = new TLRPC.TL_document();
            document.id = result.id;
            document.date = result.date;
            document.size = attachment.optLong("size");
            document.mime_type = DOCUMENT_TYPE;
            document.file_reference = new byte[0];
            TLRPC.TL_documentAttributeFilename name = new TLRPC.TL_documentAttributeFilename();
            name.file_name = DocumentStreams.displayName(attachment.optString("filename"));
            document.attributes.add(name);
            result.media = new TLRPC.TL_messageMediaDocument();
            result.media.flags = TLObject.FLAG_0;
            result.media.document = document;
            result.flags |= TLRPC.MESSAGE_FLAG_HAS_MEDIA;
        }
        // Elsewire receipts confirm device delivery. Only the local read cursor can mark a chat read.
        result.unread = true;
        return result;
    }

    private static ArrayList<TLRPC.Message> accepted(JSONObject snapshot, long peer, Set<Integer> known) {
        long self = id(me(snapshot));
        ArrayList<TLRPC.Message> rows = new ArrayList<>();
        JSONArray messages = array(snapshot, "messages");
        for (int i = 0; i < messages.length(); i++) {
            JSONObject json = messages.optJSONObject(i);
            if (json == null) throw new IllegalArgumentException("Missing message");
            long nativeId = json.optLong("id");
            if (nativeId == 0) continue;
            if (peer != 0 && json.optLong("sender") != peer && json.optLong("recipient") != peer) continue;
            if (known != null && !known.add(messageId(nativeId))) continue;
            rows.add(message(json, self));
        }
        rows.sort((a, b) -> Integer.compare(b.id, a.id));
        return rows;
    }

    public static TLRPC.messages_Dialogs dialogs(JSONObject snapshot) {
        return dialogs(-1, snapshot);
    }

    public static TLRPC.messages_Dialogs dialogs(int account, JSONObject snapshot) {
        TLRPC.TL_messages_dialogs result = new TLRPC.TL_messages_dialogs();
        result.users.addAll(users(snapshot));
        Map<Long, TLRPC.Dialog> byPeer = new HashMap<>();
        for (TLRPC.Message row : accepted(snapshot, 0, null)) {
            TLRPC.Dialog dialog = byPeer.get(row.dialog_id);
            if (dialog == null) {
                dialog = new TLRPC.TL_dialog();
                dialog.id = row.dialog_id;
                dialog.peer = peer(row.dialog_id);
                dialog.top_message = row.id;
                dialog.last_message_date = row.date;
                dialog.notify_settings = new TLRPC.TL_peerNotifySettings();
                if (account >= 0) {
                    Integer seen = MessagesController.getInstance(account).dialogs_read_inbox_max.get(row.dialog_id);
                    if (seen != null) dialog.read_inbox_max_id = seen;
                }
                byPeer.put(dialog.id, dialog);
                result.dialogs.add(dialog);
                result.messages.add(row);
            }
            if (!row.out && row.id > dialog.read_inbox_max_id) dialog.unread_count++;
        }
        result.count = result.dialogs.size();
        return result;
    }

    public static TLRPC.messages_Messages history(JSONObject snapshot, long peer, int offsetId, int limit) {
        return history(snapshot, peer, offsetId, 0, limit);
    }

    /** Telegram offsets are exclusive, newest first. A negative addOffset requests newer rows. */
    public static TLRPC.messages_Messages history(JSONObject snapshot, long peer, int offsetId,
                                                   int addOffset, int limit) {
        long self = id(me(snapshot));
        ArrayList<TLRPC.Message> rows = peer > 0 && peer != self
                ? accepted(snapshot, peer, null) : new ArrayList<>();
        int anchor = 0;
        if (offsetId > 0) {
            while (anchor < rows.size() && rows.get(anchor).id >= offsetId) anchor++;
        }
        int start = (int) Math.max(0L, Math.min(rows.size(), (long) anchor + addOffset));
        int end = (int) Math.min(rows.size(), (long) start + Math.max(0, limit));
        TLRPC.messages_Messages result = start == 0 && end == rows.size()
                ? new TLRPC.TL_messages_messages() : new TLRPC.TL_messages_messagesSlice();
        result.count = rows.size();
        result.messages.addAll(rows.subList(start, end));
        result.users.addAll(users(snapshot));
        return result;
    }

    /** Import a successful session on the main thread after durable native state has been written. */
    public static void signedIn(int account, JSONObject snapshot) {
        TLRPC.messages_Dialogs dialogs = dialogs(account, snapshot);
        ArrayList<TLRPC.User> profiles = dialogs.users;
        TLRPC.User self = profiles.get(0);
        UserConfig config = UserConfig.getInstance(account);
        if (config.isClientActivated() && config.getClientUserId() != self.id) {
            throw new IllegalStateException("Account slot already in use");
        }
        config.syncContacts = false;
        config.setCurrentUser(self);
        config.saveConfig(true);
        MessagesStorage.getInstance(account).putUsersAndChats(profiles, null, true, true);
        MessagesController controller = MessagesController.getInstance(account);
        controller.putUsers(profiles, false);
        if (!dialogs.dialogs.isEmpty()) {
            controller.processLoadedDialogs(dialogs, null, null, 0, 0, dialogs.count,
                    0, false, false, false);
        }
    }

    /** Apply newly accepted messages once, skipping delivery updates to existing server IDs. */
    public static void synced(int account, JSONObject before, JSONObject after) {
        long self = id(me(after));
        if (before == null || before.optJSONObject("me") == null || id(me(before)) != self
                || !me(before).optString("instance").equals(me(after).optString("instance"))) {
            return;
        }
        Set<Integer> known = new HashSet<>();
        JSONArray previous = array(before, "messages");
        for (int i = 0; i < previous.length(); i++) {
            long id = previous.optJSONObject(i).optLong("id");
            if (id != 0) known.add(messageId(id));
        }
        ArrayList<TLRPC.Update> updates = new ArrayList<>();
        ArrayList<TLRPC.Message> current = accepted(after, 0, known);
        for (int i = current.size() - 1; i >= 0; i--) {
            TL_update.TL_updateNewMessage update = new TL_update.TL_updateNewMessage();
            update.message = current.get(i);
            updates.add(update);
        }
        if (updates.isEmpty()) return;
        ArrayList<TLRPC.User> profiles = users(after);
        int date = current.get(0).date;
        Utilities.stageQueue.postRunnable(() -> {
            if (UserConfig.getInstance(account).getClientUserId() != self) return;
            MessagesStorage.getInstance(account).putUsersAndChats(profiles, null, true, true);
            MessagesController.getInstance(account).processUpdateArray(updates, profiles, null, false, date);
        });
    }
}

package org.telegram.ui;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.text.InputType;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FlagSecureReason;
import org.telegram.messenger.R;
import org.telegram.tgnet.elsewire.PollSchedule;
import org.telegram.tgnet.elsewire.SecretChats;
import org.telegram.tgnet.elsewire.SecretChats.Action;
import org.telegram.tgnet.elsewire.VoiceCall;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.EditTextBoldCursor;
import org.telegram.ui.Components.LayoutHelper;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;
import static org.telegram.ui.Components.LayoutHelper.MATCH_PARENT;
import static org.telegram.ui.Components.LayoutHelper.WRAP_CONTENT;

/** A separate foreground-only surface. Secret text must never enter a cloud composer or draft. */
public final class ElsewireSecretsActivity extends BaseFragment {
    private enum Page { LIST, PAIR, CHAT }

    private final SecretChats chats;
    private final ElsewireRooms.Requests requests = new ElsewireRooms.Requests();
    private final PollSchedule cadence = new PollSchedule();
    private final Runnable poll = () -> call(Action.POLL);
    private final Runnable deadline = this::checkSession;
    private SecretChats.View data;
    private Page page = Page.LIST;
    private long peer;
    private int visible = 50;
    private boolean active;
    private FlagSecureReason secure;
    private ScrollView scroll;
    private LinearLayout body, footer, voiceBar;
    private static final int MICROPHONE = 7061;
    private final Runnable permissionTimeout = this::finishPermission;
    private VoiceCall voice;
    private String phase = "";
    private boolean contact, muted, direct;
    private boolean waiting, answeredPermission, granted;
    private String requestedPhase;
    private TextView status;
    private EditTextBoldCursor username, card, input;
    private String nameDraft = "", cardDraft = "", draft = "";

    public ElsewireSecretsActivity(int account, long target) {
        setCurrentAccount(account);
        chats = new SecretChats(account);
        peer = target;
    }

    @Override public View createView(Context context) {
        actionBar.setTitle(getString(R.string.ElsewireSecrets));
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override public void onItemClick(int id) {
                if (id == -1 && onBackPressed(true)) finishFragment();
            }
        });
        LinearLayout root = new LinearLayout(context);
        fragmentView = root;
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(getThemedColor(Theme.key_windowBackgroundWhite));
        root.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        root.setSaveFromParentEnabled(false);
        status = label(root, "", 14, Theme.key_text_RedBold);
        status.setVisibility(View.GONE);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        voiceBar = new LinearLayout(context);
        voiceBar.setVisibility(View.GONE);
        root.addView(voiceBar, LayoutHelper.createLinear(MATCH_PARENT, WRAP_CONTENT));
        scroll = new ScrollView(context);
        body = new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(0, dp(4), 0, dp(16));
        scroll.addView(body);
        root.addView(scroll, LayoutHelper.createLinear(MATCH_PARENT, 0, 1f));
        footer = new LinearLayout(context);
        footer.setGravity(Gravity.CENTER_VERTICAL);
        root.addView(footer, LayoutHelper.createLinear(MATCH_PARENT, WRAP_CONTENT));
        return root;
    }

    private TextView label(LinearLayout parent, String text, int size, int color) {
        TextView view = new TextView(parent.getContext());
        view.setTextSize(size);
        view.setTextColor(getThemedColor(color));
        view.setPadding(dp(16), dp(8), dp(16), dp(8));
        view.setText(text);
        view.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        parent.addView(view, LayoutHelper.createLinear(parent == footer ? WRAP_CONTENT : MATCH_PARENT, WRAP_CONTENT));
        return view;
    }

    private void button(LinearLayout parent, String text, Runnable task) {
        TextView view = label(parent, text, 16, Theme.key_windowBackgroundWhiteBlueText4);
        view.setTypeface(AndroidUtilities.bold());
        view.setMinimumHeight(dp(48));
        view.setBackground(Theme.createSelectorDrawable(getThemedColor(Theme.key_listSelector), Theme.RIPPLE_MASK_ALL));
        view.setOnClickListener(v -> {
            if (active && !requests.busy() && (data == null || checkSession())) task.run();
        });
    }

    private EditTextBoldCursor editor(LinearLayout parent, int hint, String text, int lines) {
        EditTextBoldCursor field = new EditTextBoldCursor(parent.getContext());
        field.setSaveEnabled(false);
        field.setTextColor(getThemedColor(Theme.key_windowBackgroundWhiteBlackText));
        field.setHintTextColor(getThemedColor(Theme.key_windowBackgroundWhiteGrayText));
        field.setCursorColor(getThemedColor(Theme.key_windowBackgroundWhiteInputFieldActivated));
        field.setPadding(dp(16), dp(12), dp(8), dp(12));
        field.setBackground(null);
        field.setTextSize(17);
        field.setHint(getString(hint));
        field.setContentDescription(getString(hint));
        field.setSingleLine(lines == 1);
        field.setMaxLines(lines);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                | (lines == 1 ? 0 : InputType.TYPE_TEXT_FLAG_MULTI_LINE));
        field.setImeOptions(EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        field.setText(text);
        field.setSelection(text.length());
        parent.addView(field, parent == footer ? LayoutHelper.createLinear(0, WRAP_CONTENT, 1f)
                : LayoutHelper.createLinear(MATCH_PARENT, WRAP_CONTENT));
        return field;
    }

    private void notice(int resource) {
        status.setVisibility(resource == 0 ? View.GONE : View.VISIBLE);
        status.setText(resource == 0 ? "" : getString(resource));
    }

    private String name(long id) {
        String value = data.usernames.get(id);
        return (value == null ? "" : "@" + value + " · ") + "#" + id;
    }

    private boolean paired() {
        JSONArray peers = data.secret.optJSONArray("peers");
        for (int i = 0; i < peers.length(); i++) {
            if (peers.optLong(i) == peer) return true;
        }
        return false;
    }

    private void render() {
        clearContent();
        scroll.scrollTo(0, 0);
        actionBar.setTitle(getString(R.string.ElsewireSecrets));
        actionBar.setSubtitle(null);
        if (page == Page.CHAT) {
            actionBar.setTitle(name(peer));
            actionBar.setSubtitle(getString(R.string.ElsewireEncrypted));
            input = editor(footer, R.string.Message, draft, 4);
            button(footer, getString(R.string.Send), this::send);
            startVoice(false);
            history(true);
        } else if (page == Page.PAIR) {
            actionBar.setTitle(getString(R.string.NewSecretChat));
            label(body, getString(R.string.ElsewireExchange), 15, Theme.key_windowBackgroundWhiteGrayText);
            String local = data.secret.optString("card");
            if (local.isEmpty()) {
                button(body, getString(R.string.Retry), () -> call(Action.INIT));
                return;
            }
            button(body, getString(R.string.ElsewireCopyCard), () ->
                    notice(AndroidUtilities.addToClipboard(local) ? R.string.TextCopied : R.string.ElsewireCopyFailed));
            label(body, local, 13, Theme.key_windowBackgroundWhiteGrayText);
            if (peer != 0) label(body, name(peer), 16, Theme.key_windowBackgroundWhiteBlackText);
            username = editor(body, R.string.Username, nameDraft, 1);
            card = editor(body, R.string.ElsewirePeerCard, cardDraft, 4);
            button(body, getString(R.string.ElsewireCheckCard), this::lookup);
        } else {
            label(body, getString(R.string.ElsewireDevicePrivacy), 15, Theme.key_windowBackgroundWhiteGrayText);
            button(body, getString(R.string.NewSecretChat), () -> startPairing(0));
            boolean enabled = data.secret.optBoolean("enabled");
            button(body, getString(enabled ? R.string.ElsewireDefaultSecret : R.string.ElsewireDefaultCloud),
                    () -> call(Action.PREFERENCE, "enabled", !enabled));
            label(body, getString(R.string.ElsewireDefaultHelp), 14, Theme.key_windowBackgroundWhiteGrayText);
            JSONArray peers = data.secret.optJSONArray("peers");
            for (int i = 0; i < peers.length(); i++) {
                long id = peers.optLong(i);
                button(body, name(id), () -> open(id));
            }
        }
    }

    private void stopVoice() {
        AndroidUtilities.cancelRunOnUIThread(permissionTimeout);
        if (voice != null) voice.close();
        voice = null;
        phase = "";
        contact = muted = direct = waiting = answeredPermission = granted = false;
        if (voiceBar != null) {
            voiceBar.removeAllViews();
            voiceBar.setVisibility(View.GONE);
        }
    }

    private void startVoice(boolean allowDirect) {
        stopVoice();
        if (!active || page != Page.CHAT || data == null || !paired() || !checkSession()) return;
        contact = allowDirect;
        voice = chats.voice(peer, contact, (source, state, p2p) -> {
            if (source != voice) return;
            if (!phase.equals(state)) {
                muted = false;
                if (waiting) requestedPhase = null;
            }
            phase = state;
            direct = p2p;
            if (active) showVoice();
        });
    }

    private void control(int resource, Runnable task) {
        TextView view = label(voiceBar, getString(resource), 15, Theme.key_windowBackgroundWhiteBlueText4);
        view.setLayoutParams(LayoutHelper.createLinear(0, WRAP_CONTENT, 1f));
        view.setGravity(Gravity.CENTER);
        view.setMinimumHeight(dp(48));
        view.setPadding(dp(4), dp(4), dp(4), dp(4));
        view.setTypeface(AndroidUtilities.bold());
        view.setBackground(Theme.createSelectorDrawable(getThemedColor(Theme.key_listSelector), Theme.RIPPLE_MASK_ALL));
        view.setOnClickListener(v -> {
            if (active && voice != null && !waiting && checkSession()) task.run();
        });
    }

    private void showVoice() {
        voiceBar.removeAllViews();
        voiceBar.setVisibility(View.VISIBLE);
        actionBar.setSubtitle(getString(switch (phase) {
            case "connected" -> direct ? R.string.ElsewireVoiceDirect : R.string.ElsewireVoiceRelay;
            case "ringing" -> R.string.ElsewireVoiceIncoming;
            case "dialing" -> R.string.ElsewireVoiceCalling;
            default -> R.string.ElsewireEncrypted;
        }));
        switch (phase) {
            case "idle" -> {
                control(R.string.ElsewireVoiceCall, () -> requestVoice(false));
                control(contact ? R.string.ElsewireVoiceRemove : R.string.ElsewireVoiceAdd, this::toggleContact);
            }
            case "dialing" -> control(R.string.ElsewireVoiceHangup, voice::hangup);
            case "ringing" -> {
                control(R.string.ElsewireVoiceAnswer, () -> requestVoice(true));
                control(R.string.ElsewireVoiceDecline, voice::hangup);
            }
            case "connected" -> {
                control(muted ? R.string.ElsewireVoiceUnmute : R.string.ElsewireVoiceMute, () -> {
                    muted = !muted;
                    voice.mute(muted);
                    showVoice();
                });
                control(R.string.ElsewireVoiceHangup, voice::hangup);
            }
            case "closed" -> control(R.string.ElsewireVoiceRetry, () -> startVoice(false));
        }
    }

    private void toggleContact() {
        if (contact) {
            startVoice(false);
            return;
        }
        VoiceCall current = voice;
        showDialog(new AlertDialog.Builder(getParentActivity())
                .setTitle(getString(R.string.ElsewireVoiceAdd))
                .setMessage(name(peer) + "\n\n" + getString(R.string.ElsewireVoiceWarning))
                .setPositiveButton(getString(R.string.ElsewireVoiceAdd), (dialog, which) -> {
                    if (current == voice && "idle".equals(phase)) startVoice(true);
                })
                .setNegativeButton(getString(R.string.Cancel), null).create());
    }

    private void requestVoice(boolean answer) {
        if (requests.busy()) return;
        if (getParentActivity().checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            voice.respond(answer);
            return;
        }
        waiting = true;
        answeredPermission = false;
        requestedPhase = phase;
        AndroidUtilities.runOnUIThread(permissionTimeout, 30_000L);
        try {
            getParentActivity().requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, MICROPHONE);
        } catch (RuntimeException failure) {
            finishPermission();
        }
    }

    @Override public void onRequestPermissionsResultFragment(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResultFragment(code, permissions, results);
        if (code != MICROPHONE || !waiting) return;
        answeredPermission = true;
        granted = permissions != null && permissions.length == 1 && Manifest.permission.RECORD_AUDIO.equals(permissions[0])
                && results != null && results.length == 1 && results[0] == PackageManager.PERMISSION_GRANTED;
        if (active) finishPermission();
    }

    private void finishPermission() {
        if (!waiting) return;
        waiting = false;
        AndroidUtilities.cancelRunOnUIThread(permissionTimeout);
        if (!active) {
            discard();
            return;
        }
        if (!granted) notice(R.string.ElsewireVoiceDenied);
        else if (checkSession() && phase.equals(requestedPhase)) voice.respond("ringing".equals(phase));
        granted = false;
    }

    private void history(boolean reset) {
        boolean follow = reset || body.getHeight() - scroll.getScrollY() <= scroll.getHeight() + dp(48);
        body.removeAllViews();
        JSONArray rows = data.secret.optJSONArray("messages");
        int start = rows.length();
        for (int count = 0; start > 0; ) {
            JSONObject row = rows.optJSONObject(start - 1);
            if (row.optLong("peer") == peer && ++count > visible) break;
            start--;
        }
        if (start > 0) {
            button(body, getString(R.string.ElsewireEarlier), () -> {
                visible += 50;
                history(false);
            });
        }
        for (int i = start; i < rows.length(); ++i) {
            JSONObject row = rows.optJSONObject(i);
            if (row.optLong("peer") != peer) continue;
            boolean outgoing = row.optBoolean("outgoing");
            boolean pending = outgoing && "pending".equals(row.optString("status"));
            String author = outgoing ? getString(R.string.FromYou) : name(peer);
            if (pending) author += " · " + getString(R.string.ElsewireSecretPending);
            else if (outgoing && "accepted".equals(row.optString("status"))) {
                author += " · " + getString(R.string.ElsewireSecretAccepted);
            }
            label(body, author, 14, Theme.key_windowBackgroundWhiteGrayText);
            label(body, row.optString("text"), 17, Theme.key_windowBackgroundWhiteBlackText);
            if (pending) button(body, getString(R.string.Retry), () ->
                    call(Action.RETRY, "request_id", row.optString("request_id")));
        }
        if (body.getChildCount() == 0) {
            label(body, getString(R.string.NoMessages), 16, Theme.key_windowBackgroundWhiteGrayText);
        }
        if (follow) scroll.post(() -> scroll.scrollTo(0, body.getHeight()));
    }

    private void startPairing(long target) {
        peer = target;
        page = Page.PAIR;
        nameDraft = data.usernames.getOrDefault(target, "");
        notice(0);
        render();
        if (data.secret.optString("card").isEmpty()) call(Action.INIT);
    }

    private String enteredName() {
        String text = username.getText().toString().trim();
        return text.startsWith("@") ? text.substring(1) : text;
    }

    private void lookup() {
        String text = enteredName();
        String other = card.getText().toString().trim();
        if (text.isEmpty() || other.isEmpty() || other.equals(data.secret.optString("card"))) {
            notice(R.string.ElsewireInvalidFields);
            return;
        }
        call(Action.LOOKUP, "username", text);
    }

    private void confirm(JSONObject found) {
        long id = found == null ? 0 : found.optLong("id");
        if (found == null || !ElsewireSecrets.matches(chats.self, peer, id, enteredName(), found.optString("username"))) {
            notice(R.string.ElsewireMissingUser);
            return;
        }
        String other = card.getText().toString().trim();
        String identity = "@" + found.optString("username") + " · #" + id;
        showDialog(new AlertDialog.Builder(getParentActivity())
                .setTitle(getString(R.string.ElsewireCheckCard))
                .setMessage(identity + "\n\n" + getString(R.string.ElsewireConfirmCard) + "\n\n" + other)
                .setPositiveButton(getString(R.string.ElsewirePair), (dialog, which) -> {
                    peer = id;
                    call(Action.PAIR, "peer", id, "card", other);
                })
                .setNegativeButton(getString(R.string.Cancel), null).create());
    }

    private void send() {
        String text = input.getText().toString();
        if (!ElsewireSecrets.validText(text)) {
            notice(R.string.ElsewireTextLimit);
            return;
        }
        call(Action.QUEUE, "peer", peer, "text", text);
    }

    private void open(long id) {
        peer = id;
        page = Page.CHAT;
        cardDraft = nameDraft = draft = "";
        visible = 50;
        render();
        cadence.reset();
        call(Action.POLL);
    }

    private void call(Action action, Object... fields) {
        if (!active) return;
        long ticket = requests.begin(action != Action.POLL);
        if (ticket == 0) return;
        AndroidUtilities.cancelRunOnUIThread(poll);
        if (action != Action.POLL) notice(0);
        if (action == Action.QUEUE) input.setEnabled(false);
        if (action == Action.LOOKUP || action == Action.PAIR) {
            username.setEnabled(false);
            card.setEnabled(false);
        }
        chats.call(action, (result, error, delay) -> {
            if (!active || !requests.complete(ticket)) return;
            if ((data != null || result != null) && !checkSession()) return;
            if (input != null) input.setEnabled(true);
            if (username != null) {
                username.setEnabled(true);
                card.setEnabled(true);
            }
            if (!error.isEmpty()) {
                if ("unauthenticated".equals(error) || !chats.current()) {
                    discard();
                    notice(R.string.ElsewireAccountError);
                    return;
                }
                notice(switch (error) {
                    case "not_found" -> R.string.ElsewireMissingUser;
                    case "rate_limited" -> R.string.ElsewireRateLimited;
                    case "quota_exceeded" -> R.string.ElsewireQuotaExceeded;
                    case "conflict", "invalid_state", "invalid_request", "forbidden" ->
                            action == Action.PAIR ? R.string.ElsewireBadCard : R.string.ElsewireInvalidFields;
                    default -> R.string.ElsewireConnectionError;
                });
                if (action == Action.OPEN) button(body, getString(R.string.Retry), () -> call(Action.OPEN));
                else if (page == Page.CHAT) schedule(cadence.failure(delay));
                return;
            }
            if (result != null) data = result;
            if (action == Action.OPEN || action == Action.PAIR) {
                if (peer != 0 && paired()) {
                    if (page == Page.PAIR) draft = "";
                    page = Page.CHAT;
                    cardDraft = nameDraft = "";
                    render();
                    call(Action.POLL);
                } else if (peer != 0 && page != Page.PAIR) {
                    startPairing(peer);
                } else {
                    render();
                }
            } else if (action == Action.LOOKUP) {
                confirm(result.found);
            } else if (action == Action.INIT || action == Action.PREFERENCE) {
                render();
            } else if (action == Action.QUEUE) {
                // Session.call committed the pending row before this callback. Retry only its UUID.
                draft = "";
                input.setText("");
                history(true);
                call(Action.RETRY, "request_id", result.requestId);
            } else {
                notice(0);
                if (result != null) history(false);
                schedule(cadence.success(result == null, result != null && result.more));
            }
        }, fields);
    }

    // Pairing and the list can stay on screen without a poll. Recheck even if a request stalls.
    private boolean checkSession() {
        AndroidUtilities.cancelRunOnUIThread(deadline);
        long remaining = chats.remainingMillis();
        if (remaining == 0) {
            discard();
            nameDraft = cardDraft = draft = "";
            notice(R.string.ElsewireAccountError);
            return false;
        }
        AndroidUtilities.runOnUIThread(deadline, Math.min(remaining, 30_000L));
        return true;
    }

    private void schedule(int seconds) {
        AndroidUtilities.runOnUIThread(poll, seconds * 1000L);
    }

    @Override public boolean isSwipeBackEnabled(MotionEvent event) {
        return page == Page.LIST && !requests.busy();
    }

    @Override public boolean onBackPressed(boolean invoked) {
        if (requests.busy()) return false;
        if (page == Page.LIST || !active || data == null) return true;
        if (invoked) {
            AndroidUtilities.cancelRunOnUIThread(poll);
            requests.invalidate();
            dismissCurrentDialog();
            AndroidUtilities.hideKeyboard(body);
            nameDraft = cardDraft = draft = "";
            peer = 0;
            page = Page.LIST;
            notice(0);
            render();
        }
        return false;
    }

    @Override public void onResume() {
        super.onResume();
        if (!chats.current()) {
            discard();
            notice(R.string.ElsewireAccountError);
            return;
        }
        active = true;
        if (waiting) {
            if (!checkSession()) return;
            showVoice();
            if (answeredPermission) finishPermission();
            schedule(1);
            return;
        }
        secure = new FlagSecureReason(getParentActivity().getWindow(), () -> true);
        secure.attach();
        AndroidUtilities.requestAdjustResize(getParentActivity(), classGuid);
        cadence.reset();
        call(Action.OPEN);
    }

    private void clearContent() {
        stopVoice();
        input = username = card = null;
        if (body != null) {
            body.removeAllViews();
            footer.removeAllViews();
        }
    }

    private void discard() {
        active = false;
        AndroidUtilities.cancelRunOnUIThread(deadline);
        requests.invalidate();
        AndroidUtilities.cancelRunOnUIThread(poll);
        dismissCurrentDialog();
        data = null;
        clearContent();
        if (actionBar != null) {
            actionBar.setTitle(getString(R.string.ElsewireSecrets));
            actionBar.setSubtitle(null);
        }
        if (secure != null) secure.detach();
    }

    @Override public void onPause() {
        // Android can pause the activity for its own dialog. No call is authorized yet.
        if (waiting && ("idle".equals(phase) || "ringing".equals(phase))) {
            active = false;
            AndroidUtilities.cancelRunOnUIThread(poll);
            requests.invalidate();
            super.onPause();
            return;
        }
        // A queue operation may already have committed even if the UI callback has not run.
        if (input != null) draft = input.isEnabled() ? input.getText().toString() : "";
        if (username != null) {
            nameDraft = username.getText().toString();
            cardDraft = card.getText().toString();
        }
        discard();
        if (status != null) notice(0);
        AndroidUtilities.removeAdjustResize(getParentActivity(), classGuid);
        super.onPause();
    }

    @Override public void onFragmentDestroy() {
        discard();
        nameDraft = cardDraft = draft = "";
        super.onFragmentDestroy();
    }
}

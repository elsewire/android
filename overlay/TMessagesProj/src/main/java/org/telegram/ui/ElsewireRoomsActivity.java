package org.telegram.ui;

import android.content.Context;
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
import org.telegram.messenger.R;
import org.telegram.tgnet.elsewire.ElsewireRpc.Rooms;
import org.telegram.tgnet.elsewire.ElsewireRpc.Rooms.Action;
import org.telegram.tgnet.elsewire.PollSchedule;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.EditTextBoldCursor;
import org.telegram.ui.Components.LayoutHelper;

import java.text.DateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.Iterator;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;
import static org.telegram.ui.Components.LayoutHelper.MATCH_PARENT;
import static org.telegram.ui.Components.LayoutHelper.WRAP_CONTENT;

/** A foreground-only view of the latest server-authorized room snapshot. */
public final class ElsewireRoomsActivity extends BaseFragment {
    private enum Page { LIST, CREATE, POSTS, MEMBERS, ADD }

    private final Rooms rooms;
    private final ElsewireRooms.Requests requests = new ElsewireRooms.Requests();
    private final ElsewireRooms.Submission submission = new ElsewireRooms.Submission();
    private final PollSchedule cadence = new PollSchedule();
    private final Runnable poll = this::refresh;
    private Page page = Page.LIST;
    private String kind;
    private long roomId;
    private JSONObject detail;
    private JSONArray list;
    private boolean active;
    private boolean refreshNotice;
    private String draft = "";
    private ScrollView scroll;
    private LinearLayout header, body, footer;
    private EditTextBoldCursor input;
    private TextView status;

    public ElsewireRoomsActivity(int account, String createKind) {
        setCurrentAccount(account);
        rooms = new Rooms(account);
        if (createKind != null) {
            page = Page.CREATE;
            kind = createKind;
        }
    }

    @Override public View createView(Context context) {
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
        header = new LinearLayout(context);
        root.addView(header, LayoutHelper.createLinear(MATCH_PARENT, WRAP_CONTENT));
        status = label(root, "", 14, Theme.key_text_RedBold);
        status.setVisibility(View.GONE);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        scroll = new ScrollView(context);
        body = new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(0, dp(4), 0, dp(16));
        scroll.addView(body);
        root.addView(scroll, LayoutHelper.createLinear(MATCH_PARENT, 0, 1f));
        footer = new LinearLayout(context);
        footer.setGravity(Gravity.CENTER_VERTICAL);
        root.addView(footer, LayoutHelper.createLinear(MATCH_PARENT, WRAP_CONTENT));
        render(true);
        return root;
    }

    private TextView label(LinearLayout parent, String text, int size, int color) {
        TextView view = new TextView(parent.getContext());
        view.setTextSize(size);
        view.setTextColor(getThemedColor(color));
        view.setPadding(dp(16), dp(8), dp(16), dp(8));
        view.setText(text);
        view.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        parent.addView(view, parent.getOrientation() == LinearLayout.VERTICAL
                ? LayoutHelper.createLinear(MATCH_PARENT, WRAP_CONTENT)
                : LayoutHelper.createLinear(0, WRAP_CONTENT, 1f));
        return view;
    }

    private void action(LinearLayout parent, int resource, Runnable task) {
        TextView button = label(parent, getString(resource), 15,
                resource == R.string.Delete || resource == R.string.ElsewireRemove
                        || resource == R.string.LeaveMega || resource == R.string.LeaveChannel
                        ? Theme.key_text_RedBold : Theme.key_windowBackgroundWhiteBlueText4);
        button.setGravity(Gravity.CENTER);
        button.setTypeface(AndroidUtilities.bold());
        if (parent == footer) button.setLayoutParams(LayoutHelper.createLinear(WRAP_CONTENT, WRAP_CONTENT));
        clickable(button, task);
    }

    private void clickable(View view, Runnable task) {
        view.setMinimumHeight(dp(48));
        view.setBackground(Theme.createSelectorDrawable(getThemedColor(Theme.key_listSelector), Theme.RIPPLE_MASK_ALL));
        view.setOnClickListener(v -> {
            if (active && !requests.busy() && rooms.current()) task.run();
        });
    }

    private void editor(int hint, int submit, Runnable task) {
        input = new EditTextBoldCursor(footer.getContext());
        input.setSaveEnabled(false);
        input.setTextColor(getThemedColor(Theme.key_windowBackgroundWhiteBlackText));
        input.setHintTextColor(getThemedColor(Theme.key_windowBackgroundWhiteGrayText));
        input.setCursorColor(getThemedColor(Theme.key_windowBackgroundWhiteInputFieldActivated));
        input.setPadding(dp(16), dp(12), dp(8), dp(12));
        input.setBackground(null);
        input.setTextSize(17);
        input.setHint(getString(hint));
        input.setContentDescription(getString(hint));
        input.setSingleLine(page != Page.POSTS);
        input.setMaxLines(page == Page.POSTS ? 4 : 1);
        input.setInputType(InputType.TYPE_CLASS_TEXT | (page == Page.POSTS
                ? InputType.TYPE_TEXT_FLAG_MULTI_LINE : InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS));
        input.setImeOptions(EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        input.setText(draft);
        input.setSelection(draft.length());
        footer.addView(input, LayoutHelper.createLinear(0, WRAP_CONTENT, 1f));
        action(footer, submit, task);
    }

    private String value() {
        return input == null ? draft : input.getText().toString();
    }

    private void submit() {
        String text = page == Page.POSTS ? value() : value().trim();
        if (text.trim().isEmpty() || text.indexOf('\0') >= 0) {
            message(R.string.ElsewireInvalidFields);
        } else if (page == Page.CREATE) {
            call(Action.CREATE, "kind", kind, "title", text, "request_id", submission.key(text));
        } else if (page == Page.ADD) {
            call(Action.LOOKUP, "username", text.startsWith("@") ? text.substring(1) : text);
        } else {
            call(Action.POST, "room_id", roomId, "text", text, "request_id", submission.key(text));
        }
    }

    private int roleName(String role) {
        return switch (role) {
            case "owner" -> R.string.ElsewireOwner;
            case "admin" -> R.string.ChannelAdmin;
            default -> R.string.ElsewireMember;
        };
    }

    private String description(JSONObject room) {
        return getString("group".equals(room.optString("kind")) ? R.string.ElsewireGroup : R.string.ElsewireChannel)
                + " · " + getString(roleName(room.optString("role")));
    }

    private void render(boolean reset) {
        boolean follow = reset || body.getHeight() - scroll.getScrollY() <= scroll.getHeight() + dp(48);
        body.removeAllViews();
        if (reset) {
            header.removeAllViews();
            footer.removeAllViews();
            input = null;
            scroll.scrollTo(0, 0);
        }
        actionBar.setTitle(getString(R.string.ElsewireRooms));
        actionBar.setSubtitle(null);
        if (page == Page.CREATE) {
            actionBar.setTitle(getString("group".equals(kind) ? R.string.NewGroup : R.string.NewChannel));
            label(body, getString(R.string.ElsewireRoomPrivacy), 15, Theme.key_windowBackgroundWhiteGrayText);
            editor(R.string.ElsewireRoomName, R.string.Create, this::submit);
        } else if (page == Page.LIST) {
            if (reset) {
                action(header, R.string.NewGroup, () -> create("group"));
                action(header, R.string.NewChannel, () -> create("channel"));
            }
            if (list == null) return;
            if (list.length() == 0) label(body, getString(R.string.ElsewireEmptyRooms), 16, Theme.key_windowBackgroundWhiteGrayText);
            for (int i = 0; i < list.length(); ++i) {
                JSONObject room = list.optJSONObject(i);
                LinearLayout row = row();
                label(row, room.optString("title"), 17, Theme.key_windowBackgroundWhiteBlackText);
                label(row, description(room), 14, Theme.key_windowBackgroundWhiteGrayText);
                clickable(row, () -> {
                    roomId = room.optLong("id");
                    navigate(Page.POSTS);
                });
            }
        } else if (detail != null) {
            JSONObject room = detail.optJSONObject("room");
            String role = room.optString("role");
            actionBar.setTitle(room.optString("title"));
            actionBar.setSubtitle(description(room));
            if (page == Page.ADD) {
                label(body, getString(R.string.ElsewireRoomPrivacy), 15, Theme.key_windowBackgroundWhiteGrayText);
                if (reset) editor(R.string.Username, R.string.Search, this::submit);
            } else if (page == Page.MEMBERS) {
                if (reset && role.equals("owner")) action(header, R.string.AddMember, () -> navigate(Page.ADD));
                if (reset && ElsewireRooms.canLeave(role)) {
                    int title = "group".equals(room.optString("kind")) ? R.string.LeaveMega : R.string.LeaveChannel;
                    action(header, title, () -> confirm(title, room.optString("title"),
                            () -> call(Action.LEAVE, "room_id", roomId, "target", rooms.self, "role", "removed")));
                }
                roster(role);
            } else {
                if (reset) {
                    action(header, R.string.ElsewireMembers, () -> navigate(Page.MEMBERS));
                    if (ElsewireRooms.canPost(room.optString("kind"), role)) {
                        editor(R.string.Message, R.string.Send, this::submit);
                    } else {
                        label(footer, getString(R.string.ElsewireReadOnly), 14, Theme.key_windowBackgroundWhiteGrayText);
                    }
                }
                posts(role);
                if (follow) scroll.post(() -> scroll.scrollTo(0, body.getHeight()));
            }
        }
    }

    private LinearLayout row() {
        LinearLayout row = new LinearLayout(body.getContext());
        row.setOrientation(LinearLayout.VERTICAL);
        body.addView(row, LayoutHelper.createLinear(MATCH_PARENT, WRAP_CONTENT));
        View divider = new View(body.getContext());
        divider.setBackgroundColor(getThemedColor(Theme.key_divider));
        body.addView(divider, LayoutHelper.createLinear(MATCH_PARENT, 1, 16, 0, 16, 0));
        return row;
    }

    private void create(String value) {
        kind = value;
        navigate(Page.CREATE);
    }

    private void roster(String role) {
        JSONArray members = detail.optJSONArray("members");
        for (int i = 0; i < members.length(); ++i) {
            JSONObject member = members.optJSONObject(i);
            String target = member.optString("role");
            JSONObject profile = member.optJSONObject("profile");
            LinearLayout row = row();
            label(row, "@" + profile.optString("username") + " · " + getString(roleName(target)),
                    16, Theme.key_windowBackgroundWhiteBlackText);
            if (!ElsewireRooms.canManage(role, target)) continue;
            LinearLayout buttons = new LinearLayout(row.getContext());
            row.addView(buttons, LayoutHelper.createLinear(MATCH_PARENT, WRAP_CONTENT));
            if (role.equals("owner")) {
                boolean admin = target.equals("admin");
                int title = admin ? R.string.ElsewireDemote : R.string.SetAsAdmin;
                action(buttons, title, () -> change(profile, title, admin ? "member" : "admin"));
            }
            action(buttons, R.string.ElsewireRemove, () -> change(profile, R.string.ElsewireRemove, "removed"));
        }
    }

    private void change(JSONObject profile, int title, String role) {
        long target = profile.optLong("id");
        confirm(title, "@" + profile.optString("username") + " · #" + target,
                () -> call(Action.MEMBER, "room_id", roomId, "target", target, "role", role));
    }

    private void posts(String role) {
        HashMap<Long, String> roles = new HashMap<>();
        JSONArray members = detail.optJSONArray("members");
        for (int i = 0; i < members.length(); ++i) {
            JSONObject member = members.optJSONObject(i);
            roles.put(member.optJSONObject("profile").optLong("id"), member.optString("role"));
        }
        DateFormat format = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT);
        JSONArray posts = detail.optJSONArray("posts");
        if (posts.length() == 0) label(body, getString(R.string.NoMessages), 16, Theme.key_windowBackgroundWhiteGrayText);
        for (int i = 0; i < posts.length(); ++i) {
            JSONObject post = posts.optJSONObject(i);
            JSONObject author = post.optJSONObject("author");
            long id = author.optLong("id");
            String name = "@" + author.optString("username");
            String text = post.optString("text");
            LinearLayout row = row();
            label(row, name + " · " + format.format(new Date(post.optLong("accepted_at_ms"))),
                    14, Theme.key_windowBackgroundWhiteGrayText);
            label(row, text, 17, Theme.key_windowBackgroundWhiteBlackText);
            if (ElsewireRooms.canDelete(role, roles.get(id), rooms.self == id)) {
                action(row, R.string.Delete, () -> confirm(R.string.Delete, name + "\n" + text,
                        () -> call(Action.DELETE, "room_id", roomId, "post_id", post.optLong("id"))));
            }
        }
    }

    private void confirm(int title, String text, Runnable task) {
        showDialog(new AlertDialog.Builder(getParentActivity())
                .setTitle(getString(title))
                .setMessage(text)
                .setPositiveButton(getString(title), (dialog, which) -> task.run())
                .setNegativeButton(getString(R.string.Cancel), null).create());
    }

    private void navigate(Page next) {
        navigate(next, null);
    }

    private void navigate(Page next, JSONObject fresh) {
        requests.invalidate();
        AndroidUtilities.cancelRunOnUIThread(poll);
        dismissCurrentDialog();
        if (input != null) AndroidUtilities.hideKeyboard(input);
        draft = "";
        submission.clear();
        page = next;
        if (next == Page.LIST || next == Page.CREATE) {
            roomId = 0;
            detail = null;
        }
        list = fresh == null ? null : fresh.optJSONArray("rooms");
        message(0);
        render(true);
        cadence.reset();
        // Mutations already return a current snapshot. Avoid immediately fetching it again.
        if (fresh == null) refresh();
        else schedule(cadence.success(false, false));
    }

    private void message(int text) {
        status.setVisibility(text == 0 ? View.GONE : View.VISIBLE);
        status.setText(text == 0 ? "" : getString(text));
        refreshNotice = false;
    }

    private void refresh() {
        if (!active || requests.busy() || page == Page.CREATE) return;
        if (list == null && detail == null && status.getVisibility() == View.GONE) {
            message(R.string.Connecting);
            refreshNotice = true;
        }
        if (page == Page.LIST) call(Action.LIST);
        else call(Action.OPEN, "room_id", roomId);
    }

    private void schedule(int seconds) {
        if (page != Page.CREATE) AndroidUtilities.runOnUIThread(poll, seconds * 1000L);
    }

    // The bridge returns shallow, bounded trees. Compare leaves directly to avoid
    // serializing two complete histories on the UI thread during every idle poll.
    private static boolean sameContent(Object a, Object b) {
        if (a == b) return true;
        if (a instanceof JSONArray left && b instanceof JSONArray right) {
            if (left.length() != right.length()) return false;
            for (int i = 0; i < left.length(); ++i) {
                if (!sameContent(left.opt(i), right.opt(i))) return false;
            }
            return true;
        }
        if (a instanceof JSONObject left && b instanceof JSONObject right) {
            if (left.length() != right.length()) return false;
            for (Iterator<String> keys = left.keys(); keys.hasNext(); ) {
                String key = keys.next();
                if (!sameContent(left.opt(key), right.opt(key))) return false;
            }
            return true;
        }
        return a != null && a.equals(b);
    }

    private void call(Action action, Object... fields) {
        if (!active) return;
        boolean read = action == Action.LIST || action == Action.OPEN;
        long ticket = requests.begin(!read);
        if (ticket == 0) return;
        AndroidUtilities.cancelRunOnUIThread(poll);
        if (!read) {
            if (input != null) input.setEnabled(false);
            message(R.string.Connecting);
        }
        rooms.call(action, (result, error, delay) -> {
            if (!active || !requests.complete(ticket)) return;
            if (input != null) input.setEnabled(true);
            if (!read || refreshNotice) message(0);
            if (!error.isEmpty()) {
                if (error.equals("unauthenticated") || error.equals("invalid_state")) {
                    discard();
                    message(R.string.ElsewireAccountError);
                    return;
                }
                if (error.equals("not_found") && action != Action.LOOKUP && roomId != 0) {
                    navigate(Page.LIST);
                    message(R.string.ElsewireRoomGone);
                    return;
                }
                message(switch (error) {
                    case "not_found" -> R.string.ElsewireMissingUser;
                    case "forbidden" -> R.string.ElsewireForbidden;
                    case "conflict", "invalid_request" -> R.string.ElsewireInvalidFields;
                    case "rate_limited" -> R.string.ElsewireRateLimited;
                    case "quota_exceeded" -> R.string.ElsewireRoomLimit;
                    default -> R.string.ElsewireConnectionError;
                });
                refreshNotice = read;
                schedule(read ? cadence.failure(delay) : Math.max(delay, cadence.success(false, false)));
                return;
            }
            boolean unchanged = false;
            if (action == Action.LEAVE) {
                navigate(Page.LIST, result);
                return;
            } else if (action == Action.LOOKUP) {
                add(result);
            } else if (action == Action.LIST) {
                JSONArray updated = result.optJSONArray("rooms");
                unchanged = sameContent(list, updated);
                if (!unchanged) {
                    list = updated;
                    render(false);
                }
            } else {
                JSONObject updated = result.optJSONObject("detail");
                JSONObject room = updated.optJSONObject("room");
                boolean reset = detail == null || !room.optString("role").equals(detail.optJSONObject("room").optString("role"));
                unchanged = !reset && sameContent(detail, updated);
                detail = updated;
                roomId = room.optLong("id");
                if (action == Action.CREATE || action == Action.MEMBER && page == Page.ADD) {
                    navigate(action == Action.CREATE ? Page.POSTS : Page.MEMBERS, result);
                    return;
                }
                if (action == Action.POST) {
                    submission.clear();
                    draft = "";
                    if (input != null) input.setText("");
                }
                if (reset) {
                    dismissCurrentDialog();
                    draft = value();
                }
                if (!unchanged) render(reset);
                if (action == Action.POST) scroll.post(() -> scroll.scrollTo(0, body.getHeight()));
            }
            schedule(cadence.success(read && unchanged, false));
        }, fields);
    }

    private void add(JSONObject profile) {
        JSONArray members = detail.optJSONArray("members");
        for (int i = 0; i < members.length(); ++i) {
            if (members.optJSONObject(i).optJSONObject("profile").optLong("id") == profile.optLong("id")) {
                message(R.string.ElsewireAlreadyMember);
                return;
            }
        }
        change(profile, R.string.AddMember, "member");
    }

    @Override public boolean isSwipeBackEnabled(MotionEvent event) {
        return page == Page.LIST && !requests.busy();
    }

    @Override public boolean onBackPressed(boolean invoked) {
        if (requests.busy()) return false;
        if (page == Page.LIST) return true;
        if (invoked) navigate(switch (page) {
            case ADD -> Page.MEMBERS;
            case MEMBERS -> Page.POSTS;
            default -> Page.LIST;
        });
        return false;
    }

    @Override public void onResume() {
        super.onResume();
        active = true;
        cadence.reset();
        if (!rooms.current()) {
            discard();
            message(R.string.ElsewireAccountError);
            return;
        }
        AndroidUtilities.requestAdjustResize(getParentActivity(), classGuid);
        refresh();
    }

    private void discard() {
        active = false;
        requests.invalidate();
        AndroidUtilities.cancelRunOnUIThread(poll);
        dismissCurrentDialog();
        draft = "";
        submission.clear();
        clearContent();
    }

    private void clearContent() {
        list = null;
        detail = null;
        input = null;
        if (body != null) {
            body.removeAllViews();
            header.removeAllViews();
            footer.removeAllViews();
        }
        if (actionBar != null) {
            actionBar.setTitle(getString(R.string.ElsewireRooms));
            actionBar.setSubtitle(null);
        }
    }

    @Override public void onPause() {
        active = false;
        requests.invalidate();
        AndroidUtilities.cancelRunOnUIThread(poll);
        AndroidUtilities.removeAdjustResize(getParentActivity(), classGuid);
        // Never paint a pre-pause roster or history before rechecking access on resume.
        if (page != Page.CREATE && page != Page.LIST) {
            draft = value();
            clearContent();
        } else if (page == Page.LIST) {
            list = null;
            if (body != null) body.removeAllViews();
        } else if (input != null) {
            input.setEnabled(true);
        }
        if (status != null) message(0);
        super.onPause();
    }

    @Override public void onFragmentDestroy() {
        discard();
        super.onFragmentDestroy();
    }
}

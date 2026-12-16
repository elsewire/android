package org.telegram.ui;

import android.content.Context;
import android.os.Bundle;
import android.text.BidiFormatter;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONException;
import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.elsewire.ElsewireRpc;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.EditTextBoldCursor;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.OutlineTextContainerView;
import org.telegram.ui.Components.RLottieImageView;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.formatString;
import static org.telegram.messenger.LocaleController.getString;
import static org.telegram.ui.Components.LayoutHelper.MATCH_PARENT;
import static org.telegram.ui.Components.LayoutHelper.WRAP_CONTENT;

/** Email authentication using the layout and controls from LoginActivitySetupEmail. */
public final class ElsewireEmailActivity extends BaseFragment {
    private enum Step { EMAIL, SIGN_IN, SIGN_UP }
    private Step step = Step.EMAIL;
    private ScrollView scroll;
    private LinearLayout form;
    private EditTextBoldCursor server, email, password, code, username, name;
    private TextView error, primary, alternate;
    private String origin = "", address = "";
    private boolean waiting, destroyed, additional;

    public ElsewireEmailActivity() {}
    public ElsewireEmailActivity(int account) {
        setCurrentAccount(account);
        additional = true;
    }

    @Override public View createView(Context context) {
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override public void onItemClick(int id) {
                if (id == -1 && onBackPressed(true)) finishFragment();
            }
        });
        fragmentView = scroll = new ScrollView(context);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        form = new LinearLayout(context);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(0, dp(12), 0, dp(40));
        scroll.addView(form);
        render();
        return fragmentView;
    }

    private TextView line(String text, int size, int color, int margin, boolean bold) {
        TextView view = new TextView(form.getContext());
        view.setText(text);
        view.setTextSize(TypedValue.COMPLEX_UNIT_DIP, size);
        view.setTextColor(Theme.getColor(color));
        view.setGravity(Gravity.CENTER);
        view.setLineSpacing(dp(2), 1f);
        if (bold) view.setTypeface(AndroidUtilities.bold());
        form.addView(view, LayoutHelper.createLinear(MATCH_PARENT, WRAP_CONTENT, 24, margin, 24, 0));
        return view;
    }

    private EditTextBoldCursor field(String label, int type) {
        OutlineTextContainerView box = new OutlineTextContainerView(form.getContext());
        box.setText(label);
        EditTextBoldCursor input = new EditTextBoldCursor(form.getContext());
        input.setSingleLine(true);
        input.setInputType(type);
        input.setImeOptions(EditorInfo.IME_ACTION_NEXT | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        input.setSaveEnabled(false);
        input.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        input.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 17);
        input.setCursorColor(Theme.getColor(Theme.key_windowBackgroundWhiteInputFieldActivated));
        input.setCursorSize(dp(20));
        input.setCursorWidth(1.5f);
        input.setOnFocusChangeListener((v, focused) -> box.animateSelection(focused ? 1f : 0f));
        input.setContentDescription(label);
        input.setBackground(null);
        input.setPadding(dp(16), dp(16), dp(16), dp(16));
        box.attachEditText(input);
        box.addView(input, LayoutHelper.createFrame(MATCH_PARENT, WRAP_CONTENT, Gravity.TOP));
        form.addView(box, LayoutHelper.createLinear(MATCH_PARENT, 58, 16, 16, 16, 0));
        return input;
    }

    private void render() {
        form.removeAllViews();
        server = email = code = username = name = password = null;
        if (!AndroidUtilities.isSmallScreen() && step != Step.SIGN_UP) {
            RLottieImageView letter = new RLottieImageView(form.getContext());
            letter.setAnimation(R.raw.tsv_setup_mail, 120, 120);
            letter.setAutoRepeat(false);
            form.addView(letter, LayoutHelper.createLinear(120, 120, Gravity.CENTER_HORIZONTAL));
            letter.playAnimation();
        }
        boolean first = step == Step.EMAIL;
        boolean signup = step == Step.SIGN_UP;
        line(getString(first ? R.string.YourEmail : signup ? R.string.ElsewireCheckEmail : R.string.ElsewireSignIn),
                18, Theme.key_windowBackgroundWhiteBlackText, 16, true);
        BidiFormatter bidi = BidiFormatter.getInstance(LocaleController.isRTL);
        line(first ? getString(R.string.ElsewireServerHelp)
                : formatString(signup ? R.string.ElsewireCodeSent : R.string.ElsewirePasswordFor,
                        bidi.unicodeWrap(address), bidi.unicodeWrap(origin)),
                14, Theme.key_windowBackgroundWhiteGrayText, 8, false);
        if (first) {
            server = field(getString(R.string.ElsewireServerAddress), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
            server.setText(origin);
            email = field(getString(R.string.ElsewireEmail), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
            email.setText(address);
        } else {
            if (signup) {
                code = field(getString(R.string.VerificationCode), InputType.TYPE_CLASS_NUMBER);
                username = field(getString(R.string.Username), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
                name = field(getString(R.string.ElsewireDisplayName), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
            }
            password = field(getString(signup ? R.string.ElsewireNewPassword : R.string.LoginPassword),
                    InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        }
        error = line("", 14, Theme.key_text_RedBold, 8, false);
        error.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        primary = line(getString(first ? R.string.ElsewireSendCode
                        : signup ? R.string.ElsewireCreateAccount : R.string.ElsewireSignIn),
                16, Theme.key_featuredStickers_buttonText, 12, true);
        primary.setMinHeight(dp(48));
        primary.setBackground(Theme.createSimpleSelectorRoundRectDrawable(dp(8),
                Theme.getColor(Theme.key_featuredStickers_addButton),
                Theme.getColor(Theme.key_featuredStickers_addButtonPressed)));
        primary.setOnClickListener(v -> submit());
        alternate = line(getString(first ? R.string.ElsewireUsePassword
                        : signup ? R.string.ResendCode : R.string.ChangeEmail),
                15, Theme.key_windowBackgroundWhiteBlueText4, 8, true);
        alternate.setMinHeight(dp(48));
        alternate.setOnClickListener(v -> {
            if (waiting) return;
            if (first) {
                if (!readAddress()) return;
                step = Step.SIGN_IN;
            } else if (signup) {
                request("code");
                return;
            } else step = Step.EMAIL;
            render();
        });
        EditTextBoldCursor last = first ? email : password;
        last.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        last.setOnEditorActionListener((v, action, event) -> {
            if (action != EditorInfo.IME_ACTION_DONE) return false;
            submit();
            return true;
        });
        scroll.scrollTo(0, 0);
    }

    private boolean readAddress() {
        origin = server.getText().toString().trim();
        address = email.getText().toString().trim();
        android.net.Uri uri = android.net.Uri.parse(origin);
        boolean loopback = "127.0.0.1".equals(uri.getHost()) || "localhost".equals(uri.getHost());
        if (uri.getHost() == null || uri.getUserInfo() != null || uri.getQuery() != null ||
                uri.getFragment() != null || !(uri.getPath() == null || uri.getPath().isEmpty() || "/".equals(uri.getPath())) ||
                !("https".equals(uri.getScheme()) || (loopback && "http".equals(uri.getScheme())))) {
            error.setText(getString(R.string.ElsewireInvalidServer));
            return false;
        }
        if (!android.util.Patterns.EMAIL_ADDRESS.matcher(address).matches()) {
            error.setText(getString(R.string.ElsewireInvalidEmail));
            return false;
        }
        return true;
    }

    private void submit() {
        if (waiting) return;
        if (step == Step.EMAIL) {
            if (readAddress()) request("code");
        } else if (step == Step.SIGN_IN) {
            request("login");
        } else {
            if (!code.getText().toString().matches("[0-9]{6}")) {
                error.setText(getString(R.string.ElsewireEnterCode));
                return;
            }
            request("signup");
        }
    }

    private void request(String op) {
        JSONObject data = new JSONObject();
        try {
            data.put("server", origin).put("email", address).put("op", op);
            if (!op.equals("code")) data.put("password", password.getText().toString());
            if (op.equals("signup")) {
                data.put("code", code.getText().toString()).put("username", username.getText().toString().trim())
                        .put("display_name", name.getText().toString().trim());
            }
        } catch (JSONException invalid) {
            error.setText(getString(R.string.ElsewireInvalidFields));
            return;
        }
        waiting = true;
        primary.setEnabled(false);
        alternate.setEnabled(false);
        error.setText(getString(R.string.Connecting));
        AndroidUtilities.hideKeyboard(form);
        Utilities.globalQueue.postRunnable(() -> {
            String result = ElsewireRpc.provision(currentAccount, data.toString());
            AndroidUtilities.runOnUIThread(() -> complete(op, result));
        });
    }

    private void complete(String op, String result) {
        if (destroyed) return;
        waiting = false;
        primary.setEnabled(true);
        alternate.setEnabled(true);
        if (!result.isEmpty()) {
            error.setText(getString(switch (result) {
                case "invalid_code" -> R.string.ElsewireInvalidCode;
                case "invalid_credentials" -> R.string.ElsewireInvalidCredentials;
                case "username_taken" -> R.string.UsernameInUse;
                case "account_exists" -> R.string.ElsewireAccountExists;
                case "rate_limited" -> R.string.ElsewireRateLimited;
                case "invalid_request", "invalid_email" -> R.string.ElsewireInvalidDetails;
                case "storage" -> R.string.ElsewireStorageError;
                default -> R.string.ElsewireConnectionError;
            }));
            return;
        }
        if (op.equals("code")) {
            step = Step.SIGN_UP;
            render();
            return;
        }
        if (!UserConfig.getInstance(currentAccount).isClientActivated()) {
            error.setText(getString(R.string.ElsewireAccountError));
            return;
        }
        if (additional && getParentActivity() instanceof LaunchActivity launch) {
            launch.switchToAccount(currentAccount, true);
            finishFragment();
        } else {
            Bundle args = new Bundle();
            args.putBoolean("afterSignup", op.equals("signup"));
            MainTabsActivity tabs = new MainTabsActivity();
            tabs.prepareDialogsActivity(args);
            presentFragment(tabs, true);
        }
        NotificationCenter.getInstance(currentAccount).postNotificationName(NotificationCenter.mainUserInfoChanged);
    }

    @Override public boolean onBackPressed(boolean invoked) {
        if (waiting) return false;
        if (step == Step.EMAIL) return true;
        if (invoked) {
            step = Step.EMAIL;
            render();
        }
        return false;
    }

    @Override public void onFragmentDestroy() {
        destroyed = true;
        super.onFragmentDestroy();
    }
}

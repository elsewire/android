package org.telegram.ui;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.text.BidiFormatter;
import android.text.InputType;
import android.text.TextUtils;
import android.util.Base64;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FlagSecureReason;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.elsewire.AuthFlow;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.EditTextBoldCursor;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.OutlineTextContainerView;
import org.telegram.ui.Components.RLottieImageView;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Date;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.formatString;
import static org.telegram.messenger.LocaleController.getString;
import static org.telegram.ui.Components.LayoutHelper.MATCH_PARENT;
import static org.telegram.ui.Components.LayoutHelper.WRAP_CONTENT;

/** Sign-in and device security using the layout and controls from LoginActivitySetupEmail. */
public final class ElsewireEmailActivity extends BaseFragment {
    private enum Step { EMAIL, SIGN_IN, SIGN_UP, METHODS, CREATE_KEY, OPEN_KEY, SECURITY, RESET_KEY, RESET_PASSWORD, TOTP, SETUP }
    private static final int PASSWORD = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD;
    private static final int PICK_KEY = 26304;
    private AuthFlow flow;
    private FlagSecureReason secure;
    private CancellationSignal provider;
    private boolean securityMode, legacy, passkeys, picking, creating;
    private JSONObject security;
    private String secret = "", expires = "", resetId = "";
    private int afterRefresh;
    private Runnable expiry;
    private EditTextBoldCursor repeat;
    private Step step = Step.EMAIL;
    private ScrollView scroll;
    private LinearLayout form;
    private EditTextBoldCursor server, email, password, code, username, name;
    private TextView error;
    private String origin = "", address = "";
    private boolean waiting, additional;

    public ElsewireEmailActivity() {}
    public ElsewireEmailActivity(int account) {
        setCurrentAccount(account);
        additional = true;
    }

    public static ElsewireEmailActivity security() {
        ElsewireEmailActivity fragment = new ElsewireEmailActivity();
        fragment.securityMode = true;
        fragment.step = Step.SECURITY;
        return fragment;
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
        scroll.setSaveEnabled(false);
        scroll.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        if (secure != null) secure.detach();
        secure = new FlagSecureReason(getParentActivity().getWindow(), () -> step != Step.EMAIL && step != Step.METHODS);
        secure.attach();
        render();
        if (securityMode && step == Step.SECURITY) refresh();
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
        if (type == PASSWORD || (type & InputType.TYPE_MASK_CLASS) == InputType.TYPE_CLASS_NUMBER) {
            input.setLongClickable(false);
        }
        input.setImeOptions(input.getImeOptions() | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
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

    private void title(int label) {
        line(getString(label), 18, Theme.key_windowBackgroundWhiteBlackText, 16, true);
    }

    private void info(String text) {
        line(text, 14, Theme.key_windowBackgroundWhiteGrayText, 8, false);
    }

    private void action(String label, boolean primary, Runnable click) {
        TextView button = line(label, primary ? 16 : 15,
                primary ? Theme.key_featuredStickers_buttonText : Theme.key_windowBackgroundWhiteBlueText4,
                primary ? 12 : 4, true);
        button.setMinHeight(dp(48));
        if (primary) button.setBackground(Theme.createSimpleSelectorRoundRectDrawable(dp(8),
                Theme.getColor(Theme.key_featuredStickers_addButton),
                Theme.getColor(Theme.key_featuredStickers_addButtonPressed)));
        button.setOnClickListener(v -> {
            if (!waiting) click.run();
        });
    }

    private void link(int label, Runnable click) {
        action(getString(label), false, click);
    }

    private void submit(int label, Runnable click) {
        errorLine();
        action(getString(label), true, click);
    }

    private void errorLine() {
        error = line("", 14, Theme.key_text_RedBold, 8, false);
        error.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
    }

    private void show(Step next) {
        step = next;
        render();
    }

    private void identity() {
        username = field(getString(R.string.Username), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        name = field(getString(R.string.ElsewireDisplayName), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
    }

    private void render() {
        clearSecrets();
        form.removeAllViews();
        server = email = code = username = name = password = repeat = null;
        secure.invalidate();
        BidiFormatter bidi = BidiFormatter.getInstance(LocaleController.isRTL);
        switch (step) {
            case EMAIL:
                if (!AndroidUtilities.isSmallScreen()) {
                    RLottieImageView letter = new RLottieImageView(form.getContext());
                    letter.setAnimation(R.raw.tsv_setup_mail, 120, 120);
                    letter.setAutoRepeat(false);
                    form.addView(letter, LayoutHelper.createLinear(120, 120, Gravity.CENTER_HORIZONTAL));
                    letter.playAnimation();
                }
                title(R.string.ElsewireSignIn);
                info(getString(R.string.ElsewireServerHelp));
                server = field(getString(R.string.ElsewireServerAddress), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
                server.setText(origin);
                server.setEnabled(!securityMode);
                email = field(getString(R.string.ElsewireEmail), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
                email.setText(address);
                if (!securityMode) submit(R.string.ElsewireSendCode, () -> discover(Step.SIGN_UP));
                else errorLine();
                link(R.string.ElsewireUsePassword, () -> discover(Step.SIGN_IN));
                link(R.string.ElsewireMethods, () -> discover(Step.METHODS));
                break;
            case METHODS:
                title(R.string.ElsewireMethods);
                info(bidi.unicodeWrap(origin));
                submit(R.string.ElsewireOpenKey, () -> show(Step.OPEN_KEY));
                if (!securityMode) link(R.string.ElsewireCreateKey, () -> show(Step.CREATE_KEY));
                if (passkeys) link(R.string.ElsewirePasskeyLogin, () -> send("passkey_login"));
                else info(getString(R.string.ElsewireNoPasskeys));
                break;
            case SIGN_UP: case SIGN_IN:
                boolean signup = step == Step.SIGN_UP;
                title(signup ? R.string.ElsewireCheckEmail : R.string.ElsewireSignIn);
                info(formatString(signup ? R.string.ElsewireCodeSent : R.string.ElsewirePasswordFor,
                        bidi.unicodeWrap(address), bidi.unicodeWrap(origin)));
                if (signup) {
                    code = field(getString(R.string.VerificationCode), InputType.TYPE_CLASS_NUMBER);
                    identity();
                }
                password = field(getString(signup ? R.string.ElsewireNewPassword : R.string.LoginPassword), PASSWORD);
                submit(signup ? R.string.ElsewireCreateAccount : R.string.ElsewireSignIn, this::emailSubmit);
                if (signup) link(R.string.ResendCode, () -> send("code", "email", address));
                link(R.string.ChangeEmail, this::back);
                break;
            case CREATE_KEY: case OPEN_KEY: case RESET_KEY:
                boolean open = step == Step.OPEN_KEY;
                title(open ? R.string.ElsewireOpenKey : step == Step.RESET_KEY ? R.string.ElsewireFinish : R.string.ElsewireCreateKey);
                info(bidi.unicodeWrap(origin));
                info(getString(open ? R.string.ElsewireLocal : R.string.ElsewireBackup));
                if (step == Step.CREATE_KEY) identity();
                password = field(getString(R.string.ElsewirePassphrase), PASSWORD);
                if (!open) repeat = field(getString(R.string.ElsewireRepeat), PASSWORD);
                submit(open ? R.string.ElsewireChooseKey : R.string.ElsewireSaveKey, this::pick);
                break;
            case RESET_PASSWORD:
                title(R.string.ElsewireFinish);
                password = field(getString(R.string.ElsewireNewPassword), PASSWORD);
                repeat = field(getString(R.string.ElsewireRepeatPassword), PASSWORD);
                submit(R.string.ElsewireFinish, () -> {
                    if (!TextUtils.equals(password.getText(), repeat.getText()) || password.length() < 12) {
                        fail(R.string.ElsewireInvalidFields);
                    } else send("recovery_finish", "target_id", resetId, "reset", "password", "password", password.getText().toString());
                });
                break;
            case SETUP: case TOTP:
                if (step == Step.SETUP && secret.isEmpty()) {
                    errorLine();
                    busy(true);
                    break;
                }
                title(R.string.ElsewireTotpCode);
                info(formatString(step == Step.SETUP ? R.string.ElsewireTotpHelp : R.string.ElsewireTotpLogin, expires));
                if (step == Step.SETUP) {
                    try {
                        ImageView qr = new ImageView(form.getContext());
                        qr.setImageBitmap(ElsewireCredentials.qr(secret, getUserConfig().getClientUserId() + "@" + Uri.parse(origin).getHost()));
                        form.addView(qr, LayoutHelper.createLinear(216, 216, Gravity.CENTER_HORIZONTAL));
                    } catch (Exception ignored) {
                        // The manual setup value works without a camera or QR renderer.
                    }
                    info(secret);
                }
                code = field(getString(R.string.ElsewireTotpCode), InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
                submit(step == Step.SETUP ? R.string.ElsewireConfirmCode : R.string.ElsewireSignIn, () -> {
                    if (!code.getText().toString().matches("[0-9]{6}")) fail(R.string.ElsewireInvalidFields);
                    else send(step == Step.SETUP ? "totp_confirm" : "verify_totp", "code", code.getText().toString());
                });
                break;
            case SECURITY:
                title(R.string.ElsewireSecurity);
                errorLine();
                link(R.string.ElsewireRefresh, this::refresh);
                if (security != null) renderSecurity();
                break;
        }
        scroll.scrollTo(0, 0);
    }

    private void discover(Step next) {
        origin = server.getText().toString().trim();
        address = email.getText().toString().trim();
        if (origin.endsWith("/")) origin = origin.substring(0, origin.length() - 1);
        Uri uri = Uri.parse(origin);
        boolean loopback = "127.0.0.1".equals(uri.getHost()) || "localhost".equals(uri.getHost());
        if (uri.getHost() == null || uri.getUserInfo() != null || uri.getQuery() != null ||
                uri.getFragment() != null || !TextUtils.isEmpty(uri.getPath()) ||
                !("https".equals(uri.getScheme()) || (loopback && "http".equals(uri.getScheme())))) {
            fail(R.string.ElsewireInvalidServer);
            return;
        }
        if (next != Step.METHODS && !android.util.Patterns.EMAIL_ADDRESS.matcher(address).matches()) {
            fail(R.string.ElsewireInvalidEmail);
            return;
        }
        capabilities(next);
    }

    private void capabilities(Step next) {
        cancel();
        busy(true);
        flow = new AuthFlow(currentAccount, next == Step.SECURITY ? null : origin);
        flow.send("capabilities", result -> {
            busy(false);
            if (result.step == AuthFlow.Step.FAILURE) {
                failure(result.error);
                return;
            }
            legacy = result.step == AuthFlow.Step.LEGACY;
            if (legacy && (next == Step.SECURITY || next == Step.METHODS)) {
                fail(R.string.ElsewireLegacy);
                return;
            }
            if (!legacy) {
                origin = result.data.optString("origin");
                String rp = result.data.optString("rp_id");
                passkeys = Build.VERSION.SDK_INT >= 28 && origin.startsWith("https://") &&
                        !rp.isEmpty() && rp.equals(Uri.parse(origin).getHost());
            }
            if (next == Step.SIGN_UP) send("code", "email", address);
            else if (next == Step.SECURITY) send("security");
            else show(next);
        });
    }

    private void emailSubmit() {
        if (step == Step.SIGN_IN) {
            send(legacy ? "login" : "password_login", "email", address, "password", password.getText().toString());
        } else if (!code.getText().toString().matches("[0-9]{6}")) {
            fail(R.string.ElsewireEnterCode);
        } else {
            send("signup", "email", address, "password", password.getText().toString(), "code", code.getText().toString(),
                    "username", username.getText().toString().trim(), "display_name", name.getText().toString().trim());
        }
    }

    private void pick() {
        if (step == Step.CREATE_KEY && (username.getText().toString().trim().isEmpty() ||
                name.getText().toString().trim().isEmpty())) {
            fail(R.string.ElsewireInvalidFields);
            return;
        }
        if (password.length() == 0 || (repeat != null && !TextUtils.equals(password.getText(), repeat.getText()))) {
            fail(repeat == null ? R.string.ElsewireKeyInvalid : R.string.ElsewireKeyMismatch);
            return;
        }
        boolean create = step != Step.OPEN_KEY;
        Intent intent = new Intent(create ? Intent.ACTION_CREATE_DOCUMENT : Intent.ACTION_OPEN_DOCUMENT);
        intent.setType(create ? "application/octet-stream" : "*/*").addCategory(Intent.CATEGORY_OPENABLE);
        if (create) intent.putExtra(Intent.EXTRA_TITLE, "Elsewire.ewkey");
        try {
            picking = true;
            busy(true);
            startActivityForResult(intent, PICK_KEY);
        } catch (RuntimeException unavailable) {
            picking = false;
            busy(false);
            fail(R.string.ElsewireKeyFailed);
        }
    }

    @Override public void onActivityResultFragment(int request, int result, Intent data) {
        if (request != PICK_KEY || !picking || flow == null) return;
        picking = false;
        if (result != Activity.RESULT_OK || data == null || data.getData() == null) {
            busy(false);
            clearSecrets();
            return;
        }
        ByteBuffer encoded = StandardCharsets.UTF_8.encode(CharBuffer.wrap(password.getText()));
        byte[] bytes = new byte[encoded.remaining()];
        encoded.get(bytes);
        if (encoded.hasArray()) Arrays.fill(encoded.array(), (byte) 0);
        clearSecrets();
        if (step == Step.CREATE_KEY) {
            creating = true;
            flow.key("key_signup", data.getData(), bytes, this::complete, "username", username.getText().toString().trim(),
                    "display_name", name.getText().toString().trim());
        } else if (step == Step.RESET_KEY) {
            flow.key("recovery_finish", data.getData(), bytes, this::complete, "reset", "key", "target_id", resetId);
        } else flow.key("key_login", data.getData(), bytes, this::complete);
    }

    private void clearSecrets() {
        if (password != null) password.getText().clear();
        if (repeat != null) repeat.getText().clear();
        if (code != null) code.getText().clear();
    }

    private void busy(boolean value) {
        waiting = value;
        if (value) AndroidUtilities.hideKeyboard(form);
        for (EditTextBoldCursor input : new EditTextBoldCursor[]{server, email, password, code, name, username, repeat}) {
            if (input != null) input.setEnabled(!value && (input != server || !securityMode));
        }
        error.setText(value ? getString(R.string.Connecting) : "");
    }

    private void send(String op, Object... fields) {
        creating = op.equals("signup");
        if (step == Step.SETUP) {
            secret = "";
            render();
        } else {
            busy(true);
            clearSecrets();
        }
        flow.send(op, this::complete, fields);
    }

    private void complete(AuthFlow.Result result) {
        busy(false);
        switch (result.step) {
            case FAILURE -> failure(result.error);
            case CODE_SENT -> show(Step.SIGN_UP);
            case AUTHENTICATED -> signedIn();
            case PROVIDER -> provider(result.data.optString("options_json"));
            case TOTP_REQUIRED, TOTP_SETUP -> {
                boolean setup = result.step == AuthFlow.Step.TOTP_SETUP;
                long deadline = result.data.optLong("expires_at_ms");
                expires = date(deadline);
                expiry = () -> {
                    if (!waiting && (step == Step.SETUP || step == Step.TOTP)) failure("invalid_code");
                };
                AndroidUtilities.runOnUIThread(expiry, Math.max(0, deadline - System.currentTimeMillis()));
                if (setup) secret = ElsewireSecurity.base32(Base64.decode(result.data.optString("secret"), Base64.NO_WRAP));
                show(setup ? Step.SETUP : Step.TOTP);
            }
            case SECURITY -> {
                security = result.data;
                show(Step.SECURITY);
                if (afterRefresh != 0) fail(afterRefresh);
                afterRefresh = 0;
            }
            case OK -> refresh();
            case RESET -> getMessagesController().performLogout(0);
            default -> fail(R.string.ElsewireInvalidFields);
        }
    }

    private void provider(String options) {
        if (!passkeys || Build.VERSION.SDK_INT < 28) {
            fail(R.string.ElsewireNoPasskeys);
            return;
        }
        busy(true);
        CancellationSignal signal = provider = new CancellationSignal();
        try {
            ElsewireCredentials.passkey(getParentActivity(), step == Step.SECURITY, options, signal, json -> {
                if (signal != provider || signal.isCanceled()) return;
                provider = null;
                if (json == null) providerFailure();
                else send("credential", "credential_json", json);
            });
        } catch (RuntimeException | LinkageError unavailable) {
            providerFailure();
        }
    }

    private void providerFailure() {
        busy(false);
        if (step == Step.SECURITY) afterRefresh = R.string.ElsewirePasskeyFailed;
        back();
        if (step != Step.SECURITY) fail(R.string.ElsewirePasskeyFailed);
    }

    private void signedIn() {
        if (!UserConfig.getInstance(currentAccount).isClientActivated()) {
            fail(R.string.ElsewireAccountError);
            return;
        }
        if (securityMode) {
            refresh();
            return;
        }
        if (additional && getParentActivity() instanceof LaunchActivity launch) {
            launch.switchToAccount(currentAccount, true);
            finishFragment();
        } else {
            Bundle args = new Bundle();
            args.putBoolean("afterSignup", creating);
            MainTabsActivity tabs = new MainTabsActivity();
            tabs.prepareDialogsActivity(args);
            presentFragment(tabs, true);
        }
        NotificationCenter.getInstance(currentAccount).postNotificationName(NotificationCenter.mainUserInfoChanged);
    }

    private void refresh() {
        security = null;
        secret = "";
        show(Step.SECURITY);
        capabilities(Step.SECURITY);
    }

    private static String date(long time) {
        return java.text.DateFormat.getDateTimeInstance().format(new Date(time));
    }

    private static String device(String id) {
        return id.substring(0, Math.min(10, id.length()));
    }

    private static String factor(String reset) {
        return getString(switch (reset) {
            case "password" -> R.string.ElsewirePassword;
            case "key" -> R.string.ElsewireKey;
            case "totp" -> R.string.ElsewireTotp;
            case "passkeys" -> R.string.ElsewirePasskeys;
            default -> R.string.ElsewireSecurity;
        });
    }

    private void renderSecurity() {
        JSONObject current = security.optJSONObject("current");
        JSONObject pending = security.optJSONObject("pending");
        boolean totp = security.optBoolean("totp_enabled");
        int count = security.optInt("passkey_count");
        long now = security.optLong("now_ms");
        info(origin);
        info(formatString(R.string.ElsewireServerTime, date(now)));
        info(formatString(R.string.ElsewireFactors, getString(totp ? R.string.PasswordOn : R.string.PasswordOff), count));
        String id = current == null ? "" : current.optString("id");
        boolean initiating = pending != null && id.equals(pending.optString("device_id"));
        // Finishing needs the original session. Reauthentication would replace it.
        if (!initiating) {
            info(getString(current == null ? R.string.ElsewireBind : R.string.ElsewireFresh));
            link(R.string.ElsewireSignAgain, () -> {
                cancel();
                show(Step.EMAIL);
            });
        }
        long trustedAt = current == null ? 0 : current.optLong("trusted_at_ms");
        boolean trusted = trustedAt > 0 && now >= trustedAt;
        ElsewireSecurity.Action action = ElsewireSecurity.recovery(now, trustedAt, pending != null,
                initiating,
                pending == null ? 0 : pending.optLong("ready_at_ms"),
                pending == null ? 0 : pending.optLong("expires_at_ms"));
        if (current != null) {
            if (pending == null) {
                if (!totp) link(R.string.ElsewireTotpEnroll, () -> send("totp_enroll"));
                if (passkeys) link(R.string.ElsewirePasskeyEnroll, () -> send("passkey_enroll"));
                else info(getString(R.string.ElsewireNoPasskeys));
            }
            info(formatString(R.string.ElsewireThisDevice, device(id)));
            info(trusted ? getString(R.string.ElsewireTrusted) :
                    formatString(R.string.ElsewireTrustAt, date(current.optLong("trusted_at_ms"))));
        }
        title(R.string.ElsewireRecovery);
        info(getString(R.string.ElsewireRecoveryHelp));
        if (pending != null) {
            String reset = pending.optString("reset");
            String initiator = pending.optString("device_id");
            String request = pending.optString("request_id");
            long ready = pending.optLong("ready_at_ms"), end = pending.optLong("expires_at_ms");
            info(formatString(R.string.ElsewirePending, factor(reset), device(initiator), date(ready), date(end)));
            if (action == ElsewireSecurity.Action.CANCEL) {
                link(R.string.ElsewireCancelReset, () ->
                        send("recovery_cancel", "target_id", request, "reset", reset));
            } else if (action == ElsewireSecurity.Action.FINISH) {
                link(R.string.ElsewireFinish, () -> confirm(getString(R.string.ElsewireResetWarning), () -> {
                    resetId = request;
                    switch (reset) {
                        case "key" -> show(Step.RESET_KEY);
                        case "password" -> show(Step.RESET_PASSWORD);
                        default -> send("recovery_finish", "target_id", request, "reset", reset);
                    }
                }));
            }
        } else if (action == ElsewireSecurity.Action.START &&
                security.optLong("session_expires_at_ms") <= now + 86_400_000L) {
            info(getString(R.string.ElsewireSignAgain));
        } else if (action == ElsewireSecurity.Action.START) {
            resetOption(security.optBoolean("key_account") ? "key" : "password");
            if (totp) resetOption("totp");
            if (count > 0) resetOption("passkeys");
        }
        org.json.JSONArray devices = security.optJSONArray("devices");
        if (devices != null && current != null) {
            for (int i = 0; i < devices.length(); i++) {
                JSONObject other = devices.optJSONObject(i);
                String target = other.optString("id");
                if (target.equals(id)) continue;
                String label = formatString(R.string.ElsewireRevoke, device(target));
                if (pending == null || (action == ElsewireSecurity.Action.CANCEL && target.equals(pending.optString("device_id")))) {
                    action(label, false, () -> confirm(label, () -> send("device_revoke", "target_id", target)));
                } else {
                    info(device(target));
                }
                info(now >= other.optLong("trusted_at_ms") ? getString(R.string.ElsewireTrusted) :
                        formatString(R.string.ElsewireTrustAt, date(other.optLong("trusted_at_ms"))));
            }
        }
        org.json.JSONArray events = security.optJSONArray("events");
        if (events != null && events.length() > 0) {
            title(R.string.ElsewireEvents);
            for (int i = events.length() - 1; i >= Math.max(0, events.length() - 10); i--) {
                JSONObject event = events.optJSONObject(i);
                int label = switch (event.optString("kind")) {
                    case "recovery_started" -> R.string.ElsewireStarted;
                    case "recovery_cancelled" -> R.string.ElsewireCancelled;
                    case "recovery_completed" -> R.string.ElsewireFinished;
                    case "recovery_expired" -> R.string.ElsewireExpired;
                    case "device_revoked" -> R.string.ElsewireRevoked;
                    case "totp_enabled" -> R.string.ElsewireTotpOn;
                    case "passkey_added" -> R.string.ElsewirePasskeyAdded;
                    default -> R.string.ElsewireSecurityAlert;
                };
                String reset = event.optString("reset");
                info(getString(label) + (reset.isEmpty() ? "" : " · " + factor(reset)) + "\n" +
                        device(event.optString("device_id")) + " · " + date(event.optLong("created_at_ms")));
            }
        }
    }

    private void resetOption(String reset) {
        String label = formatString(R.string.ElsewireReset, factor(reset));
        action(label, false, () -> confirm(label + "\n\n" + getString(R.string.ElsewireResetWarning),
                () -> send("recovery_start", "reset", reset)));
    }

    private void confirm(String message, Runnable task) {
        showDialog(new AlertDialog.Builder(getParentActivity())
                .setTitle(getString(R.string.ElsewireSecurity))
                .setMessage(message)
                .setPositiveButton(getString(R.string.OK), (dialog, which) -> task.run())
                .setNegativeButton(getString(R.string.Cancel), null).create());
    }

    private void fail(int message) {
        error.setText(getString(message));
        scroll.post(() -> scroll.smoothScrollTo(0, Math.max(0, error.getTop() - dp(80))));
    }

    private void failure(String reason) {
        boolean second = step == Step.TOTP;
        boolean key = step == Step.OPEN_KEY || step == Step.CREATE_KEY || step == Step.RESET_KEY;
        if (second) back();
        int message = switch (reason) {
            case "invalid_code" -> second ? R.string.ElsewireTotpFailed : R.string.ElsewireInvalidCode;
            case "invalid_credentials" -> key ? R.string.ElsewireKeyInvalid : R.string.ElsewireInvalidCredentials;
            case "username_taken" -> R.string.UsernameInUse;
            case "account_exists" -> R.string.ElsewireAccountExists;
            case "rate_limited" -> R.string.ElsewireRateLimited;
            case "invalid_request", "invalid_email" -> key ? R.string.ElsewireInvalidFields : R.string.ElsewireInvalidDetails;
            case "invalid_server" -> R.string.ElsewireInvalidServer;
            case "invalid_state" -> R.string.ElsewireAccountError;
            case "conflict", "unauthenticated" -> R.string.ElsewireConflict;
            case "storage" -> R.string.ElsewireStorageError;
            case "file" -> R.string.ElsewireKeyFailed;
            default -> R.string.ElsewireConnectionError;
        };
        if (step == Step.SETUP || step == Step.RESET_KEY || step == Step.RESET_PASSWORD ||
                (step == Step.SECURITY && security != null)) {
            afterRefresh = message;
            refresh();
            return;
        }
        fail(message);
        if (step == Step.CREATE_KEY && !reason.equals("file")) error.append("\n" + getString(R.string.ElsewireKeyRetry));
    }

    private void cancel() {
        if (expiry != null) AndroidUtilities.cancelRunOnUIThread(expiry);
        expiry = null;
        if (flow != null) flow.cancel();
        flow = null;
        if (provider != null) provider.cancel();
        provider = null;
        picking = false;
        waiting = false;
        secret = "";
    }

    private void back() {
        if (step == Step.CREATE_KEY || step == Step.OPEN_KEY) {
            show(Step.METHODS);
        } else if (securityMode && (step == Step.EMAIL || step == Step.SECURITY || step == Step.SETUP ||
                step == Step.RESET_PASSWORD || step == Step.RESET_KEY)) {
            refresh();
        } else {
            cancel();
            show(Step.EMAIL);
        }
    }

    @Override public void onResume() {
        super.onResume();
        if (step == Step.SECURITY && security != null && !waiting && provider == null) refresh();
    }

    @Override public boolean isSwipeBackEnabled(android.view.MotionEvent event) {
        return !waiting && (securityMode ? step == Step.SECURITY : step == Step.EMAIL);
    }

    @Override public boolean onBackPressed(boolean invoked) {
        if (waiting) return false;
        if (securityMode ? step == Step.SECURITY : step == Step.EMAIL) return true;
        if (invoked) back();
        return false;
    }

    @Override public void onFragmentDestroy() {
        cancel();
        clearSecrets();
        if (secure != null) secure.detach();
        super.onFragmentDestroy();
    }
}

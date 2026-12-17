# Elsewire Android integration

Elsewire 0.7.0 adapts [Telegram Android](https://github.com/TelegramMessenger/Telegram-Android/tree/4a0740dc2a41e53bbb563eee9dafdcf3999bb8d7) for a single self-hosted instance. It uses a separate application ID, Elsewire artwork and instance-specific sign-in. The Android adapter maps profiles, direct messages, Secret Chats, voice calls, document transfers, groups and channels to [libelsewire](https://github.com/elsewire/libelsewire). Use synthetic accounts and test files on a private server.

## Build the standalone app

Use Linux x86_64, JDK 17 for Gradle, Gradle 9.9.2, Android Gradle Plugin 9.5.2, API 36 with Build Tools 36.0.0, CMake 3.22.1 and the NDK versions below. Check out the exact gitlinks. Place the matching libelsewire and protocol repositories beside this checkout. Install Rust 1.100.1, the arm64 and x86_64 Android standard libraries, a host linker and protoc. Use isolated build directories and no operator credentials.

```sh
git submodule update --init --depth 1
rustup target add aarch64-linux-android x86_64-linux-android
export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/30.0.16248370"
./elsewire/build-native.sh
gradle --no-daemon --max-workers=3 :TMessagesProj_AppStandalone:assembleAfatStandalone
```

The NDK for the existing CMake build is 27.2.12479018. The included Media3 build also needs 28.2.13676358. The Rust bridge uses NDK 30.0.16248370 and API 26. The standalone task builds an unsigned non-debuggable APK. Sign it outside the build environment with a key you control. Use assembleAfatDebug for a separate development install with an SDK debug key. No Telegram signing material or service credentials are required. Both Android modules target arm64-v8a and x86_64. For an emulator-only incremental build add `-Pandroid.injected.build.abi=x86_64`. Check the packaged libraries before testing on a physical device. Keep your own development signing identity between builds if in-place updates are required. A new debug key will not update an existing installation.

## Sign-in and recovery

Enter the HTTPS origin of a trusted server. Local labs can use adb reverse and a loopback address. Email registration uses a six-digit code. Existing email sessions keep messaging access after an upgrade. To bind a new or upgraded email session to the device, open **Settings → Privacy & Security → Account security → Sign in again** and use your password. Existing servers without the new authentication protocol only support email.

To register without email, select **Key file or passkey → Create with key file**. Choose a username, display name and strong passphrase. Use the Android document picker to save the encrypted file in a trusted location. The app closes, reopens and checks the file before sending a signed registration request. If the connection drops after saving, try opening the file before creating a new account. Remove incomplete copies. Keep a backup separate from its passphrase.

On a second device, select the same server origin and **Key file or passkey → Open key file**. Enter the passphrase and choose the encrypted file. The Rust client unlocks it locally. A separate Android Keystore key proves possession of each bound device. Erasing app data or losing that key requires a new sign-in and a new trust period.

In **Account security**, sign in again within five minutes before adding an authenticator or passkey, or revoking a device. Scan the temporary QR code or enter its setup value, then submit a fresh six-digit code. Once enabled, the authenticator applies to every primary sign-in, including passkeys. After a rejected or expired sign-in code, start sign-in again. Passkeys require Android 9 or later, a compatible Credential Manager provider, an HTTPS server configured for its exact host and Android signing origin, and Digital Asset Links for the installed package and signing certificate. See the [server configuration](https://github.com/elsewire/standalone/tree/v0.4.0#passkeys). The loopback lab cannot exercise passkeys. Real provider compatibility is unverified.

Device trust starts at binding and takes 72 hours. A trusted device can request a credential reset if its session has more than 24 hours left. You can replace a password or account key, remove the authenticator or clear all passkeys. Finish in the same session after 24 hours and before the earlier of session expiry and 48 hours from the request. Another trusted device can cancel while the request is pending. Completing a reset signs out all devices and removes all device trust. There are no recovery codes or support overrides. Keep the initiating session open until the reset completes.

The app checks for security events separately from messages on foreground entry and about every 30 seconds while active. Open **Account security** to refresh the server clock, eligibility, pending reset and recent activity. Offline and closed apps cannot display immediate notices.

## Secret Chats

Use **Chats → More options → Secret Chats → New Secret Chat** on both devices. Each device generates a public card for its current session. Select **Copy my public card**, exchange cards in person or through an independent authenticated channel and compare the entire card. Enter the exact username, paste the other card and choose **Verify device**. Check the account ID and card before selecting **Confirm and pair**. Both sides must do this. A card identifies one device. The app cannot replace it during the session.

Open the paired entry from **Secret Chats** and check for **Secret Chat · End-to-end encrypted** before sending text. The limit is 4096 UTF-8 bytes. The app commits each queued message to the encrypted account snapshot before sending. If it stays **Pending**, select **Retry** on the same row, including after a restart. The app checks for new secret messages while a Secret Chat is open. It keeps these messages out of regular history and drafts.

Tap **New direct chats** to switch between Cloud and Secret on this device. Cloud is the initial default. Existing cloud conversations still open their cloud history. When both histories exist for one account, use **Secret Chats** to open the encrypted one. Groups, channels and documents remain server-readable.

Signing out, replacing the session or losing this device loses access. There is no key backup. The server sees routing metadata and can delay, drop or replay traffic. This preview requires trusted endpoints and a trusted way to exchange cards. It provides no forward secrecy, rollback protection or secure erasure. Use synthetic data.

## Foreground voice

Keep the same paired Secret Chat open on both devices. Tap **Call**, then **Answer** on the other device. Microphone permission is requested for those actions only. If Android blocks the prompt, check the microphone setting in the app permissions. Calls end on leaving, screen lock, sign-out or session expiry. The maximum duration is 30 minutes. Use headphones to limit echo.

**Encrypted · Relay** is the default. **Add voice contact** authorizes direct calls to the current pinned device for this visit only. Both sides must confirm before exchanging local IP addresses. Direct UDP needs compatible network paths. **Encrypted · Direct** indicates a working direct path. The server still handles signaling and liveness. An adb reverse tunnel carries TCP only, so separate emulator networks may require the relay even with mutual consent.

The adapter uses a dedicated thread for the native call and a separate audio loop. It handles mono PCM16 at 8 kHz in 40 ms frames. **Mute** discards microphone input and sends silence while playback continues. The adapter keeps no call history or audio files. There is no background call service, audio route selector or notification for missed calls.

## Groups and channels

In Chats, open **More options → Groups and Channels** to find private rooms on your instance. Use **New Group** or **New Channel** to create one. The same shortcuts are available under **New Message**. As the owner, select **Members → Add Member**, search by username and confirm the account ID. The account joins immediately without an invitation prompt. Owners can add someone again after they leave or are removed. New members can read the latest 64 visible posts. Membership is limited to 64 accounts per room and 64 rooms per account.

All group members can post. In channels, only owners and admins can post. Everyone can delete their own posts. Admins can also remove ordinary members and delete their posts. The owner can promote members, demote admins, remove anyone else and delete any post. Members and admins can open **Members** and confirm **Leave Group** or **Leave Channel**. The owner cannot leave. The operator can read messages. Removing an account blocks further access on every device but cannot erase existing copies.

The open room refreshes on resume and every three seconds after activity. Ten unchanged replies increase the interval to six seconds and twenty increase it to twelve seconds. Failed reads back off with jitter and respect the server retry delay. Room history is kept in memory. If the connection drops during creation or posting, submit the unchanged text again on the same screen to reuse the request ID. Leaving that screen or restarting the app discards the retry ID. Check recent activity before resubmitting in that case.

## Document transfers

The paperclip in a direct chat opens Android's document picker. Choosing one file queues it immediately with an empty caption. Images, audio and video use the same document path. There are no inline previews. A second session receives the message metadata through foreground synchronization. Tap an attachment to choose a save destination.

The account worker stages uploads in an app-private directory excluded from Android backup. Allow space for a full copy. The session snapshot is encrypted, but the staged files are plaintext. Pending uploads retain their copy across restarts. Downloads use a temporary private file until the Rust client verifies its length and SHA-256 digest. The adapter then copies the file to the selected document provider. If that final copy fails, the destination may be empty or incomplete. Remove the partial copy and try again.

Use nonempty files of up to 2,000,000,000 bytes. The server can set a lower limit and enforces a sender quota. If a transfer fails, check the file size, available storage, document provider permissions and server limits. The instance operator can read attachments.

## Runtime boundaries

Upgrade every client before sending files. A 0.1.0 client rejects empty message text, which can block catch-up. The Rust client upgrades older snapshots when it next writes a full snapshot. This change is one-way.

A separate serial worker per account persists encrypted state before it submits a direct message. The active client polls every three seconds after activity. After ten and twenty quiet responses the interval increases to six and twelve seconds. Foreground entry and successful sends resume fast polling. Receipt processing and multi-page catch-up continue immediately. Network failures back off exponentially with jitter and respect the server retry delay. Server acceptance and delivery are separate events. Delivery does not generate a Telegram read receipt.

The Java RPC adapter handles the supported operations locally and delegates networking to Rust. Unimplemented operations return an error. Telegram's MTProto initialization and push registration are disabled. The original interface still contains controls for features outside the first release. No claim is made about the behavior of every bundled third-party SDK. Keep tests restricted to synthetic accounts.

The native client can represent 64-bit server IDs. This adaptation currently refuses direct message identifiers above the positive signed 32-bit range used by the stock message database. A separate local identifier mapping is required before crossing that limit.

## Review

Keep the original copyright notices and licenses. Include source for the fork and linked modifications when distributing under applicable licenses. Inventory third-party assets, archives and submodules separately. Before publishing, verify permissions, network destinations, logs, storage, backup behavior and the distinction between local session removal and remote account deletion.

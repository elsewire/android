<img align="right" width="92" alt="Elsewire app icon" src="overlay/TMessagesProj_AppStandalone/src/main/res/mipmap-nodpi/elsewire_app.png">

# Elsewire for Android

**0.7.0 · Voice calls**

Choose a server, sign up by email or with an encrypted key file and exchange direct messages and files or start a private group. Built by **Zero HQ** for self-hosted instances. This source preview includes no public APK or hosted server.

[Run a server](https://github.com/elsewire/standalone) · [Rust client](https://github.com/elsewire/libelsewire) · [Wire format](https://github.com/elsewire/protocol) · [Report a vulnerability](https://github.com/elsewire/android/security/advisories/new)

## Try a conversation

Use two disposable Android 15 emulators with the build below and an isolated [Standalone](https://github.com/elsewire/standalone) instance. The operator can read cloud messages, files, groups and channels. Keep tests to synthetic data. Use HTTPS beyond loopback.

1. Run `adb -s SERIAL reverse tcp:18080 tcp:18080` for each emulator. Open the app and enter `http://127.0.0.1:18080`. Register two test accounts using the [local mailbox](http://127.0.0.1:18025) for codes.
2. Search for the other username and send a message. Tap the **paperclip** and choose one file in the Android document picker. Selecting a file starts the send. Photos and videos appear as documents, without inline previews.
3. Bring the recipient app to the foreground. Tap the attachment and choose where to save it. A delivery confirmation means the message reached a recipient session. The file downloads only on request.
4. To check synchronization, sign in to either account on another emulator. Open the conversation and save the same file. Each session catches up independently.

## Secret Chats

For end-to-end encrypted direct text, use two trusted devices with different accounts on the same 0.7.0 instance. Follow these steps on **both** devices.

1. Open **Chats → More options → Secret Chats → New Secret Chat**. Select **Copy my public card**. Exchange cards in person or through an independently authenticated channel. A cloud message alone cannot verify the other device.
2. Enter the exact username, paste the other card and tap **Verify device**. Check the account ID and the entire card with your contact before choosing **Confirm and pair**.
3. Open the paired chat and look for **Secret Chat · End-to-end encrypted**. Send up to 4,096 UTF-8 bytes. Keep the chat open for updates. Use **Retry** on a pending message after reconnecting. **Accepted by server** confirms storage only.

**New direct chats** changes the default on this device. Cloud is initially selected. Existing cloud history still opens normally. When both histories exist, choose **Secret Chats** for the separate encrypted conversation.

Keys, pending sends and history stay in the local account snapshot encrypted with Android Keystore protection. Each pairing lasts for one login, up to 30 days. Signing out, signing in again, expiry or losing the device ends access. Account recovery cannot restore it. Changing a paired device requires fresh sessions and new cards on both sides.

The operator sees account and mailbox IDs, request IDs, sizes and timing. This preview has no external security audit, forward secrecy, rollback protection or secure erasure guarantee.

## Voice calls

Keep the paired Secret Chat open on both devices. Tap **Call** on one and **Answer** or **Decline** on the other. Allow microphone access when prompted. Capture starts only when connected. **Mute** releases the microphone and sends silence while playback continues. **Unmute** reopens the microphone. Tap **Hang up** to end. Leaving the chat, locking the screen or switching apps ends the call. Calls last up to 30 minutes.

The subtitle shows **Encrypted · Relay** when encrypted audio passes through your server. To try a direct connection, choose **Add voice contact** on both devices before calling. Only mutual consent lets the devices exchange local IP addresses and ports. Pairing alone never enables it. **Encrypted · Direct** indicates a verified UDP path. The app still checks in with the server and returns audio to the relay if that path fails. Choose **Remove voice contact** or leave the chat to clear your choice.

With HTTPS, direct calls require reachable private IPv4 addresses with matching first three octets. HTTP labs use loopback. Expect the relay across separate emulators because `adb reverse` forwards only the gateway connection.

Use headphones and keep both screens awake. Slow links can interrupt the 8 kHz mono audio. There is no background ringing. If a call fails, check microphone permission, return to the same paired chat on both devices and try again.

## Groups and channels

In Chats, open **More options → Groups and Channels**. Choose **New Group** for a discussion or **New Channel** for announcements from the owner and admins. Both support text only.

Open **Members → Add Member**, search by username and confirm the account ID. The account joins immediately and can read up to 64 recent posts. Members and admins can leave from **Members**. The owner stays and can add former members again without approval.

Room history refreshes while you view it. If a post fails offline, retry the same text on the same screen. After reopening the room, check for the post before sending again. See [moderation and retry behavior](overlay/elsewire/README.md#groups-and-channels).

## Protect your account

For signup without email, choose **Key file or passkey → Create with key file**. Back up the encrypted file separately from its passphrase. Choose **Open key file** on a second device at the same server address. The file unlocks locally. It cannot restore a lost authenticator by itself.

After a [server upgrade from 0.2.0](https://github.com/elsewire/standalone/tree/v0.3.0#upgrade-from-020), existing sessions can still chat. Open **Settings → Privacy & Security → Account security → Sign in again** to bind an email session to the device. Here you can add an authenticator, review recent activity and revoke devices. Passkeys require a [configured HTTPS server](https://github.com/elsewire/standalone/tree/v0.7.0#passkeys) and a compatible Android provider.

**Prepare a second device before losing access.** Trust takes 72 hours after binding. A reset takes another 24 hours and requires the initiating session to stay valid. See the [recovery instructions](overlay/elsewire/README.md#sign-in-and-recovery) for deadlines and cancellation.

This preview has no federation or production push. Some inherited controls are visible before their services are available. Never enter credentials for another service.

## Build from source

Use Linux x86_64 with JDK 17, Gradle 9.9.2, Rust 1.100.1, a host C/C++ toolchain and protoc 3.21.12. Install Android SDK 36, Build Tools 36.0.0, CMake 3.22.1 and NDKs 27.2.12479018, 28.2.13676358 and 30.0.16248370. Set `ANDROID_HOME` to that SDK. The three NDKs build the existing native client, Media3 and Rust respectively.

Start in an empty directory. The preparation script creates a sibling checkout named `client-android` and refuses to replace it.

```sh
git clone --branch v0.7.0 https://github.com/elsewire/protocol.git
git clone --branch v0.7.0 https://github.com/elsewire/libelsewire.git
git clone --branch v0.7.0 https://github.com/elsewire/android.git
./android/prepare.sh
cd client-android
rustup target add aarch64-linux-android x86_64-linux-android
export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/30.0.16248370"
./elsewire/build-native.sh
gradle --no-daemon --max-workers=3 :TMessagesProj_AppStandalone:assembleAfatDebug
```

Install the debug APK on a test emulator with `adb -s SERIAL install -t PATH_TO_APK`. If a dependency is missing, run `git submodule status` in the checkout and verify the 28 pinned entries. See the [integration notes](overlay/elsewire/README.md) for runtime limits.

For a non-debuggable package use `:TMessagesProj_AppStandalone:assembleAfatStandalone`. It produces an unsigned APK for ARM64 and x86_64, minimum API 26, with `versionCode` 79 for 0.7.0. Sign outside Gradle with your own identity. Preserve the same signer for future updates. Debug installations use a different key. Use separate disposable devices to avoid losing existing data.

## Source layout and attribution

[prepare.sh](prepare.sh) checks out the original [Telegram Android 13.4.6 history](https://github.com/TelegramMessenger/Telegram-Android/tree/4a0740dc2a41e53bbb563eee9dafdcf3999bb8d7). [integration.patch](integration.patch) contains the text changes to that exact revision. [overlay](overlay) supplies the client adapter, account security flows, localizations, artwork and standalone configuration. This preserves the upstream history without duplicating its binary dependencies here.

For a change, edit the prepared checkout and submit the corresponding overlay files or patch with a test case. Use synthetic data in reports. Never include a keystore, an APK or service credentials in a pull request.

The Android fork retains its [GPL license](LICENSE), original notices and third-party terms. Elsewire is independent of Telegram. Elsewire branding is reserved. Original documentation is [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/).

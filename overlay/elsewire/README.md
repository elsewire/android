# Elsewire Android integration

Elsewire 0.2.0 adapts [Telegram Android](https://github.com/TelegramMessenger/Telegram-Android/tree/4a0740dc2a41e53bbb563eee9dafdcf3999bb8d7) for a single self-hosted instance. It uses a separate application ID, Elsewire artwork and an email sign-in flow. The Android adapter maps profiles, direct messages and document transfers to [libelsewire](https://github.com/elsewire/libelsewire). Use synthetic accounts and test files on a private server.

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

## Document transfers

The paperclip in a direct chat opens Android's document picker. Choosing one file queues it immediately with an empty caption. Images, audio and video use the same document path. There are no inline previews. A second session receives the message metadata through foreground synchronization. Tap an attachment to choose a save destination.

The account worker stages uploads in an app-private directory excluded from Android backup. Allow space for a full copy. The session snapshot is encrypted, but the staged files are plaintext. Pending uploads retain their copy across restarts. Downloads use a temporary private file until the Rust client verifies its length and SHA-256 digest. The adapter then copies the file to the selected document provider. If that final copy fails, the destination may be empty or incomplete. Remove the partial copy and try again.

Use nonempty files of up to 2,000,000,000 bytes. The server can set a lower limit and enforces a sender quota. If a transfer fails, check the file size, available storage, document provider permissions and server limits. The instance operator can read attachments.

## Runtime boundaries

Upgrade every client before sending files. A 0.1.0 client rejects empty message text, which can block catch-up. The Rust client upgrades older snapshots when it next writes a full snapshot. This change is one-way.

The login fragment accepts a trusted server origin, a verification code, an email address, a password, a username and a display name. Local labs can use adb reverse and a loopback address. A separate serial worker per account persists encrypted state before it submits a message. The active client polls every three seconds after activity. After ten and twenty quiet responses the interval increases to six and twelve seconds. Foreground entry and successful sends resume fast polling. Receipt processing and multi-page catch-up continue immediately. Network failures back off exponentially with jitter and respect the server retry delay. Server acceptance and delivery are separate events. Delivery does not generate a Telegram read receipt.

The Java RPC adapter handles the supported operations locally and delegates networking to Rust. Unimplemented operations return an error. Telegram's MTProto initialization and push registration are disabled. The original interface still contains controls for features outside the first release. No claim is made about the behavior of every bundled third-party SDK. Keep tests restricted to synthetic accounts.

The native client can represent 64-bit server IDs. This adaptation currently refuses message identifiers above the positive signed 32-bit range used by the stock message database. A separate local identifier mapping is required before crossing that limit.

## Review

Keep the original copyright notices and licenses. Include source for the fork and linked modifications when distributing under applicable licenses. Inventory third-party assets, archives and submodules separately. Before publishing, verify permissions, network destinations, logs, storage, backup behavior and the distinction between local session removal and remote account deletion.

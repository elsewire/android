# Elsewire Android integration

This checkout preserves the Telegram Android fork at upstream 4a0740dc2a41e53bbb563eee9dafdcf3999bb8d7. The app label and bundled product strings use Elsewire. The default launcher uses the supplied Elsewire artwork, including a monochrome adaptive layer. Presentation edits are limited to the email flow, product identity, support and invite copy, and related local paths. ElsewireEmailActivity follows the original email controls and theme. The client uses its own Android application ID. The Awakening source preview is intended for testing against a private instance with synthetic accounts.

## Build the standalone app

Use Linux x86_64, JDK 17 for Gradle, Gradle 9.9.2, Android Gradle Plugin 9.5.2, API 36 with Build Tools 36.0.0, CMake 3.22.1 and the NDK versions below. Check out the exact gitlinks. Place the matching libelsewire and protocol repositories beside this checkout. Install Rust 1.100.1, the arm64 and x86_64 Android standard libraries, a host linker and protoc. Use isolated build directories and no operator credentials.

```sh
git submodule update --init --depth 1
export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/30.0.16248370"
./elsewire/build-native.sh
gradle --no-daemon --max-workers=3 :TMessagesProj_AppStandalone:assembleAfatStandalone
```

The NDK for the existing CMake build is 27.2.12479018. The included Media3 build also needs 28.2.13676358. The Rust bridge uses NDK 30.0.16248370 and API 26. The standalone task builds an unsigned non-debuggable APK. Sign it outside the build environment with a key you control. Use assembleAfatDebug for a separate development install with an SDK debug key. No Telegram signing material or service credentials are required. Both Android modules target arm64-v8a and x86_64. For an emulator-only incremental build add `-Pandroid.injected.build.abi=x86_64`. Check the packaged libraries before testing on a physical device. Keep your own development signing identity between builds if in-place updates are required. A new debug key will not update an existing installation.

## Runtime boundaries

The login fragment accepts a trusted server origin, a verification code, an email address, a password, a username and a display name. Local labs can use adb reverse and a loopback address. A separate serial worker per account persists encrypted state before it submits a message. The active client polls every three seconds after activity. After ten and twenty quiet responses the interval increases to six and twelve seconds. Foreground entry and successful sends resume fast polling. Receipt processing and multi-page catch-up continue immediately. Network failures back off exponentially with jitter and respect the server retry delay. Server acceptance and delivery are separate events. Delivery does not generate a Telegram read receipt.

The Java RPC adapter handles the supported operations locally and delegates networking to Rust. Unimplemented operations return an error. Telegram's MTProto initialization and push registration are disabled. The original interface still contains controls for features outside the first release. No claim is made about the behavior of every bundled third-party SDK. Keep tests restricted to synthetic accounts.

The native client can represent 64-bit server IDs. This adaptation currently refuses message identifiers above the positive signed 32-bit range used by the stock message database. A separate local identifier mapping is required before crossing that limit.

## Review

Keep the original copyright notices and licenses. Include source for the fork and linked modifications when distributing under applicable licenses. Inventory third-party assets, archives and submodules separately. Before publishing, verify permissions, network destinations, logs, storage, backup behavior and the distinction between local session removal and remote account deletion.

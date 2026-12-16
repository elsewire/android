<img align="right" width="92" alt="Elsewire app icon" src="overlay/TMessagesProj_AppStandalone/src/main/res/mipmap-nodpi/elsewire_app.png">

# Elsewire for Android

**Awakening · 0.1.0 source preview**

Choose a server, set up a profile with email and exchange direct messages. Built by **Zero HQ** for self-hosted instances.

[Run a server](https://github.com/elsewire/standalone) · [Rust client](https://github.com/elsewire/libelsewire) · [Wire format](https://github.com/elsewire/protocol) · [Report a vulnerability](https://github.com/elsewire/android/security/advisories/new)

## Try a conversation

Use two disposable Android 15 emulators and an isolated [Standalone](https://github.com/elsewire/standalone) instance. Run `adb -s SERIAL reverse tcp:18080 tcp:18080` for each emulator. Open the app and enter `http://127.0.0.1:18080`. Pick two synthetic addresses and retrieve their codes from the [local mailbox](http://127.0.0.1:18025). Search for the other username, send a message and reply.

The operator can read messages. This preview has no end-to-end encryption, federation or production push. Some inherited controls are visible before their services are available. Never enter credentials for another service. Use HTTPS beyond loopback.

## Build from source

Use Linux x86_64 with JDK 17, Gradle 9.9.2, Rust 1.100.1, a host C/C++ toolchain and protoc 3.21.12. Install Android SDK 36, Build Tools 36.0.0, CMake 3.22.1 and NDKs 27.2.12479018, 28.2.13676358 and 30.0.16248370. Set `ANDROID_HOME` to that SDK. The three NDKs build the existing native client, Media3 and Rust respectively.

Start in an empty directory. The preparation script creates a sibling checkout named `client-android` and refuses to replace it.

```sh
git clone https://github.com/elsewire/protocol.git
git clone https://github.com/elsewire/libelsewire.git
git clone https://github.com/elsewire/android.git
./android/prepare.sh
cd client-android
rustup target add aarch64-linux-android x86_64-linux-android
export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/30.0.16248370"
./elsewire/build-native.sh
gradle --no-daemon --max-workers=3 :TMessagesProj_AppStandalone:assembleAfatDebug
```

Install the debug APK on a test emulator with `adb -s SERIAL install -t PATH_TO_APK`. If a dependency is missing, run `git submodule status` in the checkout and verify the 28 pinned entries. See the [integration notes](overlay/elsewire/README.md) for runtime limits.

For a non-debuggable package use `:TMessagesProj_AppStandalone:assembleAfatStandalone`. It produces an unsigned APK for ARM64 and x86_64, minimum API 26. Sign outside Gradle with your own identity. Preserve the same signer for future updates. Debug installations use a different key. Use separate disposable devices to avoid losing existing data.

## Source layout and attribution

[prepare.sh](prepare.sh) checks out the original [Telegram Android 13.4.6 history](https://github.com/TelegramMessenger/Telegram-Android/tree/4a0740dc2a41e53bbb563eee9dafdcf3999bb8d7). [integration.patch](integration.patch) contains the text changes to that exact revision. [overlay](overlay) supplies the client adapter, email flow, localizations, artwork and standalone configuration. This preserves the upstream history without duplicating its binary dependencies here.

For a change, edit the prepared checkout and submit the corresponding overlay files or patch with a test case. Use synthetic data in reports. Never include a keystore, an APK or service credentials in a pull request.

The Android fork retains its [GPL license](LICENSE), original notices and third-party terms. Elsewire is independent of Telegram. Elsewire branding is reserved. Original documentation is [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/).

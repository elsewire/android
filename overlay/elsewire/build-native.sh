#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/.."
ndk="${ANDROID_NDK_HOME:?Use NDK r30}/toolchains/llvm/prebuilt/linux-x86_64/bin"
out="${EW_JNI_OUT:-$PWD/TMessagesProj_AppStandalone/src/main/jniLibs}"
export CARGO_TARGET_DIR="${CARGO_TARGET_DIR:-$PWD/../libelsewire/target}"
# Keep compiler source locations useful without embedding operator paths.
export RUSTFLAGS="${RUSTFLAGS:-} --remap-path-prefix=$CARGO_TARGET_DIR=/build --remap-path-prefix=${CARGO_HOME:-$HOME/.cargo}=/cargo --remap-path-prefix=$(cd .. && pwd -P)=/src"
for pair in arm64-v8a:aarch64-linux-android x86_64:x86_64-linux-android; do
    abi=${pair%:*}
    target=${pair#*:}
    key=${target//-/_}
    cc="$ndk/${target}26-clang"
    env "CC_$key=$cc" "AR_$key=$ndk/llvm-ar" "CARGO_TARGET_${key^^}_LINKER=$cc" \
        cargo build --manifest-path ../libelsewire/Cargo.toml --release --locked --lib --target "$target"
    mkdir -p "$out/$abi"
    "$ndk/llvm-strip" --strip-unneeded -o "$out/$abi/libelsewire_client.so" "$CARGO_TARGET_DIR/$target/release/libelsewire_client.so"
    "$ndk/llvm-nm" -D --defined-only "$out/$abi/libelsewire_client.so" | grep 'Java_org_telegram_tgnet_elsewire_NativeBridge_call'
done

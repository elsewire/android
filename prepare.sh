#!/bin/sh
# Build the fork on top of the original history in a fresh sibling directory.
set -eu
cd "$(dirname "$0")"
root=$PWD
rev=4a0740dc2a41e53bbb563eee9dafdcf3999bb8d7
dst=../client-android
if [ -e "$dst" ] || [ -L "$dst" ]; then
    echo "Use a fresh parent directory. client-android already exists." >&2
    exit 1
fi
git clone --filter=blob:none --no-checkout https://github.com/TelegramMessenger/Telegram-Android.git "$dst"
cd "$dst"
git checkout -b elsewire "$rev"
test "$(git rev-parse HEAD)" = "$rev"
git apply --unidiff-zero --check "$root/integration.patch"
git apply --unidiff-zero "$root/integration.patch"
cp -R "$root/overlay/." .
# Only the standalone target is used. Keep third-party signing and service files out of builds.
rm -f TMessagesProj/config/release.keystore TMessagesProj/google-services.json TMessagesProj_App*/google-services.json
git submodule update --init --depth 1

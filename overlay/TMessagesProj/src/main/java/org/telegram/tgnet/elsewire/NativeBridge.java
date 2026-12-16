package org.telegram.tgnet.elsewire;

import java.util.concurrent.atomic.AtomicBoolean;

/** The native client owns all protocol operations, session state and retry identifiers. */
final class NativeBridge {
    static {
        System.loadLibrary("elsewire_client");
    }

    private NativeBridge() {}

    static native String call(String requestJson);
    static native String key(String requestJson, byte[] passphraseUtf8, byte[] encryptedFile, AtomicBoolean stopping);
    static native String transfer(String requestJson, AtomicBoolean stopping);
}

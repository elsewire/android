package org.telegram.tgnet.elsewire;

/** The native client owns all protocol operations, session state and retry identifiers. */
final class NativeBridge {
    static {
        System.loadLibrary("elsewire_client");
    }

    private NativeBridge() {}

    static native String call(String requestJson);
}

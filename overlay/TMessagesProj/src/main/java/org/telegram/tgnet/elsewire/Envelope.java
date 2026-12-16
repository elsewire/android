package org.telegram.tgnet.elsewire;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Session v1 stores a fresh 96-bit IV followed by authenticated ciphertext and a 128-bit tag. */
final class Envelope {
    private static final int IV_BYTES = 12;
    private static final int TAG_BYTES = 16;

    private Envelope() {}

    static byte[] seal(SecretKey key, String data) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key);
        byte[] iv = cipher.getIV();
        if (iv.length != IV_BYTES) throw new GeneralSecurityException("Unexpected IV size");
        byte[] ciphertext = cipher.doFinal(data.getBytes(StandardCharsets.UTF_8));
        return ByteBuffer.allocate(IV_BYTES + ciphertext.length).put(iv).put(ciphertext).array();
    }

    static String open(SecretKey key, byte[] sealed) throws GeneralSecurityException {
        if (sealed.length < IV_BYTES + TAG_BYTES) throw new GeneralSecurityException("Truncated session");
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BYTES * 8, sealed, 0, IV_BYTES));
        return new String(cipher.doFinal(sealed, IV_BYTES, sealed.length - IV_BYTES), StandardCharsets.UTF_8);
    }
}

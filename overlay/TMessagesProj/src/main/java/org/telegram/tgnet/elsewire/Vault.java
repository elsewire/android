package org.telegram.tgnet.elsewire;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.Arrays;

import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;

/** Accessed only from the client's serial worker. Backups and device transfers cannot move the key. */
final class Vault {
    private final String alias;
    private static final String STORE = "AndroidKeyStore";
    private final AtomicFile file;

    Vault(Context context, int account) {
        alias = "elsewire.session.v1." + account;
        file = new AtomicFile(new File(context.getNoBackupFilesDir(), alias));
    }

    String read() throws IOException, GeneralSecurityException {
        try {
            return Envelope.open(key(), file.readFully());
        } catch (java.io.FileNotFoundException e) {
            if (file.getBaseFile().exists()) throw e;
            return "";
        }
    }

    void write(String data) throws IOException, GeneralSecurityException {
        byte[] ciphertext = Envelope.seal(key(), data);
        FileOutputStream out = file.startWrite();
        try {
            out.write(ciphertext);
            out.getFD().sync();
            file.finishWrite(out);
        } catch (IOException e) {
            file.failWrite(out);
            throw e;
        }
        // AtomicFile.finishWrite() cannot report every rename failure. Never send
        // a queued message unless the committed file contains this exact snapshot.
        if (!Arrays.equals(ciphertext, file.readFully())) {
            throw new IOException("Session commit failed");
        }
    }

    void clear() throws IOException, GeneralSecurityException {
        file.delete();
        keyStore().deleteEntry(alias);
        if (file.getBaseFile().exists()) throw new IOException("Session deletion failed");
    }

    private static KeyStore keyStore() throws IOException, GeneralSecurityException {
        KeyStore store = KeyStore.getInstance(STORE);
        store.load(null);
        return store;
    }

    private SecretKey key() throws IOException, GeneralSecurityException {
        SecretKey existing = (SecretKey) keyStore().getKey(alias, null);
        if (existing != null) return existing;
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE);
        generator.init(new KeyGenParameterSpec.Builder(alias,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build());
        return generator.generateKey();
    }
}

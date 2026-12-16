package org.telegram.tgnet.elsewire;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;

/** Account-slot signing only. The portable key and the vault key have separate lifetimes. */
final class DeviceProof {
    private static final String STORE = "AndroidKeyStore";
    private final String alias;
    private final KeyStore store;

    DeviceProof(int account) throws Exception {
        alias = "elsewire.device.v1." + account;
        store = KeyStore.getInstance(STORE);
        store.load(null);
    }

    boolean matches(String binding) throws Exception {
        return !binding.isEmpty() && store.isKeyEntry(alias) && binding.equals(publicKey());
    }

    void delete() throws Exception {
        store.deleteEntry(alias);
    }

    String prepare(String binding, boolean primary) throws Exception {
        if (matches(binding)) return binding;
        if (!primary) throw new Session.Failure("conflict", 0);
        // An abandoned sign-in may have left a key in this slot. Only the key
        // committed alongside a session may carry device age into a new login.
        KeyPairGenerator generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, STORE);
        generator.initialize(new KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
                .setAlgorithmParameterSpec(new ECGenParameterSpec("secp256r1"))
                .setDigests(KeyProperties.DIGEST_SHA256).build());
        generator.generateKeyPair();
        return publicKey();
    }

    private String publicKey() throws Exception {
        ECPublicKey key = (ECPublicKey) store.getCertificate(alias).getPublicKey();
        byte[] point = AuthData.point(key.getW());
        return Base64.encodeToString(point, Base64.NO_WRAP);
    }

    String sign(String transcript) throws Exception {
        Signature signer = Signature.getInstance("SHA256withECDSA");
        signer.initSign((java.security.PrivateKey) store.getKey(alias, null));
        signer.update(Base64.decode(transcript, Base64.NO_WRAP));
        return Base64.encodeToString(signer.sign(), Base64.NO_WRAP);
    }
}

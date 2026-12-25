package com.example.smartcitydigibank;

import android.security.keystore.KeyProperties;
import android.security.keystore.KeyProtection;
import android.util.Base64;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.Arrays;

import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

final class SecurityGateway {
    private static final SecurityGateway INSTANCE = new SecurityGateway();
    private static final String ALGORITHM = "HmacSHA256";
    private static final String PREFIX = "smartcity.session.";

    private SecurityGateway() {}

    static SecurityGateway get() { return INSTANCE; }

    private KeyStore store() throws GeneralSecurityException, IOException {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        return store;
    }

    void importSessionKey(String id, String encodedKey) throws GeneralSecurityException, IOException {
        byte[] bytes = Base64.decode(encodedKey, Base64.DEFAULT);
        try {
            KeyStore.SecretKeyEntry entry = new KeyStore.SecretKeyEntry(new SecretKeySpec(bytes, ALGORITHM));
            store().setEntry(PREFIX + id, entry, new KeyProtection.Builder(KeyProperties.PURPOSE_SIGN)
                    .setDigests(KeyProperties.DIGEST_SHA256).build());
        } finally {
            Arrays.fill(bytes, (byte) 0);
        }
    }

    String sign(String keyId, CityApi.Command command) throws GeneralSecurityException, IOException {
        SecretKey key = (SecretKey) store().getKey(PREFIX + keyId, null);
        if (key == null) throw new GeneralSecurityException("Sign in again to restore the command key.");
        Mac mac = Mac.getInstance(ALGORITHM);
        mac.init(key);
        byte[] bytes = mac.doFinal(command.signedText().getBytes(StandardCharsets.UTF_8));
        char[] hex = new char[bytes.length * 2];
        String digits = "0123456789abcdef";
        for (int i = 0; i < bytes.length; i++) {
            hex[i * 2] = digits.charAt((bytes[i] & 0xff) >>> 4);
            hex[i * 2 + 1] = digits.charAt(bytes[i] & 0x0f);
        }
        return new String(hex);
    }

    void forget(String id) throws GeneralSecurityException, IOException {
        store().deleteEntry(PREFIX + id);
    }
}

package com.screenpact.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

final class SecureDeviceStore {
    private static final String KEYSTORE = "AndroidKeyStore";
    private static final String KEY_ALIAS = "screenpact_device_credentials";
    private static final String PREFS_NAME = "screenpact_secure_device";
    private static final String DEVICE_ID_KEY = "device_id";
    private static final String DEVICE_TOKEN_KEY = "device_token";
    private final SharedPreferences preferences;

    SecureDeviceStore(Context context) {
        preferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        SharedPreferences legacy = context.getSharedPreferences("screenpact_collector", Context.MODE_PRIVATE);
        String legacyToken = legacy.getString("device_token", null);
        if (getDeviceToken() == null && legacyToken != null && !legacyToken.isEmpty()) {
            String legacyId = legacy.getString("device_id", null);
            if (legacyId != null && !legacyId.isEmpty()) {
                setPairing(legacyId, legacyToken);
                legacy.edit().remove("device_id").remove("device_token").apply();
            }
        }
    }

    String getDeviceId() {
        return decrypt(preferences.getString(DEVICE_ID_KEY, null));
    }

    String getDeviceToken() {
        return decrypt(preferences.getString(DEVICE_TOKEN_KEY, null));
    }

    void setPairing(String deviceId, String deviceToken) {
        preferences.edit()
            .putString(DEVICE_ID_KEY, encrypt(deviceId))
            .putString(DEVICE_TOKEN_KEY, encrypt(deviceToken))
            .apply();
    }

    void clearPairing() {
        preferences.edit().remove(DEVICE_ID_KEY).remove(DEVICE_TOKEN_KEY).apply();
    }

    private SecretKey getOrCreateKey() throws Exception {
        KeyStore keyStore = KeyStore.getInstance(KEYSTORE);
        keyStore.load(null);
        if (keyStore.containsAlias(KEY_ALIAS)) {
            return ((KeyStore.SecretKeyEntry) keyStore.getEntry(KEY_ALIAS, null)).getSecretKey();
        }

        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE);
        generator.init(new KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setUserAuthenticationRequired(false)
            .build());
        return generator.generateKey();
    }

    private String encrypt(String value) {
        if (value == null || value.isEmpty()) return null;
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey());
            byte[] iv = cipher.getIV();
            byte[] ciphertext = cipher.doFinal(value.getBytes(StandardCharsets.UTF_8));
            byte[] payload = new byte[iv.length + ciphertext.length];
            System.arraycopy(iv, 0, payload, 0, iv.length);
            System.arraycopy(ciphertext, 0, payload, iv.length, ciphertext.length);
            return Base64.encodeToString(payload, Base64.NO_WRAP);
        } catch (Exception error) {
            throw new IllegalStateException("Could not secure device credentials", error);
        }
    }

    private String decrypt(String value) {
        if (value == null || value.isEmpty()) return null;
        try {
            byte[] payload = Base64.decode(value, Base64.NO_WRAP);
            byte[] iv = new byte[12];
            byte[] ciphertext = new byte[payload.length - iv.length];
            System.arraycopy(payload, 0, iv, 0, iv.length);
            System.arraycopy(payload, iv.length, ciphertext, 0, ciphertext.length);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), new GCMParameterSpec(128, iv));
            return new String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8);
        } catch (Exception error) {
            return null;
        }
    }
}

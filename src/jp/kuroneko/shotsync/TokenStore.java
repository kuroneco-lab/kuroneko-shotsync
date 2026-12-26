package jp.kuroneko.shotsync;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Encrypts refresh tokens with AES keys held in the AndroidKeyStore.
 * Only the Base64 ciphertext (IV + ciphertext) is stored in
 * SharedPreferences. Tokens are never logged or displayed.
 * OneDrive and Google Drive use separate keys/aliases.
 */
public class TokenStore {
    private static final String ALIAS_OD = "shotsync_od_key";
    private static final String ALIAS_GD = "shotsync_gd_key";
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int GCM_TAG_BITS = 128;

    private static SecretKey getOrCreateKey(String alias) throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        KeyStore.Entry entry = ks.getEntry(alias, null);
        if (entry instanceof KeyStore.SecretKeyEntry) {
            return ((KeyStore.SecretKeyEntry) entry).getSecretKey();
        }
        KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        kg.init(new KeyGenParameterSpec.Builder(alias,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build());
        return kg.generateKey();
    }

    private static String encryptWith(String alias, String plain) throws Exception {
        Cipher cipher = Cipher.getInstance(TRANSFORMATION);
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey(alias));
        byte[] iv = cipher.getIV();
        byte[] ct = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
        byte[] out = new byte[iv.length + ct.length];
        System.arraycopy(iv, 0, out, 0, iv.length);
        System.arraycopy(ct, 0, out, iv.length, ct.length);
        return Base64.encodeToString(out, Base64.NO_WRAP);
    }

    private static String decryptWith(String alias, String encoded) throws Exception {
        byte[] raw = Base64.decode(encoded, Base64.NO_WRAP);
        // GCM IV is 12 bytes as produced by the Android provider.
        byte[] iv = new byte[12];
        System.arraycopy(raw, 0, iv, 0, iv.length);
        byte[] ct = new byte[raw.length - iv.length];
        System.arraycopy(raw, iv.length, ct, 0, ct.length);
        Cipher cipher = Cipher.getInstance(TRANSFORMATION);
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(alias), new GCMParameterSpec(GCM_TAG_BITS, iv));
        return new String(cipher.doFinal(ct), StandardCharsets.UTF_8);
    }

    // OneDrive token (original API, unchanged behavior).
    public static String encrypt(String plain) throws Exception {
        return encryptWith(ALIAS_OD, plain);
    }

    public static String decrypt(String encoded) throws Exception {
        return decryptWith(ALIAS_OD, encoded);
    }

    // Google Drive token (v0.7).
    public static String encryptGd(String plain) throws Exception {
        return encryptWith(ALIAS_GD, plain);
    }

    public static String decryptGd(String encoded) throws Exception {
        return decryptWith(ALIAS_GD, encoded);
    }
}

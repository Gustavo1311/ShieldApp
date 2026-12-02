package com.shield.app.hal;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.security.KeyStore;
import java.security.SecureRandom;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Segredo de 32 bytes ligado a este aparelho.
 * Fica cifrado (AES-256-GCM) por uma chave que nunca sai do Android Keystore
 * (hardware/StrongBox quando disponivel). O nucleo deriva dele a chave do cofre,
 * entao o arquivo do cofre copiado para outro aparelho nao pode ser aberto.
 */
final class KeystoreSecret {
    private static final String ALIAS = "shield_device_master";
    private static final String PREFS = "shield_keystore";
    private static byte[] cached;

    private KeystoreSecret() {}

    static synchronized byte[] get(Context ctx) throws Exception {
        if (cached != null) return cached.clone();
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (!ks.containsAlias(ALIAS)) generateKey();
        SecretKey key = (SecretKey) ks.getKey(ALIAS, null);
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String blob = sp.getString("secret", null);
        byte[] secret;
        if (blob == null) {
            secret = new byte[32];
            new SecureRandom().nextBytes(secret);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, key);
            byte[] ct = c.doFinal(secret);
            String enc = Base64.encodeToString(c.getIV(), Base64.NO_WRAP) + ":" + Base64.encodeToString(ct, Base64.NO_WRAP);
            sp.edit().putString("secret", enc).commit();
        } else {
            String[] parts = blob.split(":");
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)));
            secret = c.doFinal(Base64.decode(parts[1], Base64.NO_WRAP));
        }
        cached = secret;
        return secret.clone();
    }

    private static void generateKey() throws Exception {
        KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        KeyGenParameterSpec.Builder b = new KeyGenParameterSpec.Builder(ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256);
        if (Build.VERSION.SDK_INT >= 28) {
            try {
                b.setIsStrongBoxBacked(true);
                kg.init(b.build());
                kg.generateKey();
                return;
            } catch (Exception strongBoxUnavailable) {
                b.setIsStrongBoxBacked(false);
            }
        }
        kg.init(b.build());
        kg.generateKey();
    }
}

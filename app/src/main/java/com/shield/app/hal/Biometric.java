package com.shield.app.hal;

import android.annotation.TargetApi;
import android.content.Context;
import android.content.SharedPreferences;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.os.Build;
import android.os.CancellationSignal;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyPermanentlyInvalidatedException;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.security.KeyStore;
import java.security.SecureRandom;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Fingerprint and face already registered on the phone. Keeps an encrypted random code; Shield OS
 * only knows its SHA-256 and decides whether to accept it.
 * STRONG: the Keystore key only decrypts after the biometrics, guaranteed by the hardware.
 * WEAK: also accepts the face Android considers less secure; only reopens a started session.
 */
public final class Biometric {
    public static final String STRONG = "strong", WEAK = "weak";
    public enum Status { OK, CANCELLED, NOT_ENROLLED, CHANGED, ERROR }

    public interface Done { void done(Status s, byte[] token, String message); }

    private Biometric() {}

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences("shield_bio", Context.MODE_PRIVATE); }

    private static String id(String user, String kind) { return "shield_bio_" + kind + "_" + user; }

    public static boolean supported(Context c, String kind) {
        if (kind.equals(STRONG)) return Build.VERSION.SDK_INT >= 28;
        return Build.VERSION.SDK_INT >= 30 && weakReady(c);
    }

    @TargetApi(30)
    private static boolean weakReady(Context c) {
        BiometricManager m = c.getSystemService(BiometricManager.class);
        return m != null && m.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK) == BiometricManager.BIOMETRIC_SUCCESS;
    }

    public static boolean on(Context c, String user, String kind) { return prefs(c).contains(id(user, kind)); }

    public static void forget(Context c, String user, String kind) {
        prefs(c).edit().remove(id(user, kind)).apply();
        try {
            KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
            ks.load(null);
            ks.deleteEntry(id(user, kind));
        } catch (Exception ignored) {
        }
    }

    public static void forgetAll(Context c) { prefs(c).edit().clear().commit(); }

    /** Creates and stores a new code. Only calls back with OK after the person is recognized. */
    @TargetApi(28)
    public static void enable(Context c, String user, String kind, String title, String cancel, Done cb) {
        byte[] token = new byte[32];
        new SecureRandom().nextBytes(token);
        Cipher cipher;
        try {
            KeyGenParameterSpec.Builder b = new KeyGenParameterSpec.Builder(id(user, kind), KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256);
            if (kind.equals(STRONG)) b.setUserAuthenticationRequired(true).setInvalidatedByBiometricEnrollment(true);
            KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
            kg.init(b.build());
            cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, kg.generateKey());
        } catch (Exception e) {
            // without a registered fingerprint (or without a screen lock) the Keystore refuses the key
            cb.done(Status.NOT_ENROLLED, null, e.getMessage());
            return;
        }
        prompt(c, kind, cipher, title, cancel, (s, x, m) -> {
            if (s != Status.OK) {
                forget(c, user, kind);
                cb.done(s, null, m);
                return;
            }
            try {
                String enc = Base64.encodeToString(cipher.doFinal(token), Base64.NO_WRAP);
                prefs(c).edit().putString(id(user, kind), Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP) + ":" + enc).apply();
                cb.done(Status.OK, token, null);
            } catch (Exception e) {
                forget(c, user, kind);
                cb.done(Status.ERROR, null, e.getMessage());
            }
        });
    }

    @TargetApi(28)
    public static void unlock(Context c, String user, String kind, String title, String cancel, Done cb) {
        Cipher cipher;
        byte[] data;
        try {
            String[] p = prefs(c).getString(id(user, kind), "").split(":");
            data = Base64.decode(p[1], Base64.NO_WRAP);
            KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
            ks.load(null);
            cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, (SecretKey) ks.getKey(id(user, kind), null), new GCMParameterSpec(128, Base64.decode(p[0], Base64.NO_WRAP)));
        } catch (Exception e) {
            boolean changed = e instanceof KeyPermanentlyInvalidatedException;
            forget(c, user, kind);
            cb.done(changed ? Status.CHANGED : Status.ERROR, null, e.getMessage());
            return;
        }
        prompt(c, kind, cipher, title, cancel, (s, x, m) -> {
            if (s != Status.OK) {
                cb.done(s, null, m);
                return;
            }
            try {
                cb.done(Status.OK, cipher.doFinal(data), null);
            } catch (Exception e) {
                cb.done(Status.ERROR, null, e.getMessage());
            }
        });
    }

    /** Only confirms who is using the phone now (fingerprint, face or the phone's PIN), without keys: Véu asks it to
     * unlock. NOT_ENROLLED when the phone has no way to confirm (Android 8 has no prompt). */
    @SuppressWarnings("deprecation")
    public static void confirm(Context c, String title, String cancel, Done cb) {
        if (Build.VERSION.SDK_INT < 28) {
            cb.done(Status.NOT_ENROLLED, null, null);
            return;
        }
        BiometricPrompt.Builder b = new BiometricPrompt.Builder(c).setTitle(title);
        if (Build.VERSION.SDK_INT >= 30)
            b.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK | BiometricManager.Authenticators.DEVICE_CREDENTIAL);
        else if (Build.VERSION.SDK_INT == 29) b.setDeviceCredentialAllowed(true);
        else b.setNegativeButton(cancel, c.getMainExecutor(), (d, w) -> cb.done(Status.CANCELLED, null, null));
        BiometricPrompt.AuthenticationCallback r = new BiometricPrompt.AuthenticationCallback() {
            @Override
            public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult x) { cb.done(Status.OK, null, null); }

            @Override
            public void onAuthenticationError(int code, CharSequence m) {
                boolean none = code == BiometricPrompt.BIOMETRIC_ERROR_NO_BIOMETRICS || code == BiometricPrompt.BIOMETRIC_ERROR_HW_NOT_PRESENT ||
                        code == BiometricPrompt.BIOMETRIC_ERROR_HW_UNAVAILABLE || (Build.VERSION.SDK_INT >= 29 && code == BiometricPrompt.BIOMETRIC_ERROR_NO_DEVICE_CREDENTIAL);
                cb.done(none ? Status.NOT_ENROLLED : Status.CANCELLED, null, null);
            }
        };
        try {
            b.build().authenticate(new CancellationSignal(), c.getMainExecutor(), r);
        } catch (RuntimeException e) {  // a phone without any lock at all
            cb.done(Status.NOT_ENROLLED, null, null);
        }
    }

    @TargetApi(30)
    private static void prompt(Context c, String kind, Cipher cipher, String title, String cancel, Done cb) {
        BiometricPrompt.Builder b = new BiometricPrompt.Builder(c).setTitle(title)
                .setNegativeButton(cancel, c.getMainExecutor(), (d, w) -> cb.done(Status.CANCELLED, null, null));
        if (Build.VERSION.SDK_INT >= 29) b.setConfirmationRequired(false);
        if (Build.VERSION.SDK_INT >= 30)
            b.setAllowedAuthenticators(kind.equals(STRONG) ? BiometricManager.Authenticators.BIOMETRIC_STRONG : BiometricManager.Authenticators.BIOMETRIC_WEAK);
        BiometricPrompt.AuthenticationCallback r = new BiometricPrompt.AuthenticationCallback() {
            @Override
            public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult x) { cb.done(Status.OK, null, null); }

            @Override
            public void onAuthenticationError(int code, CharSequence m) {
                boolean quiet = code == BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED || code == BiometricPrompt.BIOMETRIC_ERROR_CANCELED;
                boolean none = code == BiometricPrompt.BIOMETRIC_ERROR_NO_BIOMETRICS;
                cb.done(none ? Status.NOT_ENROLLED : quiet ? Status.CANCELLED : Status.ERROR, null, quiet ? null : String.valueOf(m));
            }
        };
        if (kind.equals(STRONG)) b.build().authenticate(new BiometricPrompt.CryptoObject(cipher), new CancellationSignal(), c.getMainExecutor(), r);
        else b.build().authenticate(new CancellationSignal(), c.getMainExecutor(), r);
    }
}

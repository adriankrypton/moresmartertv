package com.adrian.tvhome;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Credentials store (Homematic IP token, Bosch client certificate, device addresses).
 * Each entry is a file in the app's private storage, encrypted with AES-GCM under a key that
 * lives in the Android Keystore and never leaves the device. Nothing secret is packed into the
 * APK any more; entries arrive through {@link SecretsImport} (adb only).
 */
final class Vault {
    static final String HMIP = "hmip.json", BOSCH_P12 = "bosch-client.p12", HOME = "home.json";
    private static final String ALIAS = "tvhome-vault";

    private Vault() { }

    private static File dir(Context c) {
        File d = new File(c.getFilesDir(), "vault");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    private static synchronized SecretKey key() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (!ks.containsAlias(ALIAS)) {
            KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
            kg.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build());
            kg.generateKey();
        }
        return (SecretKey) ks.getKey(ALIAS, null);
    }

    static synchronized void put(Context c, String name, byte[] data) throws Exception {
        Cipher ci = Cipher.getInstance("AES/GCM/NoPadding");
        ci.init(Cipher.ENCRYPT_MODE, key());
        byte[] iv = ci.getIV();
        byte[] ct = ci.doFinal(data);
        File tmp = new File(dir(c), name + ".tmp"), out = new File(dir(c), name);
        try (FileOutputStream fo = new FileOutputStream(tmp)) {
            fo.write(iv.length);
            fo.write(iv);
            fo.write(ct);
        }
        if (!tmp.renameTo(out)) throw new IllegalStateException("vault write failed");
    }

    /** The decrypted entry, or null when it does not exist or cannot be read. */
    static synchronized byte[] get(Context c, String name) {
        File f = new File(dir(c), name);
        if (!f.exists()) return null;
        try (InputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
            byte[] all = b.toByteArray();
            int ivLen = all[0] & 0xff;
            Cipher ci = Cipher.getInstance("AES/GCM/NoPadding");
            ci.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, all, 1, ivLen));
            return ci.doFinal(all, 1 + ivLen, all.length - 1 - ivLen);
        } catch (Exception e) {
            android.util.Log.w("TvHome", "vault entry " + name + " unreadable");
            return null;
        }
    }

    static String getString(Context c, String name) {
        byte[] b = get(c, name);
        return b == null ? null : new String(b, StandardCharsets.UTF_8);
    }

    static boolean has(Context c, String name) {
        return new File(dir(c), name).exists();
    }

    static synchronized void remove(Context c, String name) {
        new File(dir(c), name).delete();
    }
}

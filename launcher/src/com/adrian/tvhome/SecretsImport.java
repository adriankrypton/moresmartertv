package com.adrian.tvhome;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Base64;

import org.json.JSONObject;

import java.nio.charset.StandardCharsets;

/**
 * Receives credentials from the pairing scripts over adb, for example
 * {@code adb shell am broadcast -n com.adrian.tvhome/.SecretsImport --es hmip <base64 json>}
 * (launcher/pairing/push-secrets.py does this).
 * The manifest guards it with android.permission.DUMP, which the adb shell holds but no
 * normal app can get, so other apps can neither send nor fake these values.
 *
 * Extras, all Base64: {@code hmip} (JSON), {@code home} (JSON), {@code bosch_p12} (PKCS#12),
 * {@code clear} (comma-separated entry names to delete).
 */
public class SecretsImport extends BroadcastReceiver {
    /** Values travel Base64-encoded, so quotes and braces survive the adb shell. */
    private static String b64(String v) {
        return v == null ? null : new String(Base64.decode(v, Base64.DEFAULT), StandardCharsets.UTF_8);
    }

    @Override public void onReceive(Context c, Intent i) {
        StringBuilder done = new StringBuilder();
        try {
            String hmip = b64(i.getStringExtra("hmip"));
            if (hmip != null) {
                JSONObject o = new JSONObject(hmip);
                for (String k : new String[]{"sgtin", "clientAuth", "authToken", "urlREST"}) o.getString(k); // validate
                Vault.put(c, Vault.HMIP, hmip.getBytes(StandardCharsets.UTF_8));
                done.append(" hmip");
            }
            String home = b64(i.getStringExtra("home"));
            if (home != null) {
                new JSONObject(home); // validate
                Vault.put(c, Vault.HOME, home.getBytes(StandardCharsets.UTF_8));
                done.append(" home");
            }
            String p12 = i.getStringExtra("bosch_p12");
            if (p12 != null) {
                byte[] raw = Base64.decode(p12, Base64.DEFAULT);
                java.security.KeyStore ks = java.security.KeyStore.getInstance("PKCS12");
                ks.load(new java.io.ByteArrayInputStream(raw), Bosch.P12_PASSWORD); // validate
                Vault.put(c, Vault.BOSCH_P12, raw);
                done.append(" bosch");
            }
            String clear = i.getStringExtra("clear");
            if (clear != null) {
                for (String n : clear.split(",")) Vault.remove(c, n.trim());
                done.append(" cleared:").append(clear);
            }
            Config.reload();
            setResultCode(1);
            setResultData("OK" + done);
        } catch (Exception e) {
            setResultCode(0);
            // Only the type: messages of JSON errors can echo parts of the secret input
            setResultData("FEHLER: " + e.getClass().getSimpleName());
        }
    }
}

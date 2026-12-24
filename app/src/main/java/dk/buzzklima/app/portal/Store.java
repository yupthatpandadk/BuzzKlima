package dk.buzzklima.app.portal;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** All saved state. The portal session is encrypted with a key that never leaves the phone. */
final class Store {
    private static final String ALIAS = "portal_session";
    private final SharedPreferences p;

    Store(Context c) { p = c.getApplicationContext().getSharedPreferences("portal", Context.MODE_PRIVATE); }

    String get(String k, String def) { return p.getString(k, def); }
    void put(String k, String v) { p.edit().putString(k, v).apply(); }
    void remove(String... ks) { SharedPreferences.Editor e = p.edit(); for (String k : ks) e.remove(k); e.apply(); }

    JSONObject json(String k) {
        try { return new JSONObject(p.getString(k, "{}")); } catch (JSONException e) { return new JSONObject(); }
    }

    private static SecretKey key() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias(ALIAS)) return (SecretKey) ks.getKey(ALIAS, null);
        KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return g.generateKey();
    }

    synchronized void saveSession(String cookies) {
        if (cookies == null) { remove("session"); return; }
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, key());
            put("session", Base64.encodeToString(c.getIV(), Base64.NO_WRAP) + ":"
                    + Base64.encodeToString(c.doFinal(cookies.getBytes(StandardCharsets.UTF_8)), Base64.NO_WRAP));
        } catch (Exception e) { remove("session"); }
    }

    synchronized String session() {
        String s = get("session", null);
        if (s == null) return null;
        try {
            String[] a = s.split(":");
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, Base64.decode(a[0], Base64.NO_WRAP)));
            return new String(c.doFinal(Base64.decode(a[1], Base64.NO_WRAP)), StandardCharsets.UTF_8);
        } catch (Exception e) { return null; }
    }
}

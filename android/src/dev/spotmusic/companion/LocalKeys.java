package dev.spotmusic.companion;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.Locale;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

final class LocalKeys {
    private static final String ALIAS = "SpotMusic personal AI";

    static boolean has(Context context, URI origin, String provider) {
        return context.getSharedPreferences("credentials", 0).contains(slot(origin, provider));
    }

    static synchronized void save(Context context, URI origin, String provider, String value) throws Exception {
        if (value != null && !value.matches("[!-~]{8,300}")) throw new IllegalArgumentException("API 키 형식을 확인하세요.");
        write(context, slot(origin, provider), value);
    }

    static synchronized void write(Context context, String slot, String value) throws Exception {
        var prefs = context.getSharedPreferences("credentials", 0);
        if (value == null) {
            if (!prefs.edit().remove(slot).commit()) throw new IllegalStateException("키 삭제에 실패했습니다.");
            return;
        }
        var cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key(true));
        cipher.updateAAD(slot.getBytes(StandardCharsets.UTF_8));
        byte[] ciphertext = cipher.doFinal(value.getBytes(StandardCharsets.UTF_8));
        String encoded = Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP) + ":" + Base64.encodeToString(ciphertext, Base64.NO_WRAP);
        if (!prefs.edit().putString(slot, encoded).commit()) throw new IllegalStateException("키 저장에 실패했습니다.");
    }

    static synchronized String read(Context context, URI origin, String provider) throws Exception {
        return read(context, slot(origin, provider));
    }

    static synchronized String read(Context context, String slot) throws Exception {
        String encoded = context.getSharedPreferences("credentials", 0).getString(slot, "");
        if (encoded.isEmpty()) return "";
        String[] parts = encoded.split(":", -1);
        if (parts.length != 2) throw new IllegalStateException("키 형식이 올바르지 않습니다.");
        var cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key(false), new GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)));
        cipher.updateAAD(slot.getBytes(StandardCharsets.UTF_8));
        return new String(cipher.doFinal(Base64.decode(parts[1], Base64.NO_WRAP)), StandardCharsets.UTF_8);
    }

    private static SecretKey key(boolean create) throws Exception {
        var store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (store.containsAlias(ALIAS)) return (SecretKey) store.getKey(ALIAS, null);
        if (!create) throw new IllegalStateException("Android 키 저장소를 열 수 없습니다.");
        var generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build());
        return generator.generateKey();
    }

    private static String slot(URI origin, String provider) {
        if (!"https".equals(origin.getScheme()) || !(provider.equals("openai") || provider.equals("gemini")))
            throw new IllegalArgumentException("HTTPS 주소와 AI 제공자를 확인하세요.");
        int port = origin.getPort() == -1 ? 443 : origin.getPort();
        return origin.getHost().toLowerCase(Locale.ROOT) + ":" + port + ":" + provider;
    }
}

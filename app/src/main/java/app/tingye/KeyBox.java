package app.tingye;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.Key;
import java.security.KeyStore;
import java.util.Base64;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** 用 Android Keystore 里的 AES-256-GCM 密钥加密 Key。密钥本身不能导出，只在这台手机上有效。 */
final class KeyBox implements Keys.Box {
    private static final String STORE = "AndroidKeyStore";

    private static KeyStore store() throws Exception {
        KeyStore ks = KeyStore.getInstance(STORE);
        ks.load(null);
        return ks;
    }

    private static SecretKey secret(String alias, boolean create) throws Exception {
        Key k = store().getKey(alias, null);
        if (k instanceof SecretKey) return (SecretKey) k;
        if (!create) throw new GeneralSecurityException("没有密钥");
        KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE);
        g.init(new KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build());
        return g.generateKey();
    }

    @Override
    public String seal(String alias, String plain) throws Exception {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, secret(alias, true));
        byte[] ct = c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
        Base64.Encoder b = Base64.getEncoder();
        return "v1:" + b.encodeToString(c.getIV()) + ":" + b.encodeToString(ct);
    }

    @Override
    public String open(String alias, String sealed) throws Exception {
        String[] p = sealed.split(":");
        if (p.length != 3 || !"v1".equals(p[0])) throw new GeneralSecurityException("格式不对");
        Base64.Decoder b = Base64.getDecoder();
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, secret(alias, false), new GCMParameterSpec(128, b.decode(p[1])));
        return new String(c.doFinal(b.decode(p[2])), StandardCharsets.UTF_8);
    }

    @Override
    public void forget(String alias) {
        try {
            store().deleteEntry(alias);
        } catch (Exception ignored) {
        }
    }
}

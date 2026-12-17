package app.tingye;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Fish Audio 的 Key：只存在这台手机上，用 Android Keystore 里的密钥加密后保存（见 KeyBox）。
 * 诊断、日志、页面上只显示末 4 位。旧版明文保存的 Key 第一次读取时自动换成加密保存。
 */
final class Keys {
    /** 加密/解密的实现。正式运行用 KeyBox（Android Keystore），模拟测试可以换成假的。 */
    interface Box {
        String seal(String plain) throws Exception;

        String open(String sealed) throws Exception;

        void forget();
    }

    static final String ENC = "key_enc", OLD = "key";
    static Box box;
    /** 最近一次加密/解密出错的原因（给用户看的中文，不含 Key） */
    static volatile String lastError = "";
    private static String cache;
    private static boolean loaded;

    private Keys() {}

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("tingye", Context.MODE_PRIVATE);
    }

    private static Box box() {
        if (box == null) {
            try {
                box = (Box) Class.forName("app.tingye.KeyBox").getDeclaredConstructor().newInstance();
            } catch (Exception e) {
                lastError = "系统加密不可用";
            }
        }
        return box;
    }

    /** 当前保存的 Key；没有时返回 "" */
    static synchronized String get(Context c) {
        if (loaded) return cache;
        SharedPreferences p = prefs(c);
        String v = "";
        String enc = p.getString(ENC, "");
        if (!enc.isEmpty()) {
            try {
                v = box().open(enc);
            } catch (Exception e) {
                lastError = "之前保存的 Key 无法解开（可能换了手机或系统清除了密钥），请重新连接";
                v = "";
            }
        }
        String plain = p.getString(OLD, "");
        if (!plain.isEmpty()) {
            if (v.isEmpty()) v = plain;
            // 旧版明文保存：换成加密保存；换不了就先照旧用，不丢 Key
            cache = v;
            loaded = true;
            put(c, v);
            return cache;
        }
        cache = v;
        loaded = true;
        return v;
    }

    /** 保存新 Key：加密 → 解密核对 → 写入（同步写，确认写进去了才算成功）。失败时原来的 Key 不动。 */
    static synchronized boolean put(Context c, String key) {
        if (key == null || key.isEmpty()) return false;
        try {
            Box b = box();
            if (b == null) return false;
            String enc = b.seal(key);
            if (!key.equals(b.open(enc))) {
                lastError = "加密核对没通过";
                return false;
            }
            if (!prefs(c).edit().putString(ENC, enc).remove(OLD).commit()) {
                lastError = "手机存储写入失败（空间可能不够）";
                return false;
            }
            cache = key;
            loaded = true;
            lastError = "";
            return true;
        } catch (Exception e) {
            lastError = "系统加密出错（" + e.getClass().getSimpleName() + "）";
            return false;
        }
    }

    /** 断开连接：删掉保存的 Key 和加密用的密钥 */
    static synchronized boolean clear(Context c) {
        boolean ok = prefs(c).edit().remove(ENC).remove(OLD).commit();
        Box b = box();
        if (b != null) b.forget();
        cache = "";
        loaded = true;
        return ok;
    }

    /** 只显示末 4 位 */
    static String mask(String k) {
        if (k == null || k.isEmpty()) return "";
        return k.length() < 12 ? "••••" : "••••" + k.substring(k.length() - 4);
    }

    /** 给诊断看的保存方式 */
    static synchronized String how(Context c) {
        SharedPreferences p = prefs(c);
        if (!p.getString(ENC, "").isEmpty()) return "已加密保存（Android Keystore）";
        if (!p.getString(OLD, "").isEmpty()) return "旧版明文保存（" + (lastError.isEmpty() ? "等待转换" : lastError) + "）";
        return "未保存";
    }

    /** 模拟测试用：下次重新从存储读取 */
    static synchronized void reload() {
        loaded = false;
        cache = null;
    }
}

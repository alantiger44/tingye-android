package app.tingye;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * 云端服务的 Key（Fish Audio、DeepL）：只存在这台手机上，用 Android Keystore 里的密钥加密后保存（见 KeyBox）。
 * 诊断、日志、页面上只显示末 4 位。旧版明文保存的 Fish Key 第一次读取时自动换成加密保存。
 */
final class Keys {
    /** 加密/解密的实现。正式运行用 KeyBox（Android Keystore），模拟测试可以换成假的。alias = 每种 Key 各用一个系统密钥 */
    interface Box {
        String seal(String alias, String plain) throws Exception;

        String open(String alias, String sealed) throws Exception;

        void forget(String alias);
    }

    static Box box;
    /** Fish Audio 的 Key（沿用以前的存储位置） */
    static final Keys FISH = new Keys("key_enc", "key", "tingye.fish.key.v1");
    /** DeepL 的 Key（只接受免费版） */
    static final Keys DEEPL = new Keys("deepl_enc", "", "tingye.deepl.key.v1");

    final String enc, old, alias;
    /** 最近一次加密/解密出错的原因（给用户看的中文，不含 Key） */
    volatile String error = "";
    private String cache;
    private boolean loaded;

    private Keys(String enc, String old, String alias) {
        this.enc = enc;
        this.old = old;
        this.alias = alias;
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("tingye", Context.MODE_PRIVATE);
    }

    private static synchronized Box box() {
        if (box == null) {
            try {
                box = (Box) Class.forName("app.tingye.KeyBox").getDeclaredConstructor().newInstance();
            } catch (Exception e) {
                box = null;
            }
        }
        return box;
    }

    /** 当前保存的 Key；没有时返回 "" */
    synchronized String read(Context c) {
        if (loaded) return cache;
        SharedPreferences p = prefs(c);
        String v = "";
        String sealed = p.getString(enc, "");
        if (!sealed.isEmpty()) {
            try {
                Box b = box();
                if (b == null) throw new Exception("no box");
                v = b.open(alias, sealed);
            } catch (Exception e) {
                error = "之前保存的 Key 无法解开（可能换了手机或系统清除了密钥），请重新连接";
                v = "";
            }
        }
        String plain = old.isEmpty() ? "" : p.getString(old, "");
        if (!plain.isEmpty()) {
            if (v.isEmpty()) v = plain;
            // 旧版明文保存：换成加密保存；换不了就先照旧用，不丢 Key
            cache = v;
            loaded = true;
            write(c, v);
            return cache;
        }
        cache = v;
        loaded = true;
        return v;
    }

    /** 保存新 Key：加密 → 解密核对 → 写入（同步写，确认写进去了才算成功）。失败时原来的 Key 不动。 */
    synchronized boolean write(Context c, String key) {
        if (key == null || key.isEmpty()) return false;
        try {
            Box b = box();
            if (b == null) {
                error = "系统加密不可用";
                return false;
            }
            String s = b.seal(alias, key);
            if (!key.equals(b.open(alias, s))) {
                error = "加密核对没通过";
                return false;
            }
            SharedPreferences.Editor e = prefs(c).edit().putString(enc, s);
            if (!old.isEmpty()) e.remove(old);
            if (!e.commit()) {
                error = "手机存储写入失败（空间可能不够）";
                return false;
            }
            cache = key;
            loaded = true;
            error = "";
            return true;
        } catch (Exception e) {
            error = "系统加密出错（" + e.getClass().getSimpleName() + "）";
            return false;
        }
    }

    /** 断开连接：删掉保存的 Key 和加密用的密钥 */
    synchronized boolean erase(Context c) {
        SharedPreferences.Editor e = prefs(c).edit().remove(enc);
        if (!old.isEmpty()) e.remove(old);
        boolean ok = e.commit();
        Box b = box();
        if (b != null) b.forget(alias);
        cache = "";
        loaded = true;
        return ok;
    }

    /** 给诊断看的保存方式 */
    synchronized String storage(Context c) {
        SharedPreferences p = prefs(c);
        if (!p.getString(enc, "").isEmpty()) return "已加密保存（Android Keystore）";
        if (!old.isEmpty() && !p.getString(old, "").isEmpty()) return "旧版明文保存（" + (error.isEmpty() ? "等待转换" : error) + "）";
        return "未保存";
    }

    /** 模拟测试用：下次重新从存储读取 */
    synchronized void forgetCache() {
        loaded = false;
        cache = null;
    }

    // ---- Fish Audio 的 Key（以前的调用方式保留） ----

    static String get(Context c) {
        return FISH.read(c);
    }

    static boolean put(Context c, String key) {
        return FISH.write(c, key);
    }

    static boolean clear(Context c) {
        return FISH.erase(c);
    }

    static String how(Context c) {
        return FISH.storage(c);
    }

    static String lastError() {
        return FISH.error;
    }

    static void reload() {
        FISH.forgetCache();
        DEEPL.forgetCache();
    }

    /** 只显示末 4 位 */
    static String mask(String k) {
        if (k == null || k.isEmpty()) return "";
        return k.length() < 12 ? "••••" : "••••" + k.substring(k.length() - 4);
    }
}

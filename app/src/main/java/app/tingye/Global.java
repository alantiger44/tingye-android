package app.tingye;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.HashSet;
import java.util.Set;

/**
 * 全局翻译朗读的设置和诊断记录。
 * 诊断只记数字、语种、App 包名和错误原因：不记正文、译文、密钥。
 */
final class Global {
    private Global() {
    }

    static final String MARK = "app.tingye.backend";
    static final String SAMPLE_JA = "日本のアイドル文化は時代とともに変化している。";
    static final String SAMPLE_EN = "The idol culture in Japan has changed over time.";
    static final String SAMPLE_ZH = "这是听页全局翻译朗读的中文声音测试，一九八三年。";
    static final String PROMPT = "听页翻译朗读引擎已成功接入。";
    static final String PLAY_BOOKS = "com.google.android.apps.books";
    /** 云端连接断开或更换 Key 的次数：正在进行的云端合成据此作废（同一进程内共享） */
    static volatile int cloudEpoch = 0;
    private static final int KEEP = 30;

    static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences("global", Context.MODE_PRIVATE);
    }

    /** 当前设置（一次读完，一次朗读请求内保持不变） */
    static final class P {
        String mode, lock, engine, onMissing, fishApps, speed, gloss;
        boolean notes, rate, wifi, fish, prompt, guide, ruby;
    }

    static P load(Context c) {
        SharedPreferences s = prefs(c);
        P p = new P();
        p.mode = s.getString("mode", "smart");
        p.lock = s.getString("lock", "auto");
        p.engine = s.getString("engine", "");
        p.onMissing = s.getString("onMissing", "stop");
        p.fishApps = s.getString("fishApps", "");
        p.notes = s.getBoolean("notes", true);
        p.rate = s.getBoolean("rate", true);
        p.wifi = s.getBoolean("wifi", true);
        p.fish = s.getBoolean("fish", false);
        p.prompt = s.getBoolean("prompt", false);
        p.guide = s.getBoolean("guide", false);
        p.ruby = s.getBoolean("ruby", true);
        p.speed = s.getString("speed", "follow");
        p.gloss = s.getString("gloss", "");
        return p;
    }

    /** 只接受已知的设置项和取值 */
    static boolean set(Context c, String k, String v) {
        if (k == null || v == null) return false;
        SharedPreferences.Editor e = prefs(c).edit();
        switch (k) {
            case "mode":
                if (!v.matches("smart|orig")) return false;
                e.putString(k, v);
                break;
            case "lock":
                if (!v.matches("auto|ja|en|zh")) return false;
                e.putString(k, v);
                break;
            case "onMissing":
                if (!v.matches("stop|orig")) return false;
                e.putString(k, v);
                break;
            case "engine":
                if (!v.matches("[A-Za-z0-9._]{0,200}") || v.equals(c.getPackageName())) return false;
                e.putString(k, v);
                break;
            case "speed":
                if (!v.matches("follow|0\\.8|1\\.0|1\\.25|1\\.5")) return false;
                e.putString(k, v);
                break;
            case "gloss":
                if (v.length() > 20000) return false;
                e.putString(k, v);
                break;
            case "ruby":
            case "notes":
            case "rate":
            case "wifi":
            case "fish":
            case "prompt":
            case "guide":
                e.putBoolean(k, "1".equals(v));
                break;
            default:
                return false;
        }
        e.apply();
        return true;
    }

    /** 允许使用 Fish 云端声音的 App（用户逐个勾选） */
    static Set<String> fishApps(Context c) {
        Set<String> out = new HashSet<>();
        for (String s : prefs(c).getString("fishApps", "").split(",")) if (!s.isEmpty()) out.add(s);
        return out;
    }

    static void setFishApp(Context c, String pkg, boolean on) {
        if (pkg == null || !pkg.matches("[A-Za-z0-9._]{1,200}")) return;
        Set<String> s = fishApps(c);
        if (on) s.add(pkg);
        else s.remove(pkg);
        prefs(c).edit().putString("fishApps", String.join(",", s)).apply();
    }

    /** 允许使用 DeepL 云端翻译的 App（用户逐个确认开启） */
    static Set<String> dlApps(Context c) {
        Set<String> out = new HashSet<>();
        for (String s : prefs(c).getString("dlApps", "").split(",")) if (!s.isEmpty()) out.add(s);
        return out;
    }

    static void setDlApp(Context c, String pkg, boolean on) {
        if (pkg == null || !pkg.matches("[A-Za-z0-9._]{1,200}")) return;
        Set<String> s = dlApps(c);
        if (on) s.add(pkg);
        else s.remove(pkg);
        prefs(c).edit().putString("dlApps", String.join(",", s)).commit();
    }

    static void clearDlApps(Context c) {
        prefs(c).edit().putString("dlApps", "").commit();
    }

    /** 断开云端连接时：所有 App 的云端授权一起关掉 */
    static void clearFishApps(Context c) {
        prefs(c).edit().putString("fishApps", "").commit();
    }

    /** 某个 App 有没有调用过听页引擎（Google Play 图书授权前要先点一次朗读） */
    static boolean seenApp(Context c, String pkg) {
        return apps(c).has(pkg);
    }

    /** ISO 三字母或两字母语种 → 两字母 */
    static String norm(String lang) {
        if (lang == null) return "";
        switch (lang.toLowerCase()) {
            case "zh":
            case "zho":
            case "chi":
            case "cmn":
                return "zh";
            case "ja":
            case "jpn":
                return "ja";
            case "en":
            case "eng":
                return "en";
            case "ko":
            case "kor":
                return "ko";
            case "fr":
            case "fra":
            case "fre":
                return "fr";
            case "de":
            case "deu":
            case "ger":
                return "de";
            case "es":
            case "spa":
                return "es";
            default:
                return lang.toLowerCase();
        }
    }

    static String langName(String l) {
        switch (l == null ? "" : l) {
            case "ja":
                return "日语";
            case "en":
                return "英语";
            case "zh":
                return "中文";
            case "ko":
                return "韩语";
            case "fr":
                return "法语";
            case "de":
                return "德语";
            case "es":
                return "西班牙语";
            default:
                return l == null || l.isEmpty() ? "未知" : l;
        }
    }

    /** 调用方 App 的包名（只用于诊断和 Fish 授权，不记录其他信息） */
    static String appOf(Context c, int uid) {
        try {
            String[] p = c.getPackageManager().getPackagesForUid(uid);
            if (p != null && p.length > 0) return p[0];
        } catch (Exception ignored) {
        }
        return "uid:" + uid;
    }

    static String label(Context c, String pkg) {
        try {
            PackageManager pm = c.getPackageManager();
            return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
        } catch (Exception e) {
            return pkg;
        }
    }

    static String version(Context c, String pkg) {
        try {
            String v = c.getPackageManager().getPackageInfo(pkg, 0).versionName;
            return v == null ? "" : v;
        } catch (Exception e) {
            return "";
        }
    }

    /** 最近调用过听页引擎的 App（最多 12 个） */
    static synchronized void touchApp(Context c, String pkg) {
        if (pkg == null || pkg.isEmpty()) return;
        try {
            JSONObject o = new JSONObject(prefs(c).getString("apps", "{}"));
            o.put(pkg, System.currentTimeMillis());
            while (o.length() > 12) {
                String old = null;
                long t = Long.MAX_VALUE;
                for (java.util.Iterator<String> it = o.keys(); it.hasNext(); ) {
                    String k = it.next();
                    if (o.optLong(k) < t) {
                        t = o.optLong(k);
                        old = k;
                    }
                }
                o.remove(old);
            }
            prefs(c).edit().putString("apps", o.toString()).apply();
        } catch (JSONException ignored) {
        }
    }

    static JSONObject apps(Context c) {
        try {
            return new JSONObject(prefs(c).getString("apps", "{}"));
        } catch (JSONException e) {
            return new JSONObject();
        }
    }

    /** 一次朗读请求的诊断记录 */
    static final class Rec {
        long t = System.currentTimeMillis();
        int id, len, chunks;
        String app = "", hint = "", lang = "", mode = "", backend = "", result = "", err = "", note = "", tr = "";
        boolean kana;
        long mt, synth, first = -1, total;

        JSONObject json() {
            JSONObject o = new JSONObject();
            try {
                o.put("t", t).put("id", id).put("app", app).put("hint", hint).put("lang", lang).put("len", len)
                        .put("kana", kana).put("mode", mode).put("backend", backend).put("chunks", chunks)
                        .put("mt", mt).put("synth", synth).put("first", first).put("total", total)
                        .put("result", result).put("err", err).put("note", note).put("tr", tr);
            } catch (JSONException ignored) {
            }
            return o;
        }
    }

    static synchronized int nextId(Context c) {
        SharedPreferences s = prefs(c);
        int n = s.getInt("count", 0) + 1;
        s.edit().putInt("count", n).apply();
        return n;
    }

    /** 诊断统计：最近请求时间、连续成功/失败、平均耗时、最近返回的音频长度、最近取消原因 */
    static synchronized void stat(Context c, Rec r, long audioMs) {
        SharedPreferences s = prefs(c);
        SharedPreferences.Editor e = s.edit().putLong("lastReqAt", r.t);
        boolean ok = "完成".equals(r.result), err = "错误".equals(r.result);
        if (ok) e.putInt("okStreak", s.getInt("okStreak", 0) + 1).putInt("failStreak", 0);
        if (err) e.putInt("failStreak", s.getInt("failStreak", 0) + 1).putInt("okStreak", 0);
        if (r.mt > 0) e.putLong("sumMt", s.getLong("sumMt", 0) + r.mt).putInt("nMt", s.getInt("nMt", 0) + 1);
        if (r.synth > 0) e.putLong("sumSynth", s.getLong("sumSynth", 0) + r.synth).putInt("nSynth", s.getInt("nSynth", 0) + 1);
        if (audioMs > 0) e.putLong("lastAudioMs", audioMs);
        if ("已停止".equals(r.result)) e.putString("lastCancel", "阅读器停止或翻页（第 " + r.id + " 次请求）");
        e.apply();
    }

    static synchronized void add(Context c, Rec r) {
        SharedPreferences s = prefs(c);
        JSONArray a;
        try {
            a = new JSONArray(s.getString("log", "[]"));
        } catch (JSONException e) {
            a = new JSONArray();
        }
        a.put(r.json());
        JSONArray keep = new JSONArray();
        for (int i = Math.max(0, a.length() - KEEP); i < a.length(); i++) keep.put(a.opt(i));
        SharedPreferences.Editor e = s.edit().putString("log", keep.toString());
        if (!r.err.isEmpty()) e.putString("lastError", r.err).putLong("lastErrorAt", r.t);
        if (r.note.contains("递归")) e.putInt("recursion", s.getInt("recursion", 0) + 1);
        e.apply();
    }

    static JSONArray log(Context c) {
        try {
            return new JSONArray(prefs(c).getString("log", "[]"));
        } catch (JSONException e) {
            return new JSONArray();
        }
    }

    static void reset(Context c) {
        prefs(c).edit().putInt("count", 0).putString("log", "[]").putString("lastError", "").putLong("lastErrorAt", 0)
                .putInt("recursion", 0).putLong("lastReqAt", 0).putInt("okStreak", 0).putInt("failStreak", 0)
                .putLong("sumMt", 0).putInt("nMt", 0).putLong("sumSynth", 0).putInt("nSynth", 0).putLong("lastAudioMs", 0)
                .putString("lastCancel", "").apply();
        SysVoice.timeouts = 0;
    }
}

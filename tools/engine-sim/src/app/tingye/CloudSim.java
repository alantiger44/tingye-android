package app.tingye;

import android.content.Context;
import android.content.FakePrefs;
import org.json.JSONObject;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 云端声音连接流程的模拟测试（不联网、不需要安卓手机）：用假的 Fish Audio 网络和假的系统加密，
 * 驱动真实的 Cloud / Keys / Tts 代码。测试用的 Key 都是假的字符串。
 */
public class CloudSim {
    static int pass = 0, fail = 0;

    static void ok(boolean c, String n) {
        if (c) pass++;
        else {
            fail++;
            System.out.println("  FAIL " + n);
        }
    }

    /** 假加密：可逆，但存储里看不到原文；可以让它出错 */
    static final class FakeBox implements Keys.Box {
        boolean broken;
        int forgets;

        public String seal(String alias, String p) throws Exception {
            if (broken) throw new Exception("坏了");
            return "v1:" + java.util.Base64.getEncoder().encodeToString(new StringBuilder(p).reverse().toString().getBytes());
        }

        public String open(String alias, String s) throws Exception {
            if (broken) throw new Exception("坏了");
            return new StringBuilder(new String(java.util.Base64.getDecoder().decode(s.substring(3)))).reverse().toString();
        }

        public void forget(String alias) {
            forgets++;
        }
    }

    /** 假的 Fish Audio：按 Key 决定结果 */
    static final class FakeNet implements Cloud.Net {
        final AtomicInteger speaks = new AtomicInteger(), searches = new AtomicInteger();
        volatile long delay;
        volatile String lastVoice = "";

        static byte[] mp3() {
            byte[] b = new byte[1200];
            for (int i = 0; i < b.length; i += 300) {
                b[i] = (byte) 0xFF;
                b[i + 1] = (byte) 0xFB;
                b[i + 2] = (byte) 0x90;
            }
            return b;
        }

        void maybeWait(Tts.Call call) throws IOException {
            long end = System.currentTimeMillis() + delay;
            while (System.currentTimeMillis() < end) {
                if (call != null && call.aborted()) throw new Tts.Cancelled();
                try {
                    Thread.sleep(10);
                } catch (InterruptedException e) {
                    throw new IOException("中断");
                }
            }
        }

        static IOException err(String key) {
            if (key.contains("BAD")) return new Tts.Fail(401, Tts.reason(401, "", true), Tts.kind(401, ""));
            if (key.contains("NONET")) return new java.net.UnknownHostException("api.fish.audio");
            if (key.contains("SLOWNET")) return new java.net.SocketTimeoutException("timeout");
            if (key.contains("BUSY")) return new Tts.Fail(503, Tts.reason(503, "", true), Tts.kind(503, ""));
            if (key.contains("RATE")) return new Tts.Fail(429, Tts.reason(429, "", true), Tts.kind(429, ""));
            if (key.contains("QUOTA")) return new Tts.Fail(402, Tts.reason(402, "Insufficient balance", true), Tts.kind(402, "Insufficient balance"));
            return null;
        }

        @Override
        public byte[] speak(Tts.Call call, String key, String voice, String text) throws IOException {
            speaks.incrementAndGet();
            lastVoice = voice;
            maybeWait(call);
            IOException e = err(key);
            if (e != null) throw e;
            // 旧账号复刻的私有音色，新账号用不了
            if (voice.startsWith("dead")) throw new Tts.Fail(404, Tts.reason(404, "Reference not found", true), Tts.kind(404, "Reference not found"));
            return mp3();
        }

        @Override
        public String[] testVoice(Tts.Call call, String key) throws IOException {
            searches.incrementAndGet();
            maybeWait(call);
            IOException e = err(key);
            if (e != null) throw e;
            return new String[]{"0123456789abcdef0123456789abcdef", "公共测试音色"};
        }
    }

    static Context c;
    static FakeBox box;
    static FakeNet net;
    static final String K1 = "fake_key_AAAA_1111111111111111", K2 = "fake_key_BBBB_2222222222222222";

    static void fresh() {
        synchronized (Context.P) {
            Context.P.clear();
        }
        FakePrefs.failCommit = false;
        c = new Context();
        box = new FakeBox();
        Keys.box = box;
        Keys.reload();
        Keys.FISH.error = "";
        net = new FakeNet();
        Cloud.net = net;
        Cloud.LIMIT_MS = 40_000;
        Cloud.resetForTest();
    }

    static JSONObject waitDone() throws InterruptedException {
        for (int i = 0; i < 400; i++) {
            JSONObject s = Cloud.status();
            if (!s.optBoolean("busy")) return s;
            Thread.sleep(10);
        }
        return Cloud.status();
    }

    static String prefsDump() {
        return ((FakePrefs) c.getSharedPreferences("tingye", 0)).m.toString();
    }

    public static void main(String[] a) throws Exception {
        System.out.println("C1 空输入、格式不对：直接提示，不联网");
        fresh();
        Cloud.test(c, "  \n ", false);
        ok("empty".equals(Cloud.status().optString("kind")) && net.speaks.get() == 0, "empty " + Cloud.status());
        Cloud.test(c, "中文不是Key", false);
        ok("format".equals(Cloud.status().optString("kind")) && net.speaks.get() == 0, "format " + Cloud.status());

        System.out.println("C2 首次连接：去掉首尾空格换行；没有音色时用公共测试音色；成功才保存；重启后还在");
        fresh();
        ok(Cloud.test(c, "  " + K1 + "\n", false), "started");
        JSONObject s = waitDone();
        ok("ok".equals(s.optString("state")) && s.optBoolean("hasAudio"), "ok " + s);
        ok(K1.equals(Tts.key(c)) && !prefsDump().contains(K1) && prefsDump().contains("key_enc"), "saved encrypted: " + !prefsDump().contains(K1));
        ok("0123456789abcdef0123456789abcdef".equals(Tts.cur(c)) && net.searches.get() == 1, "test voice selected " + Tts.cur(c));
        ok(Cloud.takeAudio() != null && Cloud.takeAudio() == null, "audio given once");
        Keys.reload();
        ok(K1.equals(Tts.key(c)), "after restart");

        System.out.println("C3 错 Key / 断网 / 超时 / 服务异常 / 限流 / 额度：分别提示，按钮恢复，原 Key 不动");
        String[][] cases = {{"fake_BAD_key_xxxxxxxxxxxx", "key", "Key 无效或已撤销"}, {"fake_NONET_key_xxxxxxxxxx", "net", "连不上 Fish Audio"},
                {"fake_SLOWNET_key_xxxxxxxx", "timeout", "超时"}, {"fake_BUSY_key_xxxxxxxxxxx", "server", "服务暂时异常"},
                {"fake_RATE_key_xxxxxxxxxxx", "rate", "稍后重试"}, {"fake_QUOTA_key_xxxxxxxxxx", "quota", "查看 Fish Audio 账户额度"}};
        java.util.Set<String> msgs = new java.util.HashSet<>();
        for (String[] k : cases) {
            Cloud.test(c, k[0], false);
            s = waitDone();
            ok("fail".equals(s.optString("state")) && k[1].equals(s.optString("kind")) && s.optString("msg").contains(k[2]) && !s.optBoolean("busy"),
                    k[1] + " " + s);
            msgs.add(s.optString("msg"));
            ok(K1.equals(Tts.key(c)), "key kept after " + k[1]);
        }
        ok(msgs.size() == cases.length, "distinct messages " + msgs.size());

        System.out.println("C4 连点「测试并保存」：只发一次请求");
        fresh();
        net.delay = 300;
        boolean first = Cloud.test(c, K1, false), second = Cloud.test(c, K1, false), third = Cloud.test(c, K2, false);
        waitDone();
        ok(first && !second && !third && net.speaks.get() == 1 && K1.equals(Tts.key(c)), "single flight " + first + second + third + " speaks " + net.speaks.get());

        System.out.println("C5 测试中取消 / 退出：迟到的结果不改设置");
        fresh();
        Keys.put(c, K1);
        net.delay = 600;
        Cloud.test(c, K2, false);
        Thread.sleep(100);
        Cloud.cancel();
        Thread.sleep(900);
        s = Cloud.status();
        ok(K1.equals(Tts.key(c)) && !"ok".equals(s.optString("state")) && !s.optBoolean("busy"), "late result ignored " + s);
        net.delay = 0;
        ok(Cloud.test(c, K2, false), "can test again after cancel");
        waitDone();
        ok(K2.equals(Tts.key(c)), "new key after retest");

        System.out.println("C6 更换 Key 失败：原 Key、音色、Google Play 图书授权都还在");
        fresh();
        Keys.put(c, K1);
        String vid = "fedcba9876543210fedcba9876543210";
        Tts.add(c, vid, "我的音色", "", "");
        Tts.prefs(c).edit().putString("cur", vid).apply();
        Global.set(c, "fish", "1");
        Global.setFishApp(c, Global.PLAY_BOOKS, true);
        Cloud.test(c, "fake_BAD_key_yyyyyyyyyyyy", false);
        waitDone();
        ok(K1.equals(Tts.key(c)) && vid.equals(Tts.cur(c)) && Global.load(c).fish && Global.fishApps(c).contains(Global.PLAY_BOOKS), "kept config");
        ok(vid.equals(net.lastVoice), "tested with current voice " + net.lastVoice);

        System.out.println("C7 当前音色在新账号不能用：提示换音色；可以用测试音色验证连接");
        fresh();
        Keys.put(c, K1);
        Tts.prefs(c).edit().putString("voice", "deadbeefdeadbeefdeadbeefdeadbeef").putString("cur", "calm").apply();
        Cloud.test(c, K2, false);
        s = waitDone();
        ok("voice".equals(s.optString("kind")) && s.optString("msg").contains("换一个声音") && K1.equals(Tts.key(c)), "voice " + s);
        Cloud.test(c, K2, true);
        s = waitDone();
        ok("ok".equals(s.optString("state")) && K2.equals(Tts.key(c)) && "0123456789abcdef0123456789abcdef".equals(Tts.cur(c)), "test voice ok " + s);

        System.out.println("C8 测试成功但本机保存失败：明确提示，原配置不动");
        fresh();
        Keys.put(c, K1);
        FakePrefs.failCommit = true;
        Cloud.test(c, K2, false);
        s = waitDone();
        FakePrefs.failCommit = false;
        ok("save".equals(s.optString("kind")) && s.optString("msg").startsWith("测试成功，保存失败") && K1.equals(Tts.key(c)), "save fail " + s);
        Keys.reload();
        ok(K1.equals(Tts.key(c)), "old key still on disk");
        box.broken = true;
        Cloud.test(c, K2, false);
        s = waitDone();
        box.broken = false;
        Keys.reload();
        ok("save".equals(s.optString("kind")) && K1.equals(Tts.key(c)), "keystore broken → save fail " + s);

        System.out.println("C9 整体超时：按钮恢复，迟到的结果不保存");
        fresh();
        Keys.put(c, K1);
        Cloud.LIMIT_MS = 300;
        net.delay = 1500;
        Cloud.test(c, K2, false);
        Thread.sleep(500);
        s = Cloud.status();
        ok("timeout".equals(s.optString("kind")) && !s.optBoolean("busy"), "watchdog " + s);
        Thread.sleep(1500);
        ok(K1.equals(Tts.key(c)), "late success ignored");

        System.out.println("C10 断开连接：删 Key、关掉所有云端授权、正在进行的云端合成作废");
        fresh();
        Keys.put(c, K1);
        Global.set(c, "fish", "1");
        Global.setFishApp(c, Global.PLAY_BOOKS, true);
        int ep = Global.cloudEpoch;
        Cloud.disconnect(c);
        Keys.reload();
        ok(Tts.key(c).isEmpty() && !prefsDump().contains("key_enc") && !Global.load(c).fish && Global.fishApps(c).isEmpty()
                && Global.cloudEpoch == ep + 1 && box.forgets == 1 && !Tts.ready(c), "disconnected " + prefsDump());

        System.out.println("C11 旧版明文 Key：第一次读取时换成加密保存");
        fresh();
        c.getSharedPreferences("tingye", 0).edit().putString("key", K1).apply();
        ok(K1.equals(Tts.key(c)) && !prefsDump().contains(K1) && prefsDump().contains("key_enc"), "migrated " + prefsDump().contains(K1));
        fresh();
        box.broken = true;
        c.getSharedPreferences("tingye", 0).edit().putString("key", K1).apply();
        ok(K1.equals(Tts.key(c)) && Keys.how(c).startsWith("旧版明文"), "keystore broken: key still usable, reported");

        System.out.println("C12 页面和诊断里只显示末 4 位");
        fresh();
        Keys.put(c, K1);
        ok(Keys.mask(K1).endsWith("1111") && !Keys.mask(K1).contains("fake_key") && !Cloud.status().toString().contains(K1), "mask " + Keys.mask(K1));

        System.out.println("C13 试听只用 Fish：失败就报 Fish 失败，不拿本机声音顶替");
        fresh();
        Keys.put(c, "fake_NONET_key_zzzzzzzzzz");
        Tts.add(c, vid, "我的音色", "", "");
        Tts.prefs(c).edit().putString("cur", vid).apply();
        Cloud.listen(c);
        s = waitDone();
        ok("fail".equals(s.optString("state")) && s.optString("msg").startsWith("Fish Audio 试听失败"), "listen fail " + s);

        // ---------- DeepL 连接 ----------
        final String[] dmode = {"ok"};
        final AtomicInteger dcalls = new AtomicInteger();
        final long[] ddelay = {0};
        Dl.net = new Dl.Net() {
            public String translate(Dl.Call call, String key, String src, String text, boolean xml, int readMs) throws IOException {
                dcalls.incrementAndGet();
                long end = System.currentTimeMillis() + ddelay[0];
                while (System.currentTimeMillis() < end) {
                    if (call != null && call.aborted()) throw new Dl.Fail(0, "cancel", "已取消");
                    try { Thread.sleep(10); } catch (InterruptedException e) { throw new IOException("中断"); }
                }
                if ("bad".equals(dmode[0])) throw new Dl.Fail(403, "key", Dl.reason(403, ""));
                if ("quota".equals(dmode[0])) throw new Dl.Fail(456, "quota", Dl.reason(456, ""));
                if ("net".equals(dmode[0])) throw new java.net.UnknownHostException("api-free.deepl.com");
                if ("kana".equals(dmode[0])) return "日本のアイドル";
                return "日本的偶像文化随着时代而变化。";
            }
            public long[] usage(Dl.Call call, String key) { return new long[]{4321, 500000}; }
        };
        final String DK = "11111111-2222-3333-4444-555555555555:fx", DK2 = "66666666-7777-8888-9999-000000000000:fx";

        System.out.println("D1 DeepL：不是免费版的 Key（没有 :fx）直接拒绝，不联网");
        fresh(); Dl.resetForTest(); dcalls.set(0);
        Dl.test(c, "11111111-2222-3333-4444-555555555555");
        s = Dl.status(c);
        ok("paid".equals(s.optString("kind")) && dcalls.get() == 0 && Keys.DEEPL.read(c).isEmpty(), "paid refused " + s);

        System.out.println("D2 DeepL：测试成功才保存（加密），显示本月用量；重启后还在");
        fresh(); Dl.resetForTest(); dmode[0] = "ok";
        ok(Dl.test(c, "  " + DK + "\n"), "started");
        for (int i = 0; i < 300 && Dl.busy(); i++) Thread.sleep(10);
        s = Dl.status(c);
        ok("ok".equals(s.optString("state")) && DK.equals(Keys.DEEPL.read(c)) && !prefsDump().contains(DK) && s.optLong("used") == 4321 && s.optString("mask").startsWith("••••"), "deepl ok " + s);
        Keys.reload();
        ok(DK.equals(Keys.DEEPL.read(c)) && !s.toString().contains(DK), "after restart, status has no key");

        System.out.println("D3 DeepL：Key 无效 / 额度用完 / 断网 / 返回的不是中文：分别提示，原 Key 不动");
        String[][] dcases = {{"bad", "key", "无效"}, {"quota", "quota", "额度"}, {"net", "net", "连不上"}, {"kana", "bad", "不是中文"}};
        for (String[] k : dcases) {
            dmode[0] = k[0];
            Dl.test(c, DK2);
            for (int i = 0; i < 300 && Dl.busy(); i++) Thread.sleep(10);
            s = Dl.status(c);
            ok("fail".equals(s.optString("state")) && k[1].equals(s.optString("kind")) && s.optString("msg").contains(k[2]) && DK.equals(Keys.DEEPL.read(c)), k[0] + " " + s);
        }
        dmode[0] = "ok";

        System.out.println("D4 DeepL：连点只测一次；测试中取消，迟到的结果不保存");
        fresh(); Dl.resetForTest(); dcalls.set(0); ddelay[0] = 400;
        boolean a1 = Dl.test(c, DK), a2 = Dl.test(c, DK2);
        Thread.sleep(100);
        Dl.cancel();
        Thread.sleep(600);
        ok(a1 && !a2 && dcalls.get() == 1 && Keys.DEEPL.read(c).isEmpty() && !Dl.busy(), "single + cancel " + Dl.status(c));
        ddelay[0] = 0;

        System.out.println("D5 DeepL 和 Fish 的 Key 分开保存，互不影响");
        fresh(); Dl.resetForTest();
        Keys.put(c, K1);
        Dl.test(c, DK);
        for (int i = 0; i < 300 && Dl.busy(); i++) Thread.sleep(10);
        Keys.reload();
        ok(K1.equals(Tts.key(c)) && DK.equals(Keys.DEEPL.read(c)), "separate slots");

        System.out.println("D6 断开 DeepL：删 Key、关掉所有 App 的 DeepL 授权，Fish 不受影响");
        Global.setDlApp(c, Global.PLAY_BOOKS, true);
        Dl.disconnect(c);
        Keys.reload();
        ok(Keys.DEEPL.read(c).isEmpty() && Global.dlApps(c).isEmpty() && K1.equals(Tts.key(c)) && !prefsDump().contains("deepl_enc"), "dl off " + prefsDump());

        System.out.println("N1 连接半路被系统断开：算作可以马上重试的网络错误，提示说明原因");
        java.net.SocketException ab = new java.net.SocketException("Software caused connection abort");
        ok(NetErr.transientNet(ab) && NetErr.transientNet(new java.net.SocketException("Connection reset"))
                && !NetErr.transientNet(new java.net.SocketTimeoutException("timeout")) && !NetErr.transientNet(new java.net.UnknownHostException("api.fish.audio"))
                && !NetErr.transientNet(new Tts.Fail(401, "Key 无效或已撤销，请在 Fish Audio 官网检查。", "key")) && !NetErr.transientNet(new Tts.Cancelled()), "classify");
        ok(Tts.message(ab).contains("被系统中断") && "abort".equals(Tts.kindOf(ab)) && Dl.message(ab).contains("被系统中断"), "message " + Tts.message(ab));

        System.out.println("pass=" + pass + " fail=" + fail);
        System.exit(fail > 0 ? 1 : 0);
    }
}

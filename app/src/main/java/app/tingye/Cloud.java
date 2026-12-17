package app.tingye;

import android.content.Context;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 云端声音（Fish Audio）的连接：测试并保存、试听、断开。
 * <ul>
 * <li>同一时间只有一个测试；用户取消、换 Key、退出页面、断开连接后，迟到的结果一律不用。</li>
 * <li>拿到有效音频才保存新 Key；测试失败或保存失败时，原来的 Key、音色、授权都不动。</li>
 * <li>只用免费模型 s3-pro-free。测试只走 Fish，不会用本机声音冒充“测试通过”。</li>
 * </ul>
 */
final class Cloud {
    static final String SAMPLE = "你好，这是听页的云端声音测试。";
    /** 一次测试最长等多久（含查找测试音色） */
    static int LIMIT_MS = 40_000;

    /** 网络部分：正式运行调用 Tts；模拟测试可以换成假的 */
    interface Net {
        byte[] speak(Tts.Call call, String key, String voice, String text) throws IOException;

        String[] testVoice(Tts.Call call, String key) throws IOException;
    }

    static Net net = new Net() {
        @Override
        public byte[] speak(Tts.Call call, String key, String voice, String text) throws IOException {
            return Tts.speakOnce(call, key, voice, text);
        }

        @Override
        public String[] testVoice(Tts.Call call, String key) throws IOException {
            return Tts.testVoice(call, key);
        }
    };

    private static final AtomicInteger gen = new AtomicInteger();
    private static final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "tingye-cloud-timer");
        t.setDaemon(true);
        return t;
    });
    private static Tts.Call call;
    private static boolean busy;
    private static String job = "";
    private static int seq;
    private static String state = "idle", kind = "", msg = "";
    /** 最近一次成功的声音（给页面播放），播放后清掉 */
    private static byte[] audio;
    /** 用户在页面里还没保存的 Key 草稿：只在内存里，不写进文件；去官网再回来时还在 */
    static volatile String draft = "";
    /** 听页内最近一次试听实际用的声音 */
    static volatile String lastEngine = "";

    private Cloud() {}

    /** 去掉首尾空格、换行和中间的空白 */
    static String clean(String typed) {
        return typed == null ? "" : typed.replaceAll("[\\s\\u200b\\ufeff]+", "");
    }

    private static void set(String st, String k, String m) {
        state = st;
        kind = k;
        msg = m;
        seq++;
    }

    static synchronized boolean busy() {
        return busy;
    }

    /**
     * 测试并保存。typed：用户粘贴的 Key（空 = 用已保存的，例如只想重测）；testVoice：用声音库的公共音色验证连接。
     * 正在测试时返回 false（按钮连点只算一次）。
     */
    static synchronized boolean test(Context ctx, String typed, boolean testVoice) {
        if (busy) return false;
        Context c = ctx.getApplicationContext() == null ? ctx : ctx.getApplicationContext();
        String key = clean(typed);
        if (key.isEmpty()) {
            set("fail", "empty", "请先粘贴 Fish Audio 的 API Key");
            return true;
        }
        if (!key.matches("[\\x21-\\x7e]{16,256}")) {
            set("fail", "format", "这不像 Fish Audio 的 API Key（应该是一串字母和数字），请重新复制");
            return true;
        }
        busy = true;
        job = "test";
        final int my = gen.incrementAndGet();
        final Tts.Call cl = new Tts.Call();
        call = cl;
        audio = null;
        set("testing", "", "正在测试…");
        timer.schedule(() -> timeout(my, cl), LIMIT_MS, TimeUnit.MILLISECONDS);
        new Thread(() -> runTest(c, key, testVoice, my, cl), "tingye-cloud-test").start();
        return true;
    }

    private static synchronized void timeout(int my, Tts.Call cl) {
        if (gen.get() != my || !busy) return;
        gen.incrementAndGet();
        cl.abort();
        busy = false;
        set("fail", "timeout", "测试超时：Fish Audio " + LIMIT_MS / 1000 + " 秒内没有返回声音，请检查网络后重试");
    }

    private static void runTest(Context c, String key, boolean useTestVoice, int my, Tts.Call cl) {
        String[] tv = null;
        try {
            String voice = useTestVoice ? "" : Tts.ref(c, Tts.cur(c));
            if (voice.isEmpty()) {
                tv = net.testVoice(cl, key);
                voice = tv[0];
            }
            byte[] a = net.speak(cl, key, voice, SAMPLE);
            if (a == null || a.length < 400 || Tts.mp3Body(a).length == 0) throw new Tts.Fail(200, "Fish Audio 没有返回有效的声音，请重试", "bad");
            synchronized (Cloud.class) {
                if (gen.get() != my) return;   // 已取消、换了 Key、退出或超时：迟到的结果不用
                busy = false;
                if (!Keys.put(c, key)) {
                    set("fail", "save", "测试成功，保存失败：" + (Keys.lastError().isEmpty() ? "手机存储写入失败" : Keys.lastError()) + "。原来的设置没动，可以再点一次「测试并保存」");
                    return;
                }
                String name;
                if (tv != null) {
                    name = Tts.add(c, tv[0], tv[1], "", "测试音色");
                    Tts.prefs(c).edit().putString("cur", tv[0]).apply();
                } else {
                    name = Tts.name(c, Tts.cur(c));
                }
                Global.cloudEpoch++;
                Tts.bump();
                audio = a;
                lastEngine = "Fish 云端（" + Tts.FREE + "）";
                set("ok", "", "已连接，当前音色：" + (name.isEmpty() ? "未命名" : name));
            }
        } catch (IOException e) {
            synchronized (Cloud.class) {
                if (gen.get() != my) return;
                busy = false;
                String k = Tts.kindOf(e);
                String m = Tts.message(e);
                if ("voice".equals(k) && tv == null) m = "这个账号无法使用当前音色，请换一个声音。也可以先用声音库的测试音色验证连接";
                set("fail", k, m + (Tts.key(c).isEmpty() ? "" : "（原来的设置没动）"));
            }
        } catch (RuntimeException e) {
            synchronized (Cloud.class) {
                if (gen.get() != my) return;
                busy = false;
                set("fail", "other", "测试出错：" + e.getClass().getSimpleName() + (Tts.key(c).isEmpty() ? "" : "（原来的设置没动）"));
            }
        }
    }

    /** 试听当前音色：只用 Fish（失败就显示失败，不拿本机声音顶替） */
    static synchronized boolean listen(Context ctx) {
        if (busy) return false;
        Context c = ctx.getApplicationContext() == null ? ctx : ctx.getApplicationContext();
        String key = Tts.key(c), voice = Tts.ref(c, Tts.cur(c));
        if (key.isEmpty()) {
            set("fail", "empty", "还没有连接 Fish Audio");
            return true;
        }
        if (voice.isEmpty()) {
            set("fail", "voice", "请先选一个音色");
            return true;
        }
        busy = true;
        job = "listen";
        final int my = gen.incrementAndGet();
        final Tts.Call cl = new Tts.Call();
        call = cl;
        audio = null;
        set("testing", "", "正在生成试听…");
        timer.schedule(() -> timeout(my, cl), LIMIT_MS, TimeUnit.MILLISECONDS);
        new Thread(() -> {
            try {
                byte[] a = net.speak(cl, key, voice, "你好，我是听页现在用的朗读声音。");
                if (a == null || a.length < 400 || Tts.mp3Body(a).length == 0) throw new Tts.Fail(200, "Fish Audio 没有返回有效的声音，请重试", "bad");
                synchronized (Cloud.class) {
                    if (gen.get() != my) return;
                    busy = false;
                    audio = a;
                    lastEngine = "Fish 云端（" + Tts.FREE + "）";
                    set("ok", "", "试听：Fish 云端（免费模型 " + Tts.FREE + "）· " + Tts.name(c, Tts.cur(c)));
                }
            } catch (IOException e) {
                synchronized (Cloud.class) {
                    if (gen.get() != my) return;
                    busy = false;
                    set("fail", Tts.kindOf(e), "Fish Audio 试听失败：" + Tts.message(e));
                }
            }
        }, "tingye-cloud-listen").start();
        return true;
    }

    /** 取消正在进行的测试或试听（用户点取消、改了 Key、退出页面） */
    static synchronized void cancel() {
        gen.incrementAndGet();
        if (call != null) call.abort();
        if (busy) set("idle", "cancel", "已取消，原来的设置没动");
        busy = false;
        audio = null;
    }

    /** 断开连接：停掉新的云端请求、删掉保存的 Key、关闭所有 App 的云端授权，之后朗读只用本机 */
    static synchronized void disconnect(Context ctx) {
        Context c = ctx.getApplicationContext() == null ? ctx : ctx.getApplicationContext();
        gen.incrementAndGet();
        if (call != null) call.abort();
        busy = false;
        audio = null;
        draft = "";
        Keys.clear(c);
        Global.set(c, "fish", "0");
        Global.clearFishApps(c);
        Global.cloudEpoch++;
        Tts.bump();
        set("idle", "off", "已断开。之后朗读只用本机声音");
    }

    /** 页面拿去播放的声音（只给一次） */
    static synchronized byte[] takeAudio() {
        byte[] a = audio;
        audio = null;
        return a;
    }

    static synchronized JSONObject status() {
        JSONObject o = new JSONObject();
        try {
            o.put("state", state).put("kind", kind).put("msg", msg).put("seq", seq).put("busy", busy).put("job", job)
                    .put("hasAudio", audio != null);
        } catch (JSONException ignored) {
        }
        return o;
    }

    /** 模拟测试用 */
    static synchronized void resetForTest() {
        gen.incrementAndGet();
        busy = false;
        audio = null;
        draft = "";
        set("idle", "", "");
    }
}

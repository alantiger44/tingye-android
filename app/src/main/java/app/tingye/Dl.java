package app.tingye;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * DeepL 云端翻译（可选，默认关闭）：日文、英文直接翻成简体中文，不经过英文中转。
 * <ul>
 * <li>只接受 DeepL API Free 的 Key（结尾是 :fx），只连免费接口，不会产生费用。</li>
 * <li>用户自己在 DeepL 官网注册登录、复制 Key，回听页粘贴，测试成功才保存（Android Keystore 加密）。</li>
 * <li>只有用户确认开启的 App 才用 DeepL；失败、额度用完、断网时这次请求改用本机翻译。</li>
 * </ul>
 */
final class Dl {
    static final String HOST = "https://api-free.deepl.com";
    /** 新用户：DeepL API 方案页（选免费版注册）；老用户：API Key 页面 */
    static final String SITE_SIGNUP = "https://www.deepl.com/pro-api";
    static final String SITE_KEYS = "https://www.deepl.com/your-account/keys";
    static final String SAMPLE = "日本のアイドル文化は時代とともに変化している。";
    static int LIMIT_MS = 30_000;

    /** 带原因分类的失败：key / quota / rate / server / bad / timeout / net / ssl / cancel / other */
    static final class Fail extends IOException {
        final int code;
        final String kind;

        Fail(int code, String kind, String message) {
            super(message);
            this.code = code;
            this.kind = kind;
        }
    }

    /** 可以中途取消的请求 */
    static final class Call {
        private volatile HttpURLConnection h;
        private volatile boolean aborted;

        void attach(HttpURLConnection x) throws IOException {
            h = x;
            if (aborted) {
                x.disconnect();
                throw new Fail(0, "cancel", "已取消");
            }
        }

        void abort() {
            aborted = true;
            HttpURLConnection x = h;
            if (x != null) {
                try {
                    x.disconnect();
                } catch (Throwable ignored) {
                }
            }
        }

        boolean aborted() {
            return aborted;
        }
    }

    /** 网络部分：正式运行连 DeepL；模拟测试可以换成假的 */
    interface Net {
        String translate(Call call, String key, String src, String text, boolean xml, int readMs) throws IOException;

        long[] usage(Call call, String key) throws IOException;
    }

    static Net net = new Http();

    private Dl() {}

    static boolean free(String key) {
        return key != null && key.endsWith(":fx");
    }

    static String clean(String typed) {
        return typed == null ? "" : typed.replaceAll("[\\s\\u200b\\ufeff]+", "");
    }

    // ---------- 错误说明 ----------

    static String reason(int code, String detail) {
        switch (kind(code)) {
            case "key":
                return "DeepL Key 无效或已停用，请在 DeepL 官网的 API Keys 页面检查。";
            case "quota":
                return "DeepL 额度已用完（API Free 下个月恢复；Developer 方案用完不重置），这段时间改用本机翻译。";
            case "rate":
                return "DeepL 请求太频繁，请稍后重试。";
            case "server":
                return "DeepL 服务暂时异常（HTTP " + code + "），请稍后重试。";
            default:
                return "DeepL 拒绝了这次请求（HTTP " + code + "）" + (detail.isEmpty() ? "" : "：" + detail);
        }
    }

    static String kind(int code) {
        if (code == 401 || code == 403) return "key";
        if (code == 456) return "quota";
        if (code == 429) return "rate";
        if (code >= 500) return "server";
        return "bad";
    }

    static String kindOf(Throwable e) {
        if (e instanceof Fail) return ((Fail) e).kind;
        if (e instanceof java.net.SocketTimeoutException) return "timeout";
        if (e instanceof javax.net.ssl.SSLException) return "ssl";
        if (e instanceof java.net.UnknownHostException || e instanceof java.net.ConnectException
                || e instanceof java.net.NoRouteToHostException) return "net";
        return "other";
    }

    static String message(Throwable e) {
        if (e instanceof Fail) return e.getMessage();
        switch (kindOf(e)) {
            case "timeout":
                return "连接 DeepL 超时，请检查网络后重试。";
            case "ssl":
                return "和 DeepL 的安全连接失败，请检查网络（代理、公共 Wi-Fi 登录页）或手机时间。";
            case "net":
                return "连不上 DeepL，请检查手机网络。";
            default:
                if (NetErr.transientNet(e)) return "和 DeepL 的连接被系统中断（可能切换了网络或 VPN，或省电模式限制了后台联网）";
                String m = e.getMessage();
                return m == null || m.isEmpty() ? "DeepL 翻译失败" : m;
        }
    }

    // ---------- 正式朗读时的翻译 ----------

    /** 额度用完、Key 被拒时暂停使用 DeepL，避免每句都失败一次；重新测试成功会清掉 */
    static volatile long pausedUntil = 0;
    static volatile String pauseWhy = "";

    /** 这个 App 现在能不能用 DeepL（有 Key、用户允许了、没在暂停中） */
    static boolean usable(Context c, String app) {
        return app != null && Global.dlApps(c).contains(app) && !Keys.DEEPL.read(c).isEmpty()
                && System.currentTimeMillis() >= pausedUntil;
    }

    static String esc(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    static String unesc(String s) {
        return s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&");
    }

    /**
     * 翻译一段原文。gloss：个人词典，词典里的词用 &lt;x&gt; 包起来并让 DeepL 原样保留（填进去的是你指定的译法）。
     */
    static String translate(Context c, String lang, String chunk, List<String[]> gloss, int readMs) throws IOException {
        String key = Keys.DEEPL.read(c);
        if (key.isEmpty()) throw new Fail(0, "key", "还没有连接 DeepL");
        String src = "en".equals(lang) ? "EN" : "JA";
        boolean xml = gloss != null && !gloss.isEmpty() && hasTerm(chunk, gloss);
        String text = xml ? wrap(chunk, gloss) : chunk;
        try {
            String out = net.translate(null, key, src, text, xml, readMs);
            if (xml) out = unesc(out.replaceAll("</?x>", ""));
            return out;
        } catch (Fail f) {
            if ("quota".equals(f.kind)) {
                pausedUntil = System.currentTimeMillis() + 6 * 3600_000L;
                pauseWhy = f.getMessage();
            } else if ("key".equals(f.kind)) {
                pausedUntil = Long.MAX_VALUE;
                pauseWhy = f.getMessage();
            }
            throw f;
        }
    }

    private static boolean hasTerm(String s, List<String[]> g) {
        for (String[] e : g) if (s.contains(e[0])) return true;
        return false;
    }

    /** 原文转义，词典里的词换成 &lt;x&gt;译法&lt;/x&gt;（最长的词先换） */
    static String wrap(String s, List<String[]> g) {
        StringBuilder b = new StringBuilder(s.length() + 32);
        outer:
        for (int i = 0; i < s.length(); ) {
            for (String[] e : g) {
                if (s.startsWith(e[0], i)) {
                    b.append("<x>").append(esc(e[1])).append("</x>");
                    i += e[0].length();
                    continue outer;
                }
            }
            b.append(esc(String.valueOf(s.charAt(i++))));
        }
        return b.toString();
    }

    // ---------- 连接测试（单次进行、可取消、成功才保存） ----------

    private static final AtomicInteger gen = new AtomicInteger();
    private static final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "tingye-deepl-timer");
        t.setDaemon(true);
        return t;
    });
    private static Call call;
    private static boolean busy;
    private static int seq;
    private static String state = "idle", why = "", msg = "";
    private static long used = -1, limit = -1, usedAt = 0;
    /** 没保存的 Key 草稿：只在内存里 */
    static volatile String draft = "";

    private static void set(String st, String k, String m) {
        state = st;
        why = k;
        msg = m;
        seq++;
    }

    static synchronized boolean busy() {
        return busy;
    }

    static boolean hasHan(String s) {
        for (int i = 0; i < s.length(); i++) if (Character.UnicodeScript.of(s.charAt(i)) == Character.UnicodeScript.HAN) return true;
        return false;
    }

    static boolean hasKana(String s) {
        for (int i = 0; i < s.length(); i++) {
            Character.UnicodeScript u = Character.UnicodeScript.of(s.charAt(i));
            if (u == Character.UnicodeScript.HIRAGANA || u == Character.UnicodeScript.KATAKANA) return true;
        }
        return false;
    }

    static synchronized boolean test(Context ctx, String typed) {
        if (busy) return false;
        Context c = ctx.getApplicationContext() == null ? ctx : ctx.getApplicationContext();
        String key = clean(typed);
        if (key.isEmpty()) {
            set("fail", "empty", "请先粘贴 DeepL 的 API Key");
            return true;
        }
        if (!key.matches("[\\x21-\\x7e]{10,200}")) {
            set("fail", "format", "这不像 DeepL 的 API Key，请重新复制");
            return true;
        }
        if (!free(key)) {
            set("fail", "paid", "这不是 DeepL API Free 的 Key（免费版的 Key 结尾是 :fx）。听页只用免费版，避免产生费用。");
            return true;
        }
        busy = true;
        final int my = gen.incrementAndGet();
        final Call cl = new Call();
        call = cl;
        set("testing", "", "正在测试…");
        timer.schedule(() -> timeout(my, cl), LIMIT_MS, TimeUnit.MILLISECONDS);
        new Thread(() -> run(c, key, my, cl), "tingye-deepl-test").start();
        return true;
    }

    private static synchronized void timeout(int my, Call cl) {
        if (gen.get() != my || !busy) return;
        gen.incrementAndGet();
        cl.abort();
        busy = false;
        set("fail", "timeout", "测试超时：DeepL " + LIMIT_MS / 1000 + " 秒内没有返回，请检查网络后重试");
    }

    private static void run(Context c, String key, int my, Call cl) {
        try {
            String zh = net.translate(cl, key, "JA", SAMPLE, false, 15000);
            if (zh == null || !hasHan(zh) || hasKana(zh)) throw new Fail(200, "bad", "DeepL 返回的不是中文译文，请重试");
            long[] u = null;
            try {
                u = net.usage(cl, key);
            } catch (IOException ignored) {
            }
            synchronized (Dl.class) {
                if (gen.get() != my) return;
                busy = false;
                if (!Keys.DEEPL.write(c, key)) {
                    set("fail", "save", "测试成功，保存失败：" + (Keys.DEEPL.error.isEmpty() ? "手机存储写入失败" : Keys.DEEPL.error) + "。原来的设置没动");
                    return;
                }
                pausedUntil = 0;
                pauseWhy = "";
                if (u != null) {
                    used = u[0];
                    limit = u[1];
                    usedAt = System.currentTimeMillis();
                }
                draft = "";
                set("ok", "", "已连接 DeepL 免费版。试译：" + (zh.length() > 40 ? zh.substring(0, 40) + "…" : zh));
            }
        } catch (IOException e) {
            synchronized (Dl.class) {
                if (gen.get() != my) return;
                busy = false;
                set("fail", kindOf(e), message(e) + (Keys.DEEPL.read(c).isEmpty() ? "" : "（原来的设置没动）"));
            }
        } catch (RuntimeException e) {
            synchronized (Dl.class) {
                if (gen.get() != my) return;
                busy = false;
                set("fail", "other", "测试出错：" + e.getClass().getSimpleName());
            }
        }
    }

    static synchronized void cancel() {
        gen.incrementAndGet();
        if (call != null) call.abort();
        if (busy) set("idle", "cancel", "已取消，原来的设置没动");
        busy = false;
    }

    /** 断开：删 Key、关掉所有 App 的 DeepL 授权，之后只用本机翻译 */
    static synchronized void disconnect(Context ctx) {
        Context c = ctx.getApplicationContext() == null ? ctx : ctx.getApplicationContext();
        gen.incrementAndGet();
        if (call != null) call.abort();
        busy = false;
        draft = "";
        Keys.DEEPL.erase(c);
        Global.clearDlApps(c);
        used = limit = -1;
        pausedUntil = 0;
        pauseWhy = "";
        set("idle", "off", "已断开 DeepL。之后只用本机翻译");
    }

    /** 查一下本月用量（页面打开时，最多 10 分钟查一次） */
    static void refreshUsage(Context c) {
        String key = Keys.DEEPL.read(c);
        if (key.isEmpty() || System.currentTimeMillis() - usedAt < 600_000L) return;
        usedAt = System.currentTimeMillis();
        new Thread(() -> {
            try {
                long[] u = net.usage(null, key);
                synchronized (Dl.class) {
                    used = u[0];
                    limit = u[1];
                }
            } catch (IOException ignored) {
            }
        }, "tingye-deepl-usage").start();
    }

    static synchronized JSONObject status(Context c) {
        JSONObject o = new JSONObject();
        try {
            String key = Keys.DEEPL.read(c);
            o.put("connected", !key.isEmpty()).put("mask", Keys.mask(key)).put("keyStore", Keys.DEEPL.storage(c))
                    .put("state", state).put("kind", why).put("msg", msg).put("seq", seq).put("busy", busy)
                    .put("used", used).put("limit", limit).put("draft", draft)
                    .put("paused", System.currentTimeMillis() < pausedUntil ? pauseWhy : "");
        } catch (JSONException ignored) {
        }
        return o;
    }

    static synchronized void resetForTest() {
        gen.incrementAndGet();
        busy = false;
        draft = "";
        used = limit = -1;
        usedAt = 0;
        pausedUntil = 0;
        pauseWhy = "";
        set("idle", "", "");
    }

    // ---------- 真正的网络请求 ----------

    static final class Http implements Net {
        private static HttpURLConnection open(String path, String key, int readMs) throws IOException {
            HttpURLConnection h = (HttpURLConnection) new URL(HOST + path).openConnection();
            h.setConnectTimeout(8000);
            h.setReadTimeout(readMs);
            h.setRequestProperty("Authorization", "DeepL-Auth-Key " + key);
            h.setRequestProperty("User-Agent", "Tingye-Android/1.0");
            return h;
        }

        private static byte[] readAll(InputStream in) throws IOException {
            if (in == null) return new byte[0];
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            in.close();
            return out.toByteArray();
        }

        private static String detail(byte[] b) {
            try {
                String m = new JSONObject(new String(b, StandardCharsets.UTF_8)).optString("message", "");
                return m.length() > 80 ? m.substring(0, 80) : m;
            } catch (JSONException e) {
                return "";
            }
        }

        @Override
        public String translate(Call call, String key, String src, String text, boolean xml, int readMs) throws IOException {
            String target = "ZH-HANS";
            boolean retriedNet = false;
            for (int attempt = 0; attempt < 3; attempt++) {
                JSONObject body = new JSONObject();
                try {
                    body.put("text", new JSONArray().put(text));
                    body.put("source_lang", src);
                    body.put("target_lang", target);
                    if (xml) {
                        body.put("tag_handling", "xml");
                        body.put("ignore_tags", new JSONArray().put("x"));
                    }
                } catch (JSONException e) {
                    throw new IOException(e.getMessage());
                }
                HttpURLConnection h = open("/v2/translate", key, readMs);
                try {
                    if (call != null) call.attach(h);
                    h.setRequestMethod("POST");
                    h.setDoOutput(true);
                    h.setRequestProperty("Content-Type", "application/json");
                    try (OutputStream os = h.getOutputStream()) {
                        os.write(body.toString().getBytes(StandardCharsets.UTF_8));
                    }
                    int code = h.getResponseCode();
                    byte[] b = readAll(code < 400 ? h.getInputStream() : h.getErrorStream());
                    if (code == 200) {
                        JSONArray t = new JSONObject(new String(b, StandardCharsets.UTF_8)).optJSONArray("translations");
                        if (t == null || t.length() == 0) throw new Fail(200, "bad", "DeepL 没有返回译文");
                        return t.getJSONObject(0).optString("text", "");
                    }
                    String d = detail(b);
                    // 旧接口不认识 ZH-HANS 时改用 ZH 再试一次
                    if (code == 400 && attempt == 0 && d.toLowerCase(Locale.ROOT).contains("target_lang")) {
                        target = "ZH";
                        continue;
                    }
                    throw new Fail(code, kind(code), reason(code, d));
                } catch (JSONException e) {
                    throw new Fail(200, "bad", "DeepL 返回的内容看不懂");
                } catch (IOException e) {
                    if (call != null && call.aborted()) throw new Fail(0, "cancel", "已取消");
                    // 连接半路被系统断开：换一条新连接再试一次
                    if (!retriedNet && !(e instanceof Fail) && NetErr.transientNet(e)) {
                        retriedNet = true;
                        try {
                            Thread.sleep(300);
                        } catch (InterruptedException ie) {
                            Thread.currentThread().interrupt();
                            throw e;
                        }
                        continue;
                    }
                    throw e;
                } finally {
                    h.disconnect();
                }
            }
            throw new Fail(400, "bad", "DeepL 拒绝了这次请求");
        }

        @Override
        public long[] usage(Call call, String key) throws IOException {
            HttpURLConnection h = open("/v2/usage", key, 10000);
            try {
                if (call != null) call.attach(h);
                int code = h.getResponseCode();
                byte[] b = readAll(code < 400 ? h.getInputStream() : h.getErrorStream());
                if (code != 200) throw new Fail(code, kind(code), reason(code, detail(b)));
                JSONObject o = new JSONObject(new String(b, StandardCharsets.UTF_8));
                return new long[]{o.optLong("character_count", -1), o.optLong("character_limit", -1)};
            } catch (JSONException e) {
                throw new Fail(200, "bad", "DeepL 返回的内容看不懂");
            } finally {
                h.disconnect();
            }
        }
    }
}

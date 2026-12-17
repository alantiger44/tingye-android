package app.tingye;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Fish Audio 云端合成、声音库与声音复刻。网络调用只在后台线程。一律使用免费模型。 */
final class Tts {
    static final String FREE = "s3-pro-free";
    /** 声音库的分类：标签、说明、搜索词、语言 */
    static final String[][] CATS = {
            {"轻松幽默", "活泼俏皮，适合轻松搞笑的小说", "幽默|搞笑|活泼|俏皮", "zh"},
            {"论文讲解", "清楚平稳，适合论文和知识类文章", "讲解|科普|知识|老师", "zh"},
            {"新闻播音", "字正腔圆，适合论文、新闻、说明文", "新闻播音|播音|新闻|主持", "zh"},
            {"纪录片旁白", "沉稳大气，适合历史、正剧", "纪录片|男旁白|旁白|解说", "zh"},
            {"温柔女声", "柔和亲切，适合言情、日常", "温柔女声|温柔|女声", "zh"},
            {"少年", "青春有活力，适合校园、热血", "少年|男生|少年音", "zh"},
            {"少女", "清亮可爱，适合轻小说", "少女|可爱女声|元气", "zh"},
            {"大叔", "低沉有磁性", "大叔|磁性男声|磁性", "zh"},
            {"老人", "苍老慈祥，适合长辈角色", "老爷爷|老人|老奶奶|奶奶", "zh"},
            {"悬疑", "低沉神秘，适合悬疑、恐怖", "悬疑|恐怖|神秘", "zh"},
            {"英文论文", "英文旁白，适合英文论文", "narrator|documentary|professor|teacher", "en"},
    };
    private static final String API = "https://api.fish.audio";
    private static final long CACHE_LIMIT = 200L * 1024 * 1024;

    private Tts() {}

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("tingye", Context.MODE_PRIVATE);
    }

    /** Fish Audio 的 Key（Android Keystore 加密保存，见 Keys） */
    static String key(Context c) { return Keys.get(c); }

    static String voice(Context c) { return prefs(c).getString("voice", ""); }

    /** 只用免费模型 s3-pro-free（Fish 官方标价 0 元，有合理使用限制） */
    static String model(Context c) { return FREE; }

    static boolean isId(String s) { return s != null && s.matches("[0-9a-f]{32}"); }

    /** 声音库里加进来的声音：[{id,title,src,cat}] */
    static JSONArray voices(Context c) {
        try {
            JSONArray a = new JSONArray(prefs(c).getString("voices", "[]")), out = new JSONArray();
            for (int i = 0; i < a.length() && out.length() < 40; i++) {
                JSONObject v = a.optJSONObject(i);
                if (v != null && isId(v.optString("id")) && !v.optString("title").isEmpty()) out.put(v);
            }
            return out;
        } catch (JSONException e) {
            return new JSONArray();
        }
    }

    static void saveVoices(Context c, JSONArray a) { prefs(c).edit().putString("voices", a.toString()).apply(); }

    /** 朗读声音："calm"（复刻的平静男声）或声音库里的 ID */
    static String cur(Context c) {
        String s = prefs(c).getString("cur", "");
        if ("calm".equals(s) && !voice(c).isEmpty()) return s;
        if (isId(s) && has(c, s)) return s;
        if (!voice(c).isEmpty()) return "calm";
        JSONArray a = voices(c);
        return a.length() > 0 ? a.optJSONObject(0).optString("id") : "";
    }

    /** 对话声音：""（不区分）、"calm" 或 ID */
    static String dlg(Context c) {
        String s = prefs(c).getString("dlg", "");
        return ("calm".equals(s) && !voice(c).isEmpty()) || (isId(s) && has(c, s)) ? s : "";
    }

    static boolean has(Context c, String id) {
        JSONArray a = voices(c);
        for (int i = 0; i < a.length(); i++) if (id.equals(a.optJSONObject(i).optString("id"))) return true;
        return false;
    }

    static String ref(Context c, String sel) {
        if ("calm".equals(sel)) return voice(c);
        return isId(sel) ? sel : "";
    }

    static String name(Context c, String sel) {
        if (sel.isEmpty()) return "";
        if ("calm".equals(sel)) return "平静男声";
        JSONArray a = voices(c);
        for (int i = 0; i < a.length(); i++) {
            JSONObject v = a.optJSONObject(i);
            if (sel.equals(v.optString("id"))) return v.optString("title");
        }
        return "";
    }

    static boolean ready(Context c) { return !key(c).isEmpty() && !ref(c, cur(c)).isEmpty(); }

    /** 给首页看的声音状态 */
    static JSONObject state(Context c) {
        JSONObject o = new JSONObject();
        try {
            o.put("hasKey", !key(c).isEmpty());
            o.put("cloned", !voice(c).isEmpty());
            o.put("ready", ready(c));
            o.put("cur", cur(c));
            o.put("curName", name(c, cur(c)));
            o.put("dlg", dlg(c));
            o.put("dlgName", name(c, dlg(c)));
            o.put("voices", voices(c));
            o.put("seeded", prefs(c).getBoolean("seeded", false));
            JSONArray cats = new JSONArray();
            for (String[] x : CATS) cats.put(new JSONObject().put("label", x[0]).put("hint", x[1]));
            o.put("cats", cats);
        } catch (JSONException ignored) {
        }
        return o;
    }

    /** 带 HTTP 状态码的失败，消息已是给用户看的中文。 */
    static final class Fail extends IOException {
        final int code;
        /** 原因分类：key / perm / voice / quota / rate / server / bad / other */
        final String kind;

        Fail(int code, String message) {
            this(code, message, "other");
        }

        Fail(int code, String message, String kind) {
            super(message);
            this.code = code;
            this.kind = kind;
        }
    }

    /** 按 Fish Audio 实际返回的状态码和说明分类 */
    static String kind(int code, String detail) {
        String d = detail == null ? "" : detail.toLowerCase(Locale.ROOT);
        if (code == 402 || d.matches(".*(credit|balance|quota|insufficient|payment|billing).*")) return "quota";
        if (code == 401) return "key";
        if (code == 404 || ((code == 400 || code == 403 || code == 422) && d.matches(".*(reference|model|voice|not found).*"))) return "voice";
        if (code == 403) return "perm";
        if (code == 429) return "rate";
        if (code >= 500) return "server";
        return "bad";
    }

    static String reason(int code, String detail, boolean free) {
        switch (kind(code, detail)) {
            case "quota":
                return "Fish Audio 账户额度不足，请查看 Fish Audio 账户额度（听页只用免费模型，不会扣费）";
            case "key":
                return "Key 无效或已撤销，请在 Fish Audio 官网检查。";
            case "voice":
                return "这个账号无法使用当前音色，请换一个声音。";
            case "perm":
                return "这个 Key 没有合成权限，请在 Fish Audio 官网检查 Key 的权限。";
            case "rate":
                return "Fish Audio 请求太频繁，请稍后重试。";
            case "server":
                return "Fish Audio 服务暂时异常（HTTP " + code + "），请稍后重试" + (free ? "（免费模型高峰期会排队）" : "");
            default:
                return "Fish Audio 返回错误（HTTP " + code + "）" + (detail.isEmpty() ? "" : "：" + detail);
        }
    }

    /** 失败原因的分类，网络问题也分开：timeout / net / ssl / cancel */
    static String kindOf(Throwable e) {
        if (e instanceof Fail) return ((Fail) e).kind;
        if (e instanceof java.net.SocketTimeoutException) return "timeout";
        if (e instanceof javax.net.ssl.SSLException) return "ssl";
        if (e instanceof java.net.UnknownHostException || e instanceof java.net.ConnectException
                || e instanceof java.net.NoRouteToHostException) return "net";
        if (e instanceof Cancelled) return "cancel";
        if (transientNet(e)) return "abort";
        return "other";
    }

    static String message(Throwable e) {
        if (e instanceof Fail) return e.getMessage();
        switch (kindOf(e)) {
            case "timeout":
                return "连接 Fish Audio 超时，请检查网络后重试。";
            case "ssl":
                return "和 Fish Audio 的安全连接失败，请检查网络（代理、公共 Wi-Fi 登录页）或手机时间。";
            case "net":
                return "连不上 Fish Audio，请检查手机网络。";
            case "abort":
                return "和 Fish Audio 的连接被系统中断（可能切换了网络或 VPN，或省电模式限制了后台联网）";
            case "cancel":
                return "已取消";
            default:
                String m = e.getMessage();
                return m == null || m.isEmpty() ? "云端合成失败，请重试" : m;
        }
    }

    /** 被用户取消（换 Key、退出页面、断开连接）的请求 */
    static final class Cancelled extends IOException {
        Cancelled() {
            super("已取消");
        }
    }

    /** 一次可以中途取消的网络请求：取消时直接断开连接，迟到的结果不会被使用 */
    static final class Call {
        private volatile HttpURLConnection h;
        private volatile boolean aborted;

        void attach(HttpURLConnection x) throws IOException {
            h = x;
            if (aborted) {
                x.disconnect();
                throw new Cancelled();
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

    private static HttpURLConnection open(String path, String key) throws IOException {
        return open(path, key, 20000, 90000);
    }

    private static HttpURLConnection open(String path, String key, int connectMs, int readMs) throws IOException {
        HttpURLConnection h = (HttpURLConnection) new URL(API + path).openConnection();
        h.setConnectTimeout(connectMs);
        h.setReadTimeout(readMs);
        h.setRequestProperty("Authorization", "Bearer " + key);
        return h;
    }

    private static byte[] readAll(InputStream in) throws IOException {
        if (in == null) return new byte[0];
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        in.close();
        return out.toByteArray();
    }

    private static String detail(byte[] body) {
        try {
            JSONObject o = new JSONObject(new String(body, StandardCharsets.UTF_8));
            String m = o.optString("message", o.optString("reason", ""));
            return m.length() > 80 ? m.substring(0, 80) : m;
        } catch (JSONException e) {
            return "";
        }
    }

    /** 调用 /v1/tts，返回 MP3 字节；繁忙时自动重试两次。 */
    static byte[] speak(String key, String model, Object voice, String text) throws IOException {
        return request(null, key, model, voice, text, 20000, 90000, 2);
    }

    /** 连接测试、试听用：和正式朗读同一个接口、同一个免费模型，只试一次，超时更短，可以中途取消 */
    static byte[] speakOnce(Call call, String key, String voice, String text) throws IOException {
        return request(call, key, FREE, voice, text, 10000, 30000, 0);
    }

    private static byte[] request(Call call, String key, String model, Object voice, String text, int connectMs, int readMs, int retries) throws IOException {
        JSONObject body = new JSONObject();
        try {
            body.put("text", text);
            body.put("reference_id", voice);
            body.put("format", "mp3");
            body.put("mp3_bitrate", 64);
            body.put("latency", "balanced");
            body.put("normalize", true);
        } catch (JSONException e) {
            throw new IOException(e.getMessage());
        }
        byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
        for (int attempt = 0; ; attempt++) {
            HttpURLConnection h = open("/v1/tts", key, connectMs, readMs);
            try {
                if (call != null) call.attach(h);
                h.setRequestMethod("POST");
                h.setDoOutput(true);
                h.setRequestProperty("Content-Type", "application/json");
                h.setRequestProperty("model", model);
                OutputStream os = h.getOutputStream();
                os.write(payload);
                os.close();
                int code = h.getResponseCode();
                if (code == 200) {
                    byte[] audio = readAll(h.getInputStream());
                    if (audio.length < 400) throw new Fail(200, "云端没有返回有效音频");
                    return audio;
                }
                byte[] err = readAll(h.getErrorStream());
                if ((code == 429 || code >= 500) && attempt < retries) {
                    sleep(1500L * (attempt + 1) * (attempt + 1));
                    continue;
                }
                String d = detail(err);
                throw new Fail(code, reason(code, d, FREE.equals(model)), kind(code, d));
            } catch (IOException e) {
                if (call != null && call.aborted()) throw new Cancelled();
                // 网络连接半路被系统断开（换网络、VPN 重连、复用了已经失效的旧连接）：换一条新连接马上再试
                if (transientNet(e) && attempt < retries) {
                    retried++;
                    sleep(300L * (attempt + 1));
                    continue;
                }
                throw e;
            } finally {
                h.disconnect();
            }
        }
    }

    /** 因为连接半路断开而重试的次数（诊断用） */
    static volatile int retried;

    static boolean transientNet(Throwable e) {
        return NetErr.transientNet(e);
    }

    /** 连接测试用的公共音色：用要测试的 Key 在声音库里找一个使用最多的中文声音。返回 {id, 名字} */
    static String[] testVoice(Call call, String key) throws IOException {
        HttpURLConnection h = open("/model?page_size=10&sort_by=task_count&language=zh", key, 10000, 20000);
        try {
            if (call != null) call.attach(h);
            int code = h.getResponseCode();
            byte[] body = readAll(code < 400 ? h.getInputStream() : h.getErrorStream());
            if (code != 200) {
                String d = detail(body);
                String k = kind(code, d);
                // 查声音库时的 404/403 不是音色问题
                if ("voice".equals(k)) k = code == 403 ? "perm" : "bad";
                throw new Fail(code, reason(code, d, true), k);
            }
            JSONArray items = new JSONObject(new String(body, StandardCharsets.UTF_8)).optJSONArray("items");
            for (int i = 0; items != null && i < items.length(); i++) {
                JSONObject m = items.optJSONObject(i), it = m == null ? null : item(m);
                if (it != null) return new String[]{it.optString("id"), it.optString("title")};
            }
            throw new Fail(0, "声音库里暂时没找到可以用来测试的公共音色，请稍后再试");
        } catch (JSONException e) {
            throw new Fail(0, "声音库返回的内容看不懂");
        } catch (IOException e) {
            if (call != null && call.aborted()) throw new Cancelled();
            throw e;
        } finally {
            h.disconnect();
        }
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }

    /** 引号“”「」里的对话和旁白分开（规则和 iPhone 版一样）。返回 [声音, 文字] 列表。 */
    static List<String[]> turns(String text, String narr, String dlg) {
        List<String[]> out = new ArrayList<>();
        if (dlg.isEmpty() || dlg.equals(narr)) {
            out.add(new String[]{narr, text});
            return out;
        }
        final String open = "“「『", close = "”」』";
        boolean inQ = false;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (open.indexOf(ch) >= 0) break;
            if (close.indexOf(ch) >= 0) { inQ = true; break; }
        }
        StringBuilder cur = new StringBuilder();
        String before = "";
        for (int i = 0; i <= text.length(); i++) {
            char ch = i < text.length() ? text.charAt(i) : 0;
            boolean isOpen = ch != 0 && open.indexOf(ch) >= 0, isClose = ch != 0 && close.indexOf(ch) >= 0;
            if (isClose) cur.append(ch);
            if (isOpen || isClose || ch == 0) {
                if (isOpen) {
                    String prev = cur.length() > 0 ? cur.toString() : (out.isEmpty() ? "" : out.get(out.size() - 1)[1]);
                    prev = prev.trim();
                    before = prev.isEmpty() ? "" : prev.substring(prev.length() - 1);
                }
                flush(out, cur, inQ, before, narr, dlg);
                if (isOpen) { inQ = true; cur.append(ch); }
                if (isClose) inQ = false;
                continue;
            }
            cur.append(ch);
        }
        if (out.isEmpty()) out.add(new String[]{narr, text});
        return out;
    }

    private static int letters(String t) {
        int n = 0;
        for (int i = 0; i < t.length(); ) {
            int cp = t.codePointAt(i);
            if (Character.isLetterOrDigit(cp)) n++;
            i += Character.charCount(cp);
        }
        return n;
    }

    private static void flush(List<String[]> out, StringBuilder cur, boolean q, String before, String narr, String dlg) {
        String t = cur.toString();
        cur.setLength(0);
        if (t.trim().isEmpty()) return;
        String[] last = out.isEmpty() ? null : out.get(out.size() - 1);
        if (letters(t) == 0) {
            if (last != null) last[1] += t;
            else cur.append(t);
            return;
        }
        boolean said = letters(t) >= 6 || t.substring(1).matches("(?s).*[。！？!?…，,、～~—].*") || before.isEmpty() || "：:，,。！？!?".contains(before);
        String voice = q && said ? dlg : narr;
        if (last != null && last[0].equals(voice)) last[1] += t;
        else out.add(new String[]{voice, t});
    }

    /**
     * 云端模型会把 [ ]、( )、&lt;…&gt; 里的字当成语气指令，不读出来。
     * 送去合成前把这些括号换成逗号停顿（规则和 iPhone 版一样）。
     */
    static String sayable(String t) {
        String s = t.replaceAll("[\\[\\]{}<>()]", ", ").replaceAll("[［］【】〔〕〖〗｛｝＜＞（）]", "，");
        s = s.replaceAll("[ \\t]+,", ",").replaceAll("([，,])(?:[ \\t]*[，,])+", "$1").replaceAll(", {2,}", ", ");
        s = s.replaceAll("([、。！!？?；;：:…“‘「『\\n])[ \\t]*[，,][ \\t]*", "$1");
        s = s.replaceAll("[ \\t]*[，,][ \\t]*([、。.！!？?；;：:…”’」』\\n])", "$1");
        return s.replaceAll("^[\\s，,]+|[\\s，,]+$", "");
    }

    /** 要合成的片段：旁白和对话各一段。以前一次请求放两个声音，云端有时会漏读短的旁白（比如“他说：”）。 */
    static List<String[]> parts(String text, String narr, String dlg) {
        List<String[]> out = new ArrayList<>();
        for (String[] p : turns(text, narr, dlg)) {
            String s = sayable(p[1]);
            if (letters(s) == 0) continue;
            String[] last = out.isEmpty() ? null : out.get(out.size() - 1);
            if (last != null && last[0].equals(p[0])) last[1] += s;
            else out.add(new String[]{p[0], s});
        }
        return out;
    }

    /** 只留 MP3 音频帧：去掉开头的 ID3 标签和 Xing/Info 帧，多段才能直接拼成一条。 */
    static byte[] mp3Body(byte[] b) {
        int i = 0;
        if (b.length > 10 && b[0] == 'I' && b[1] == 'D' && b[2] == '3') {
            i = 10 + ((b[6] & 127) << 21 | (b[7] & 127) << 14 | (b[8] & 127) << 7 | (b[9] & 127)) + ((b[5] & 16) != 0 ? 10 : 0);
        }
        while (i + 4 <= b.length && !((b[i] & 255) == 255 && (b[i + 1] & 0xe0) == 0xe0)) i++;
        if (i + 4 > b.length) return new byte[0];
        int ver = (b[i + 1] >> 3) & 3, bri = (b[i + 2] >> 4) & 15, sri = (b[i + 2] >> 2) & 3, pad = (b[i + 2] >> 1) & 1;
        int[] sr = ver == 3 ? new int[]{44100, 48000, 32000} : ver == 2 ? new int[]{22050, 24000, 16000} : ver == 0 ? new int[]{11025, 12000, 8000} : null;
        int[] br = ver == 3 ? new int[]{0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320} : new int[]{0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160};
        if (sr != null && bri > 0 && bri < 15 && sri < 3) {
            int n = (ver == 3 ? 144 : 72) * br[bri] * 1000 / sr[sri] + pad;
            String head = new String(b, i, Math.min(64, Math.min(n, b.length - i)), StandardCharsets.ISO_8859_1);
            if (head.contains("Xing") || head.contains("Info") || head.contains("VBRI")) i += n;
        }
        return i >= b.length ? new byte[0] : java.util.Arrays.copyOfRange(b, i, b.length);
    }

    /** 合成一段文字（当前朗读声音 + 对话声音），结果缓存在本机。 */
    static File synth(Context c, String text) throws IOException {
        return synth(c, text, ref(c, cur(c)), ref(c, dlg(c)));
    }

    static File synth(Context c, String text, String narr, String dlg) throws IOException {
        return render(c, resolveText(c, text, narr, dlg));
    }

    /** 一段文字 → 真正要合成的片段（发音词典、旁白和对话已分好）。 */
    static List<String[]> resolveText(Context c, String text, String narr, String dlg) throws IOException {
        if (narr.isEmpty()) throw new Fail(0, "请先在首页选择朗读声音");
        List<String[]> parts = new ArrayList<>();
        for (String[] p : parts(applyDict(text, dict(c)), narr, dlg)) parts.add(p);
        return parts;
    }

    /** 声音或词典改过的次数：改之前开始合成的音频不再使用。 */
    static volatile int ver = 0;

    static void bump() {
        ver++;
    }

    /** 网页已经分好的片段 [{voice, text}]（角色声音、发音词典都在网页里处理过）。 */
    static File synthParts(Context c, String json) throws IOException {
        return synthParts(c, json, "", "", cur(c), dlg(c));
    }

    /**
     * pn / pd：网页分片段时用的旁白、对白声音；toN / toD：现在要用的声音。
     * 换了旁白或对白声音后，已经排好队的片段也改用新声音（角色各自的声音不变）。
     */
    static File synthParts(Context c, String json, String pn, String pd, String toN, String toD) throws IOException {
        return render(c, resolve(c, json, pn, pd, toN, toD));
    }

    /** 网页分好的片段 → 真正要合成的片段（换过的旁白、对白已改成现在的声音）。 */
    static List<String[]> resolve(Context c, String json, String pn, String pd, String toN, String toD) throws IOException {
        List<String[]> parts = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(json);
            String narr = ref(c, toN);
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                String v = o.optString("voice", ""), t = sayable(o.optString("text", ""));
                if (!pn.isEmpty() && v.equals(pn)) v = toN;
                else if (!pd.isEmpty() && v.equals(pd)) v = toD.isEmpty() ? toN : toD;
                String r = isId(v) ? v : !v.isEmpty() ? ref(c, v) : "";
                if (r.isEmpty()) r = narr;
                if (letters(t) == 0) continue;
                String[] last = parts.isEmpty() ? null : parts.get(parts.size() - 1);
                if (last != null && last[0].equals(r)) last[1] += t;
                else parts.add(new String[]{r, t});
            }
        } catch (JSONException e) {
            throw new IOException("朗读片段格式不对");
        }
        return parts;
    }

    /** 每个片段单独合成，再拼成一条 MP3，缓存在本机。 */
    private static File render(Context c, List<String[]> parts) throws IOException {
        String model = model(c), key = key(c);
        if (key.isEmpty()) throw new Fail(0, "请先在首页设置 Fish Audio 的 Key");
        File dir = new File(c.getCacheDir(), "tts");
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("无法写入缓存");
        if (parts.isEmpty()) throw new Fail(0, "这段没有可以读的文字");
        for (String[] p : parts) if (p[0].isEmpty()) throw new Fail(0, "请先在首页选择朗读声音");
        // v54 起缓存名换了，旧版本可能漏字的缓存不再使用
        StringBuilder id = new StringBuilder("v54\u0001").append(model);
        for (String[] p : parts) id.append('\u0001').append(p[0]).append('\u0002').append(p[1]);
        File f = new File(dir, hash(id.toString()) + ".mp3");
        if (f.length() > 400) {
            f.setLastModified(System.currentTimeMillis());
            return f;
        }
        byte[] audio;
        if (parts.size() == 1) audio = speak(key, model, parts.get(0)[0], parts.get(0)[1]);
        else {
            java.io.ByteArrayOutputStream all = new java.io.ByteArrayOutputStream();
            for (String[] p : parts) all.write(mp3Body(speak(key, model, p[0], p[1])));
            audio = all.toByteArray();
            if (audio.length < 400) throw new Fail(200, "云端没有返回有效音频");
        }
        File tmp = new File(dir, f.getName() + ".part");
        FileOutputStream out = new FileOutputStream(tmp);
        out.write(audio);
        out.close();
        if (!tmp.renameTo(f)) throw new IOException("无法写入缓存");
        prune(dir);
        return f;
    }

    // ---------- 发音词典：[[词, 读成]]，合成前把词换成同音字 ----------

    static List<String[]> dict(Context c) {
        List<String[]> out = new ArrayList<>();
        String[][] base = {{"单于", "蝉于"}, {"單于", "蟬于"}, {"尉迟", "玉迟"}, {"尉遲", "玉遲"}, {"万俟", "莫其"}, {"萬俟", "莫其"}, {"澹台", "谈台"}, {"澹臺", "談臺"}, {"酆都", "丰都"}};
        java.util.LinkedHashMap<String, String> m = new java.util.LinkedHashMap<>();
        for (String[] e : base) m.put(e[0], e[1]);
        try {
            JSONArray a = new JSONArray(dictJson(c));
            for (int i = 0; i < a.length(); i++) {
                JSONArray e = a.optJSONArray(i);
                if (e != null && !e.optString(0).isEmpty()) m.put(e.optString(0), e.optString(1));
            }
        } catch (JSONException ignored) {
        }
        for (java.util.Map.Entry<String, String> e : m.entrySet()) if (!e.getKey().equals(e.getValue())) out.add(new String[]{e.getKey(), e.getValue()});
        out.sort((x, y) -> y[0].length() - x[0].length());
        return out;
    }

    static String dictJson(Context c) {
        return prefs(c).getString("dict", "[]");
    }

    static void setDict(Context c, String json) {
        try {
            JSONArray a = new JSONArray(json), ok = new JSONArray();
            for (int i = 0; i < a.length() && ok.length() < 500; i++) {
                JSONArray e = a.optJSONArray(i);
                if (e == null) continue;
                String w = e.optString(0).trim(), r = e.optString(1).trim();
                if (w.isEmpty() || w.length() > 20 || r.length() > 40) continue;
                ok.put(new JSONArray().put(w).put(r));
            }
            prefs(c).edit().putString("dict", ok.toString()).apply();
            bump();
        } catch (JSONException ignored) {
        }
    }

    static String applyDict(String t, List<String[]> list) {
        if (list.isEmpty()) return t;
        StringBuilder out = new StringBuilder();
        outer:
        for (int i = 0; i < t.length(); ) {
            for (String[] e : list) if (t.startsWith(e[0], i)) { out.append(e[1]); i += e[0].length(); continue outer; }
            out.append(t.charAt(i++));
        }
        return out.toString();
    }

    // ---------- 离线下载：本机书籍的段落提前合成，存在 files/offline/书ID/ ----------

    static volatile String offTitle = "", offErr = "", offBook = "";
    static volatile int offDone, offTotal;
    static volatile boolean offRunning;

    private static File offDir(Context c, String book) {
        return new File(new File(c.getFilesDir(), "offline"), book.replaceAll("[^0-9a-f]", ""));
    }

    /** 1.0.9 的离线文件名（只认旁白、对白）；1.0.7/1.0.8 只认文字。现在只在没网时拿来顶上。 */
    private static String offName(String narrRef, String dlgRef, String text) {
        return hash("off551\u0001" + narrRef + "\u0001" + dlgRef + "\u0001" + text) + ".mp3";
    }

    /** 离线文件名 = 模型 + 真正要合成的每一段（声音和文字）：人物声音、读音改了都对不上，就会联网用新设置读。 */
    static String partsName(Context c, List<String[]> parts) {
        StringBuilder id = new StringBuilder("off553\u0001").append(model(c));
        for (String[] p : parts) id.append('\u0001').append(p[0]).append('\u0002').append(p[1]);
        return hash(id.toString()) + ".mp3";
    }

    private static String bookOf(String url) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^tingye-book:([0-9a-f]+)/").matcher(url == null ? "" : url);
        return m.find() ? m.group(1) : null;
    }

    /** 这一段有没有和现在设置完全一样的离线录音（只认本机书籍 tingye-book:书ID/章）。 */
    static File offline(Context c, String url, String text, String partsJson, String pn, String pd) {
        String book = bookOf(url);
        if (book == null) return null;
        try {
            List<String[]> parts = partsJson != null ? resolve(c, partsJson, pn, pd, cur(c), dlg(c)) : resolveText(c, text, ref(c, cur(c)), ref(c, dlg(c)));
            File f = new File(offDir(c, book), partsName(c, parts));
            return f.length() > 400 ? f : null;
        } catch (IOException e) {
            return null;
        }
    }

    /** 没网时：这本书以前下载的这段录音（声音、读音可能是旧的）。只在本书里找，不借用别的书。 */
    static File offlineOld(Context c, String url, String text) {
        String book = bookOf(url);
        if (book == null) return null;
        File dir = offDir(c, book);
        List<String> names = new ArrayList<>();
        try {
            JSONObject map = new JSONObject(readText(new File(dir, "texts.json")));
            String n = map.optString(hash(text), "");
            if (!n.isEmpty()) names.add(n);
        } catch (Exception ignored) {
        }
        names.add(offName(ref(c, cur(c)), ref(c, dlg(c)), text));
        names.add(hash(text) + ".mp3");
        for (String n : names) {
            File f = new File(dir, n);
            if (f.length() > 400) return f;
        }
        return null;
    }

    private static String readText(File f) throws IOException {
        try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
            return out.toString("UTF-8");
        }
    }

    private static void writeText(File f, String s) throws IOException {
        File tmp = new File(f.getPath() + ".part");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(s.getBytes("UTF-8"));
        }
        if (!tmp.renameTo(f)) throw new IOException("手机空间不足");
    }

    static void removeOffline(Context c, String book) {
        File dir = offDir(c, book);
        File[] all = dir.listFiles();
        if (all != null) for (File f : all) //noinspection ResultOfMethodCallIgnored
            f.delete();
        //noinspection ResultOfMethodCallIgnored
        dir.delete();
    }

    static JSONObject offlineState() {
        JSONObject o = new JSONObject();
        try {
            o.put("running", offRunning).put("done", offDone).put("total", offTotal).put("title", offTitle).put("err", offErr).put("book", offBook);
        } catch (JSONException ignored) {
        }
        return o;
    }

    /**
     * {title, book, chapters:[{name, text}], items:[{t, p:[{voice,text}]}]}
     * 网页小说：chapters 存成一本本机书籍；本机书籍：给 book。之后按顺序合成每一段。
     */
    static synchronized boolean startDownload(Context c, String json) {
        if (offRunning) return false;
        final JSONObject o;
        try {
            o = new JSONObject(json);
        } catch (JSONException e) {
            return false;
        }
        offRunning = true;
        offErr = "";
        offDone = 0;
        offTotal = 0;
        offTitle = o.optString("title");
        Context app = c.getApplicationContext();
        new Thread(() -> {
            try {
                String book = o.optString("book");
                JSONArray chs = o.optJSONArray("chapters");
                if (chs != null && chs.length() > 0) book = Books.importJson(app, new JSONObject().put("title", offTitle).put("chapters", chs).toString(), "web");
                if (!book.matches("[0-9a-f]+")) throw new IOException("没找到要下载的书");
                offBook = book;
                File dir = offDir(app, book);
                if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("手机空间不足");
                JSONArray items = o.getJSONArray("items");
                offTotal = items.length();
                // 开始下载时的声音：下载过程中换声音也不会混在一起
                String toN = cur(app), toD = dlg(app), pn = o.optString("n"), pd = o.optString("d");
                String nRef = ref(app, toN), dRef = ref(app, toD);
                // 文字 → 录音文件：换了设置、又没网时，用这本书以前下载的录音顶上
                File mapFile = new File(dir, "texts.json");
                JSONObject map;
                try {
                    map = new JSONObject(readText(mapFile));
                } catch (Exception e) {
                    map = new JSONObject();
                }
                try {
                    for (int i = 0; i < items.length(); i++) {
                        JSONObject it = items.getJSONObject(i);
                        String t = it.optString("t").trim();
                        JSONArray p = it.optJSONArray("p");
                        List<String[]> parts = p != null ? resolve(app, p.toString(), pn, pd, toN, toD) : resolveText(app, t, nRef, dRef);
                        File f = new File(dir, partsName(app, parts));
                        if (f.length() <= 400) {
                            copy(render(app, parts), f);
                            if (f.length() <= 400) throw new IOException("存不进手机，可能空间不够");
                        }
                        map.put(hash(t), f.getName());
                        offDone = i + 1;
                        if (offDone % 20 == 0) writeText(mapFile, map.toString());
                    }
                } finally {
                    try {
                        writeText(mapFile, map.toString());
                    } catch (IOException ignored) {
                    }
                }
            } catch (Exception e) {
                offErr = message(e);
            } finally {
                offRunning = false;
            }
        }, "offline").start();
        return true;
    }

    private static void copy(File from, File to) throws IOException {
        File tmp = new File(to.getPath() + ".part");
        try (java.io.FileInputStream in = new java.io.FileInputStream(from); FileOutputStream out = new FileOutputStream(tmp)) {
            byte[] buf = new byte[16384];
            for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
        }
        if (!tmp.renameTo(to)) throw new IOException("无法写入离线音频");
    }

    // ---------- 声音库 ----------

    /** 检查 Key 能不能用 */
    static void checkKey(String key) throws IOException {
        HttpURLConnection h = open("/model?page_size=1&self=true", key);
        try {
            int code = h.getResponseCode();
            byte[] body = readAll(code < 400 ? h.getInputStream() : h.getErrorStream());
            if (code == 401 || code == 403) throw new Fail(code, "Key 不能用：" + reason(code, detail(body), true));
        } finally {
            h.disconnect();
        }
    }

    private static JSONObject item(JSONObject m) {
        String id = m.optString("_id", "");
        if (!isId(id)) return null;
        String vis = m.optString("visibility", "public"), state = m.optString("state", "trained"), type = m.optString("type", "tts");
        if (!"public".equals(vis) || !"trained".equals(state) || !"tts".equals(type) || m.optBoolean("dmca_taken_down", false)) return null;
        try {
            JSONObject o = new JSONObject();
            String title = m.optString("title", "未命名").replaceAll("\\s+", " ").trim();
            String desc = m.optString("description", "").replaceAll("\\s+", " ").trim();
            o.put("id", id);
            o.put("title", title.length() > 24 ? title.substring(0, 24) : title);
            o.put("desc", desc.length() > 90 ? desc.substring(0, 90) : desc);
            o.put("uses", m.optLong("task_count", 0));
            JSONArray langs = m.optJSONArray("languages");
            o.put("langs", langs == null ? new JSONArray() : langs);
            return o;
        } catch (JSONException e) {
            return null;
        }
    }

    /** 搜索 Fish Audio 公共声音库，按使用次数排序。 */
    static JSONArray search(Context c, String q, String lang, int page) throws IOException {
        StringBuilder path = new StringBuilder("/model?page_size=15&sort_by=task_count&page_number=").append(Math.max(1, page));
        if (q != null && !q.isEmpty()) path.append("&title=").append(URLEncoder.encode(q, "UTF-8"));
        if (lang != null && !lang.isEmpty()) path.append("&language=").append(lang);
        HttpURLConnection h = open(path.toString(), key(c));
        try {
            int code = h.getResponseCode();
            byte[] body = readAll(code < 400 ? h.getInputStream() : h.getErrorStream());
            if (code != 200) throw new Fail(code, reason(code, detail(body), true));
            JSONObject o = new JSONObject(new String(body, StandardCharsets.UTF_8));
            JSONArray items = o.optJSONArray("items"), out = new JSONArray();
            if (items == null) return out;
            for (int i = 0; i < items.length(); i++) {
                JSONObject m = items.optJSONObject(i);
                JSONObject it = m == null ? null : item(m);
                if (it == null) continue;
                JSONArray langs = it.optJSONArray("langs");
                boolean okLang = lang == null || lang.isEmpty() || langs == null || langs.length() == 0;
                for (int k = 0; !okLang && k < langs.length(); k++) okLang = langs.optString(k).toLowerCase().startsWith(lang);
                if (okLang) out.put(it);
            }
            return out;
        } catch (JSONException e) {
            throw new Fail(0, "声音库返回的内容看不懂");
        } finally {
            h.disconnect();
        }
    }

    /** 一个分类：把几个搜索词的结果合并 */
    static JSONArray searchCat(Context c, int cat, int page) throws IOException {
        String[] x = CATS[cat];
        JSONArray out = new JSONArray();
        Set<String> seen = new HashSet<>();
        for (String q : x[2].split("\\|")) {
            JSONArray r = search(c, q, x[3], page);
            for (int i = 0; i < r.length(); i++) {
                JSONObject it = r.optJSONObject(i);
                if (seen.add(it.optString("id"))) out.put(it);
            }
            if (out.length() >= 15) break;
        }
        return out;
    }

    /** 查一个声音的名字（粘贴 ID 时用） */
    static String title(Context c, String id) throws IOException {
        HttpURLConnection h = open("/model/" + id, key(c));
        try {
            int code = h.getResponseCode();
            byte[] body = readAll(code < 400 ? h.getInputStream() : h.getErrorStream());
            if (code == 404) throw new Fail(404, "找不到这个声音");
            if (code != 200) throw new Fail(code, reason(code, detail(body), true));
            return new JSONObject(new String(body, StandardCharsets.UTF_8)).optString("title", "新声音");
        } catch (JSONException e) {
            return "新声音";
        } finally {
            h.disconnect();
        }
    }

    /** 加一个声音到列表，名字重复时加编号。返回最终名字。 */
    static synchronized String add(Context c, String id, String title, String src, String cat) {
        JSONArray a = voices(c);
        for (int i = 0; i < a.length(); i++) if (id.equals(a.optJSONObject(i).optString("id"))) return a.optJSONObject(i).optString("title");
        title = title == null ? "" : title.replaceAll("\\s+", " ").trim();
        if (title.isEmpty()) title = "新声音";
        if (title.length() > 16) title = title.substring(0, 16);
        Set<String> names = new HashSet<>();
        names.add("平静男声");
        for (int i = 0; i < a.length(); i++) names.add(a.optJSONObject(i).optString("title"));
        String name = title;
        for (int n = 2; names.contains(name); n++) name = title + " " + n;
        try {
            a.put(new JSONObject().put("id", id).put("title", name).put("src", src == null ? "" : src).put("cat", cat == null ? "" : cat));
        } catch (JSONException ignored) {
        }
        saveVoices(c, a);
        return name;
    }

    static synchronized void remove(Context c, String id) {
        JSONArray a = voices(c), out = new JSONArray();
        for (int i = 0; i < a.length(); i++) if (!id.equals(a.optJSONObject(i).optString("id"))) out.put(a.optJSONObject(i));
        saveVoices(c, out);
        SharedPreferences.Editor e = prefs(c).edit();
        if (id.equals(prefs(c).getString("cur", ""))) e.remove("cur");
        if (id.equals(prefs(c).getString("dlg", ""))) e.remove("dlg");
        e.apply();
    }

    /** 第一次用：每一类挑一个使用次数最多的声音 */
    static synchronized int seed(Context c) throws IOException {
        if (key(c).isEmpty() || prefs(c).getBoolean("seeded", false)) return 0;
        JSONArray a = voices(c);
        Set<String> have = new HashSet<>(), cats = new HashSet<>();
        if (!voice(c).isEmpty()) have.add(voice(c));
        for (int i = 0; i < a.length(); i++) {
            have.add(a.optJSONObject(i).optString("id"));
            cats.add(a.optJSONObject(i).optString("cat"));
        }
        int added = 0;
        for (String[] x : CATS) {
            if (cats.contains(x[0])) continue;
            JSONObject pick = null;
            for (String q : x[2].split("\\|")) {
                JSONArray r = search(c, q, x[3], 1);
                for (int i = 0; i < r.length() && pick == null; i++) {
                    JSONObject it = r.optJSONObject(i);
                    if (!have.contains(it.optString("id"))) pick = it;
                }
                if (pick != null) break;
            }
            if (pick == null) continue;
            have.add(pick.optString("id"));
            add(c, pick.optString("id"), x[0], pick.optString("title"), x[0]);
            added++;
        }
        prefs(c).edit().putBoolean("seeded", true).apply();
        return added;
    }

    private static void prune(File dir) {
        File[] all = dir.listFiles();
        if (all == null) return;
        long total = 0;
        for (File x : all) total += x.length();
        if (total < CACHE_LIMIT) return;
        Arrays.sort(all, Comparator.comparingLong(File::lastModified));
        for (File x : all) {
            if (total < CACHE_LIMIT * 3 / 4) break;
            total -= x.length();
            //noinspection ResultOfMethodCallIgnored
            x.delete();
        }
    }

    static void clearCache(Context c) {
        File[] all = new File(c.getCacheDir(), "tts").listFiles();
        if (all == null) return;
        for (File x : all) {
            //noinspection ResultOfMethodCallIgnored
            x.delete();
        }
    }

    /** 用样音在自己的 Fish Audio 账号里复刻一个私有声音，返回声音 ID。 */
    static String cloneVoice(String key, byte[] wav, String title) throws IOException {
        String b = "----tingye" + System.nanoTime();
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        field(body, b, "type", "tts");
        field(body, b, "title", title);
        field(body, b, "train_mode", "fast");
        field(body, b, "visibility", "private");
        field(body, b, "enhance_audio_quality", "true");
        body.write(("--" + b + "\r\nContent-Disposition: form-data; name=\"voices\"; filename=\"calm.wav\"\r\n"
                + "Content-Type: audio/wav\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        body.write(wav);
        body.write(("\r\n--" + b + "--\r\n").getBytes(StandardCharsets.UTF_8));
        HttpURLConnection h = open("/model", key);
        try {
            h.setReadTimeout(120000);
            h.setRequestMethod("POST");
            h.setDoOutput(true);
            h.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + b);
            OutputStream os = h.getOutputStream();
            body.writeTo(os);
            os.close();
            int code = h.getResponseCode();
            byte[] resp = readAll(code < 400 ? h.getInputStream() : h.getErrorStream());
            if (code != 200 && code != 201) throw new Fail(code, "复刻失败：" + reason(code, detail(resp), false));
            JSONObject o = new JSONObject(new String(resp, StandardCharsets.UTF_8));
            String id = o.optString("_id", "");
            if (id.isEmpty()) throw new Fail(code, "复刻失败：云端没有返回声音 ID");
            if ("failed".equals(o.optString("state"))) throw new Fail(code, "复刻失败：样音无法使用");
            return id;
        } catch (JSONException e) {
            throw new Fail(0, "复刻失败：云端返回的内容看不懂");
        } finally {
            h.disconnect();
        }
    }

    private static void field(ByteArrayOutputStream out, String b, String name, String value) throws IOException {
        out.write(("--" + b + "\r\nContent-Disposition: form-data; name=\"" + name + "\"\r\n\r\n" + value + "\r\n")
                .getBytes(StandardCharsets.UTF_8));
    }

    static String hash(String s) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-1").digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte x : d) sb.append(String.format("%02x", x));
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(s.hashCode());
        }
    }
}

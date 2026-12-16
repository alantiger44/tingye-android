package app.tingye;

import android.media.AudioFormat;
import android.os.Bundle;
import android.os.SystemClock;
import android.speech.tts.SynthesisCallback;
import android.speech.tts.SynthesisRequest;
import android.speech.tts.TextToSpeech;
import android.speech.tts.TextToSpeechService;
import android.speech.tts.Voice;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 系统朗读引擎「听页 · AI 翻译朗读」。
 * <p>
 * 阅读器（如 Play 图书）把一段文字交过来 → 清洗 → 判断语种 → 外语用本机 ML Kit 翻译成中文
 * → 借用手机里另一个引擎（如 Google 语音引擎）合成中文 → 取出 PCM 分块交回系统。
 * 默认全程在本机处理；Fish 云端声音只在用户打开开关并勾选了来源 App 时才用。
 * 不把译文时长硬套回原文高亮，不伪造逐字同步。
 */
public class TingyeTtsService extends TextToSpeechService {

    private static final String[] NAMES = {"ja-JP", "en-US", "zh-CN"};

    /** 当前有效的请求代号。停止或来了新请求，代号就变，旧请求看到后停止写入 */
    private final AtomicInteger latest = new AtomicInteger();
    private volatile String[] loaded = {"jpn", "JPN", ""};
    /** 借用的其他引擎（只在合成线程上使用） */
    private volatile SysVoice voice;
    /** 同一个 App 最近判断出的语种：App → [语种, 时间] */
    private final Map<String, Object[]> session = new HashMap<>();
    private long lastNotice;
    /** 短期翻译缓存（只在内存里，30 分钟过期，最多 300 条） */
    private final Map<String, Object[]> cache = new LinkedHashMap<String, Object[]>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Object[]> e) {
            return size() > 300;
        }
    };

    @Override
    public void onDestroy() {
        SysVoice v = voice;
        if (v != null) v.close();
        Mt.closeAll();
        super.onDestroy();
    }

    private static boolean ours(String l) {
        return "ja".equals(l) || "en".equals(l) || "zh".equals(l);
    }

    private static String country(String l) {
        switch (l) {
            case "ja":
                return "JPN";
            case "en":
                return "USA";
            default:
                return "CHN";
        }
    }

    // ---------- 语种声明：输入支持日、英、中；输出统一是中文声音 ----------

    @Override
    protected int onIsLanguageAvailable(String lang, String country, String variant) {
        String l = Global.norm(lang);
        if (!ours(l)) return TextToSpeech.LANG_NOT_SUPPORTED;
        if (country != null && country.equalsIgnoreCase(country(l))) return TextToSpeech.LANG_COUNTRY_AVAILABLE;
        return TextToSpeech.LANG_AVAILABLE;
    }

    @Override
    protected String[] onGetLanguage() {
        return loaded;
    }

    @Override
    protected int onLoadLanguage(String lang, String country, String variant) {
        int r = onIsLanguageAvailable(lang, country, variant);
        if (r >= TextToSpeech.LANG_AVAILABLE) loaded = new String[]{lang, country == null ? "" : country, ""};
        return r;
    }

    @Override
    public List<Voice> onGetVoices() {
        List<Voice> out = new ArrayList<>();
        for (String n : NAMES)
            out.add(new Voice(n, Locale.forLanguageTag(n), Voice.QUALITY_NORMAL, Voice.LATENCY_NORMAL, false, new HashSet<>()));
        return out;
    }

    @Override
    public String onGetDefaultVoiceNameFor(String lang, String country, String variant) {
        switch (Global.norm(lang)) {
            case "ja":
                return "ja-JP";
            case "en":
                return "en-US";
            case "zh":
                return "zh-CN";
            default:
                return null;
        }
    }

    @Override
    public int onIsValidVoiceName(String name) {
        for (String n : NAMES) if (n.equals(name)) return TextToSpeech.SUCCESS;
        return TextToSpeech.ERROR;
    }

    @Override
    public int onLoadVoice(String name) {
        if (onIsValidVoiceName(name) != TextToSpeech.SUCCESS) return TextToSpeech.ERROR;
        Locale l = Locale.forLanguageTag(name);
        loaded = new String[]{l.getISO3Language(), l.getISO3Country(), ""};
        return TextToSpeech.SUCCESS;
    }

    @Override
    protected void onStop() {
        latest.incrementAndGet();
        SysVoice v = voice;
        if (v != null) v.stop();
    }

    // ---------- 合成 ----------

    /** 把声音交给系统，负责 start / 分块 / done，保证 done 或 error 只调一次 */
    private final class Out {
        final SynthesisCallback cb;
        final int me;
        final Global.Rec r;
        final long t0;
        int rate;
        boolean started, closed;

        Out(SynthesisCallback cb, int me, Global.Rec r, long t0) {
            this.cb = cb;
            this.me = me;
            this.r = r;
            this.t0 = t0;
        }

        boolean stopped() {
            return latest.get() != me;
        }

        /** 写一段声音。被停止或宿主不再接收时返回 false */
        boolean write(Wav.Pcm p) {
            if (closed || stopped()) return false;
            if (!started) {
                if (cb.start(p.rate, AudioFormat.ENCODING_PCM_16BIT, 1) != TextToSpeech.SUCCESS) {
                    closed = true;
                    return false;
                }
                rate = p.rate;
                started = true;
                r.first = SystemClock.elapsedRealtime() - t0;
            }
            short[] d = p.rate == rate ? p.data : Audio.resample(p.data, p.rate, rate);
            int step = Math.max(1, cb.getMaxBufferSize() / 2);
            byte[] buf = new byte[step * 2];
            for (int off = 0; off < d.length; off += step) {
                if (stopped()) return false;
                int n = Math.min(step, d.length - off);
                for (int i = 0; i < n; i++) {
                    short s = d[off + i];
                    buf[2 * i] = (byte) s;
                    buf[2 * i + 1] = (byte) (s >> 8);
                }
                if (cb.audioAvailable(buf, 0, n * 2) != TextToSpeech.SUCCESS) {
                    closed = true;
                    return false;
                }
            }
            return true;
        }

        void done() {
            if (closed) return;
            closed = true;
            if (stopped()) return;
            if (!started) cb.start(16000, AudioFormat.ENCODING_PCM_16BIT, 1);
            cb.done();
        }

        void error(int code) {
            if (closed) return;
            closed = true;
            if (stopped()) return;
            cb.error(code);
        }
    }

    /** 一次请求用到的声音：中文声音（本机或 Fish）和原文声音 */
    private final class Say {
        final Out out;
        final float rate, pitch;
        final String enginePref;
        boolean fish;

        Say(Out out, Global.P p, float rate, float pitch, boolean fish) {
            this.out = out;
            this.rate = rate;
            this.pitch = pitch;
            this.enginePref = p.engine;
            this.fish = fish;
        }

        Wav.Pcm zh(String text) throws IOException {
            if (fish) {
                long t = SystemClock.elapsedRealtime();
                try {
                    Wav.Pcm p = fishPcm(text);
                    out.r.synth += SystemClock.elapsedRealtime() - t;
                    out.r.backend = "Fish 云端（免费模型）";
                    out.r.chunks++;
                    return p;
                } catch (IOException e) {
                    // 断网、额度用完等：这次请求改用本机声音，不中断朗读
                    fish = false;
                    out.r.note = "Fish 失败（" + Tts.message(e) + "），改用本机声音";
                }
            }
            return local(text, Locale.SIMPLIFIED_CHINESE);
        }

        Wav.Pcm local(String text, Locale loc) throws IOException {
            SysVoice v = backend(enginePref);
            long t = SystemClock.elapsedRealtime();
            Wav.Pcm p = v.synth(text, loc, rate, pitch, out::stopped, getCacheDir());
            out.r.synth += SystemClock.elapsedRealtime() - t;
            out.r.backend = "本机：" + v.pkg;
            out.r.chunks++;
            return p;
        }
    }

    private SysVoice backend(String pref) throws IOException {
        String pkg = SysVoice.pick(this, pref);
        if (pkg.isEmpty()) throw new IOException("手机里没有其他朗读引擎，无法出声。请安装“Google 语音识别和语音合成”");
        SysVoice v = voice;
        if (v == null || !v.pkg.equals(pkg)) {
            if (v != null) v.close();
            v = new SysVoice(this, pkg);
            voice = v;
        }
        return v;
    }

    private Wav.Pcm fishPcm(String text) throws IOException {
        byte[] mp3 = Tts.speak(Tts.key(this), Tts.model(this), Tts.ref(this, Tts.cur(this)), text);
        File tmp = File.createTempFile("fish", ".mp3", getCacheDir());
        try {
            try (FileOutputStream o = new FileOutputStream(tmp)) {
                o.write(mp3);
            }
            Audio.Pcm p = Audio.decode(tmp);
            return new Wav.Pcm(p.data, p.rate);
        } finally {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        }
    }

    @Override
    protected void onSynthesizeText(SynthesisRequest req, SynthesisCallback cb) {
        final int me = latest.incrementAndGet();
        final long t0 = SystemClock.elapsedRealtime();
        Global.Rec r = new Global.Rec();
        r.id = Global.nextId(this);
        r.app = Global.appOf(this, req.getCallerUid());
        r.hint = Global.norm(req.getLanguage());
        CharSequence cs = req.getCharSequenceText();
        String raw = cs == null ? "" : cs.toString();
        r.len = raw.length();
        Out out = new Out(cb, me, r, t0);
        try {
            Bundle params = req.getParams();
            if (params != null && params.getBoolean(Global.MARK, false)) {
                // 听页借用的引擎把请求转回了听页自己：立刻拒绝，绝不再往下调用
                r.note = "检测到递归：后端引擎把请求转回了听页，已拒绝";
                r.err = r.note;
                r.result = "错误";
                out.error(TextToSpeech.ERROR_SERVICE);
                return;
            }
            Global.touchApp(this, r.app);
            run(req, out, raw);
        } catch (Throwable e) {
            r.result = "错误";
            r.err = "内部错误：" + Mt.reason(e);
            out.error(TextToSpeech.ERROR_SYNTHESIS);
        } finally {
            r.total = SystemClock.elapsedRealtime() - t0;
            if (r.result.isEmpty()) r.result = out.stopped() ? "已停止" : "完成";
            Global.add(this, r);
        }
    }

    private void run(SynthesisRequest req, Out out, String raw) {
        Global.Rec r = out.r;
        Global.P p = Global.load(this);
        r.mode = p.mode;
        float rate = p.rate ? Math.max(10, req.getSpeechRate()) / 100f : 1f;
        float pitch = Math.max(25, req.getPitch()) / 100f;
        String text = Txt.clean(raw, p.notes);
        if (text.isEmpty()) {
            r.result = "空";
            out.done();
            return;
        }
        String sess = sessionLang(r.app);
        String lang = Txt.detect(text, p.lock, r.hint, sess);
        if ("latin".equals(lang)) lang = Mt.latin(text, latinHint(r.hint));
        if ("num".equals(lang)) {
            // 只有数字和符号：智能模式直接用中文读；原文模式跟着上下文
            lang = "orig".equals(p.mode) ? (sess != null ? sess : ours(r.hint) ? r.hint : "zh") : "zh";
        } else {
            remember(r.app, lang);
        }
        r.lang = lang;
        r.kana = Txt.stat(text).kana > 0;
        boolean fish = p.fish && Global.fishApps(this).contains(r.app) && Tts.ready(this);
        Say v = new Say(out, p, rate, pitch, fish);

        if (p.prompt) {
            Global.set(this, "prompt", "0");
            r.note = "先播放了接入提示";
            if (!sayZh(v, Global.PROMPT)) return;
        }
        if ("orig".equals(p.mode)) {
            if (sayIn(v, lang, text)) out.done();
            return;
        }
        if ("zh".equals(lang)) {
            if (sayZh(v, text)) out.done();
            return;
        }
        if (!Mt.source(lang)) {
            stopWith(v, "暂不支持把" + Global.langName(lang) + "翻译成中文（目前只支持日语、英语）",
                    "听页目前只能把日语和英语翻译成中文。", TextToSpeech.ERROR_INVALID_REQUEST);
            return;
        }
        if (!Mt.ready(lang)) {
            if ("orig".equals(p.onMissing)) {
                r.note = Global.langName(lang) + "翻译包未下载，改读原文";
                if (sayIn(v, lang, text)) out.done();
                return;
            }
            stopWith(v, Global.langName(lang) + "翻译包还没下载",
                    Global.langName(lang) + "翻译包还没有下载。请打开听页，在全局翻译朗读里下载后再试。",
                    TextToSpeech.ERROR_NOT_INSTALLED_YET);
            return;
        }
        for (String chunk : Txt.chunks(text, 60, 200)) {
            if (out.stopped()) return;
            String zh = translate(lang, chunk, r);
            if (out.stopped()) return;
            if (zh == null) {
                stopWith(v, "翻译失败：" + r.err, "翻译失败，请稍后再试。", TextToSpeech.ERROR_SYNTHESIS);
                return;
            }
            if (zh.isEmpty()) continue;
            if (!sayZh(v, zh)) return;
        }
        out.done();
    }

    /** 翻译一段。失败重试一次，仍失败返回 null（原因写进 r.err）。 */
    private String translate(String lang, String chunk, Global.Rec r) {
        String key = lang + "|" + chunk;
        long now = System.currentTimeMillis();
        synchronized (cache) {
            Object[] hit = cache.get(key);
            if (hit != null && now - (Long) hit[1] < 30 * 60_000L) return (String) hit[0];
        }
        long t = SystemClock.elapsedRealtime();
        for (int i = 0; i < 2; i++) {
            try {
                String zh = Txt.tidyZh(Mt.translate(lang, chunk, 10_000));
                r.mt += SystemClock.elapsedRealtime() - t;
                if (i > 0) {
                    r.note = "翻译第一次失败（" + r.err + "），重试成功";
                    r.err = "";
                }
                synchronized (cache) {
                    cache.put(key, new Object[]{zh, now});
                }
                return zh;
            } catch (Throwable e) {
                r.err = Mt.reason(e);
            }
        }
        r.mt += SystemClock.elapsedRealtime() - t;
        return null;
    }

    /** 用中文声音读一段中文。返回 false 表示已停止或失败（失败时已经报告给系统）。 */
    private boolean sayZh(Say v, String text) {
        try {
            for (String c : Txt.chunks(text, 60, 200)) {
                if (v.out.stopped()) return false;
                Wav.Pcm pcm = v.zh(c);
                if (pcm == null || !v.out.write(pcm)) return false;
            }
            return true;
        } catch (IOException e) {
            fail(v.out, e);
            return false;
        }
    }

    /** 原文模式：用原语言的声音读 */
    private boolean sayIn(Say v, String lang, String text) {
        try {
            Locale loc = "ja".equals(lang) ? Locale.JAPAN : "en".equals(lang) ? Locale.US : "zh".equals(lang) ? Locale.SIMPLIFIED_CHINESE
                    : "ko".equals(lang) ? Locale.KOREA : Locale.forLanguageTag(lang);
            for (String c : Txt.chunks(text, 60, 200)) {
                if (v.out.stopped()) return false;
                Wav.Pcm pcm = v.local(c, loc);
                if (pcm == null || !v.out.write(pcm)) return false;
            }
            return true;
        } catch (IOException e) {
            fail(v.out, e);
            return false;
        }
    }

    private void fail(Out out, IOException e) {
        out.r.result = "错误";
        out.r.err = e.getMessage() == null ? "合成失败" : e.getMessage();
        out.error(out.r.err.contains("没有其他朗读引擎") || out.r.err.contains("缺少")
                ? TextToSpeech.ERROR_NOT_INSTALLED_YET : TextToSpeech.ERROR_SYNTHESIS);
    }

    /**
     * 无法继续时：2 分钟内第一次先用中文播一句原因（让看不到屏幕的人也知道），然后结束这一段；
     * 之后的请求直接报错，阅读器会停下来，不会一页页空翻。
     */
    private void stopWith(Say v, String err, String notice, int code) {
        Out out = v.out;
        out.r.err = err;
        out.r.result = "错误";
        long now = SystemClock.elapsedRealtime();
        if (notice != null && (lastNotice == 0 || now - lastNotice > 120_000)) {
            lastNotice = now;
            out.r.note = "已播放原因提示";
            if (sayZh(v, notice)) out.done();
            return;
        }
        out.error(code);
    }

    private String sessionLang(String app) {
        synchronized (session) {
            Object[] s = session.get(app);
            if (s == null || System.currentTimeMillis() - (Long) s[1] > 10 * 60_000L) return null;
            return (String) s[0];
        }
    }

    private void remember(String app, String lang) {
        synchronized (session) {
            session.put(app, new Object[]{lang, System.currentTimeMillis()});
        }
    }

    private static String latinHint(String hint) {
        return "en".equals(hint) || "fr".equals(hint) || "de".equals(hint) || "es".equals(hint) ? hint : "en";
    }
}

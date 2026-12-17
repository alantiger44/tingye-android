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
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 系统朗读引擎「听页 · AI 翻译朗读」。
 * <p>
 * 阅读器（如 Play 图书）把一段文字交过来 → 清洗、去注音 → 判断语种 → 外语用本机 ML Kit 翻译成中文
 * → 借用手机里另一个引擎（如 Google 语音引擎）合成中文 → 取出 PCM 分块交回系统。
 * 流水线：播放这一小段的同时，下一小段已经在翻译、在合成，段间不用干等。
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
    /** 一段云端合成最多等多久；超过就这次请求改用本机声音 */
    static int FISH_CAP_MS = 25_000;
    /** DeepL 一段最多等多久 */
    static int DL_READ_MS = 12_000;
    private static final ExecutorService FISH = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "tingye-fish");
        t.setDaemon(true);
        return t;
    });
    private long lastLocalToast;
    /** 最近翻译对照：最多 20 条原文和译文，只在内存里（不写文件、不进诊断报告），听页进程结束就没了 */
    private static final ArrayDeque<org.json.JSONObject> RECENT = new ArrayDeque<>();
    static int RECENT_MAX = 20;

    static void recentAdd(String app, String lang, String src, String zh, String engine) {
        try {
            org.json.JSONObject o = new org.json.JSONObject().put("t", System.currentTimeMillis()).put("app", app).put("lang", lang)
                    .put("src", src.length() > 400 ? src.substring(0, 400) : src).put("zh", zh.length() > 400 ? zh.substring(0, 400) : zh).put("eng", engine);
            synchronized (RECENT) {
                RECENT.addLast(o);
                while (RECENT.size() > RECENT_MAX) RECENT.removeFirst();
            }
        } catch (org.json.JSONException ignored) {
        }
    }

    static org.json.JSONArray recent() {
        org.json.JSONArray a = new org.json.JSONArray();
        synchronized (RECENT) {
            for (org.json.JSONObject o : RECENT) a.put(o);
        }
        return a;
    }

    static void clearRecent() {
        synchronized (RECENT) {
            RECENT.clear();
        }
    }
    /** 短期翻译缓存（只在内存里，30 分钟过期，最多 300 条） */
    private final Map<String, Object[]> cache = new LinkedHashMap<String, Object[]>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Object[]> e) {
            return size() > 300;
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        Crash.install(this);
        // 提前连好中文声音引擎，第一句不用等
        try {
            warm(Global.load(this).engine);
        } catch (Throwable ignored) {
        }
    }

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
        long samples;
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

        long audioMs() {
            return rate > 0 ? samples * 1000 / rate : 0;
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
                samples += n;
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

    /** 要合成的一小段：文字 + 用哪种语言的声音 */
    private static final class Piece {
        final String text;
        final Locale loc;
        /** 云端合成时马上提交（第一句切开后的后半句，和前半句同时合成，接得上） */
        boolean eager;

        Piece(String text, Locale loc) {
            this.text = text;
            this.loc = loc;
        }
    }

    /** 依次给出要合成的小段；没有了返回 null */
    private interface Feed {
        Piece next() throws IOException;
    }

    private static Feed list(List<String> texts, Locale loc) {
        ArrayDeque<String> q = new ArrayDeque<>(texts);
        return () -> q.isEmpty() ? null : new Piece(q.poll(), loc);
    }

    /** 翻译失败（和合成失败分开，便于给出不同的提示） */
    private static final class TranslateFail extends IOException {
        TranslateFail(String m) {
            super(m);
        }
    }

    /**
     * 翻译模式的小段来源：拿到这一段译文的同时，就把下一段原文交给翻译器。
     * 译文再切成适合合成的小段。翻译失败重试一次，仍失败抛 TranslateFail。
     */
    private final class TranslateFeed implements Feed {
        final String lang;
        final List<String> src;
        final List<String[]> gloss;
        final Global.Rec r;
        final Out out;
        final ArrayDeque<String> ready = new ArrayDeque<>();
        int i;
        /** 这次请求用 DeepL（失败一次就改用本机翻译，不再切回） */
        boolean dl;
        com.google.android.gms.tasks.Task<String> pending;
        Txt.Guard pendingGuard;
        Future<String> dlPending;
        int pendingAt = -1;

        TranslateFeed(String lang, List<String> src, List<String[]> gloss, boolean dl, Out out) {
            this.lang = lang;
            this.src = src;
            this.gloss = gloss;
            this.dl = dl;
            this.out = out;
            this.r = out.r;
        }

        private String key(String chunk) {
            return (dl ? "dl|" : "mt|") + lang + "|" + chunk;
        }

        private String cached(String chunk) {
            synchronized (cache) {
                Object[] hit = cache.get(key(chunk));
                if (hit != null && System.currentTimeMillis() - (Long) hit[1] < 30 * 60_000L) return (String) hit[0];
            }
            return null;
        }

        private void prefetch(int k) {
            if (k >= src.size() || cached(src.get(k)) != null) return;
            final String chunk = src.get(k);
            try {
                if (dl) {
                    dlPending = FISH.submit(() -> Dl.translate(TingyeTtsService.this, lang, chunk, gloss, DL_READ_MS));
                } else {
                    pendingGuard = Txt.protect(chunk, gloss);
                    pending = Mt.submit(lang, pendingGuard.text);
                }
                pendingAt = k;
            } catch (Throwable e) {
                pending = null;
                dlPending = null;
            }
        }

        /** 等 DeepL 的结果；停止时返回 null */
        private String awaitDl(Future<String> f) throws Exception {
            long end = SystemClock.elapsedRealtime() + DL_READ_MS + 3000;
            while (true) {
                if (out.stopped()) {
                    f.cancel(true);
                    return null;
                }
                try {
                    return f.get(100, TimeUnit.MILLISECONDS);
                } catch (TimeoutException e) {
                    if (SystemClock.elapsedRealtime() > end) {
                        f.cancel(true);
                        throw new Dl.Fail(0, "timeout", "DeepL 超时没有返回");
                    }
                } catch (ExecutionException e) {
                    Throwable c = e.getCause();
                    throw c instanceof Exception ? (Exception) c : e;
                }
            }
        }

        private String translate(int k) throws TranslateFail {
            String chunk = src.get(k), hit = cached(chunk);
            if (hit != null) {
                if (r.tr.isEmpty()) r.tr = dl ? "DeepL 云端" : "本机 ML Kit";
                return hit;
            }
            long t = SystemClock.elapsedRealtime();
            if (dl) {
                try {
                    Future<String> f = (pendingAt == k && dlPending != null) ? dlPending
                            : FISH.submit(() -> Dl.translate(TingyeTtsService.this, lang, chunk, gloss, DL_READ_MS));
                    String zh = awaitDl(f);
                    r.mt += SystemClock.elapsedRealtime() - t;
                    if (zh == null) return "";   // 已停止
                    zh = Txt.tidyZh(zh);
                    if (zh.isEmpty()) throw new Dl.Fail(200, "bad", "DeepL 返回了空译文");
                    synchronized (cache) {
                        cache.put(key(chunk), new Object[]{zh, System.currentTimeMillis()});
                    }
                    r.tr = "DeepL 云端";
                    recentAdd(r.app, lang, chunk, zh, "DeepL");
                    return zh;
                } catch (Exception e) {
                    // DeepL 不行（断网、额度用完、Key 失效）：这次请求改用本机翻译
                    dl = false;
                    dlPending = null;
                    pendingAt = -1;
                    String why = e instanceof java.io.IOException ? Dl.message(e) : String.valueOf(e.getMessage());
                    r.note = "DeepL 失败（" + why + "），已改用本机翻译";
                    r.tr = r.tr.isEmpty() ? "本机 ML Kit（DeepL 失败后）" : r.tr + " → 本机 ML Kit";
                    if (!Mt.ready(lang)) {
                        r.mt += SystemClock.elapsedRealtime() - t;
                        throw new TranslateFail("DeepL 失败（" + why + "），手机里也没有" + Global.langName(lang) + "翻译包");
                    }
                }
            }
            String err = "";
            for (int a = 0; a < 2; a++) {
                try {
                    boolean usePending = a == 0 && pendingAt == k && pending != null && pendingGuard != null;
                    Txt.Guard gd = usePending ? pendingGuard : Txt.protect(chunk, gloss);
                    com.google.android.gms.tasks.Task<String> task = usePending ? pending : Mt.submit(lang, gd.text);
                    String zh = Txt.restore(Mt.await(task, 10_000), gd);
                    if (zh == null) {
                        // 专名记号被翻译器弄丢了：用老办法（词典直接换成译法）再翻一次，保证不漏读
                        zh = Mt.await(Mt.submit(lang, Txt.applyGlossary(chunk, gloss)), 10_000);
                        r.note = (r.note.isEmpty() ? "" : r.note + "；") + "专名保护没成功，这段改用词典直接替换";
                    }
                    zh = Txt.tidyZh(zh);
                    r.mt += SystemClock.elapsedRealtime() - t;
                    synchronized (cache) {
                        cache.put(key(chunk), new Object[]{zh, System.currentTimeMillis()});
                    }
                    if (a > 0) r.note = (r.note.isEmpty() ? "" : r.note + "；") + "翻译第一次失败（" + err + "），重试成功";
                    if (r.tr.isEmpty()) r.tr = "本机 ML Kit";
                    recentAdd(r.app, lang, chunk, zh, "本机");
                    return zh;
                } catch (Throwable e) {
                    err = Mt.reason(e);
                }
            }
            r.mt += SystemClock.elapsedRealtime() - t;
            throw new TranslateFail(err);
        }

        @Override
        public Piece next() throws IOException {
            while (ready.isEmpty()) {
                if (i >= src.size() || out.stopped()) return null;
                String zh = translate(i);
                i++;
                prefetch(i);   // 下一段原文先交给翻译器，播放这一段时它在后台翻
                ready.addAll(Txt.chunks(zh, 60, 200));
            }
            return new Piece(ready.poll(), Locale.SIMPLIFIED_CHINESE);
        }
    }

    /** 一段已经提交的合成：本机引擎的排队任务，或者正在进行的 Fish 云端合成 */
    private static final class Pending {
        Piece piece;
        SysVoice.Job job;
        SysVoice voice;
        Wav.Pcm pcm;
        Future<Wav.Pcm> fish;
        long fishAt;
        /** 这次请求里云端还没成功过：等前一段云端合成成功再提交，失败时不会多发请求 */
        boolean deferred;
    }

    /** 一次请求用到的声音：中文声音（本机或 Fish）和原文声音 */
    private final class Say {
        final Out out;
        final float rate, pitch;
        final String enginePref;
        boolean fish;
        final List<Pending> open = Collections.synchronizedList(new ArrayList<>());

        Say(Out out, Global.P p, float rate, float pitch, boolean fish) {
            this.out = out;
            this.rate = rate;
            this.pitch = pitch;
            this.enginePref = p.engine;
            this.fish = fish;
        }

        /** 这次请求里云端成功过一段：之后的段可以提前提交 */
        boolean fishOk;
        boolean fishTried;
        final int epoch = Global.cloudEpoch;

        Pending start(Piece pc) throws IOException {
            Pending p = new Pending();
            p.piece = pc;
            if (fish && Locale.SIMPLIFIED_CHINESE.equals(pc.loc)) {
                if (fishOk || !fishTried || pc.eager) submitFish(p);
                else p.deferred = true;
                fishTried = true;
                out.r.chunks++;
                open.add(p);
                return p;
            }
            local(p, true);
            return p;
        }

        private void submitFish(Pending p) {
            p.fishAt = SystemClock.elapsedRealtime();
            final String text = p.piece.text;
            p.fish = FISH.submit(() -> fishPcm(text));
        }

        private void local(Pending p, boolean count) throws IOException {
            p.voice = backend(enginePref);
            String bn = backendNote;
            if (!bn.isEmpty()) {
                backendNote = "";
                out.r.note = out.r.note.isEmpty() ? bn : out.r.note + "；" + bn;
            }
            p.job = p.voice.start(p.piece.text, p.piece.loc, rate, pitch, getCacheDir());
            out.r.backend = "本机：" + p.voice.pkg;
            if (count) out.r.chunks++;
            p.fish = null;
            p.deferred = false;
            open.add(p);
        }

        /** 云端失败：这次请求从这里起改用本机声音（只切换一次，不会再切回云端，也不会重播已经读过的段） */
        private void toLocal(String why) {
            if (!fish) return;
            fish = false;
            out.r.note = "Fish 失败（" + why + "），已切换到本机中文声音";
            localToast();
        }

        Wav.Pcm await(Pending p) throws IOException {
            if (p.pcm != null) return p.pcm;
            long t = SystemClock.elapsedRealtime();
            try {
                if (p.deferred) {
                    p.deferred = false;
                    if (fish && Global.cloudEpoch == epoch) submitFish(p);
                    else {
                        open.remove(p);
                        local(p, false);
                    }
                }
                if (p.fish != null) {
                    Wav.Pcm got = awaitFish(p);
                    if (got != null || out.stopped()) return got;
                    // 云端没成：这一段改用本机读（停止后不会走到这里）
                    open.remove(p);
                    local(p, false);
                }
                return p.voice.await(p.job, out::stopped);
            } finally {
                out.r.synth += SystemClock.elapsedRealtime() - t;
                open.remove(p);
            }
        }

        /** 等云端结果。返回 null：已停止，或者云端失败（这时 fish 已经关掉） */
        private Wav.Pcm awaitFish(Pending p) {
            Future<Wav.Pcm> f = p.fish;
            while (true) {
                if (out.stopped()) {
                    f.cancel(true);   // 停止、翻页、切章：迟到的云端结果直接丢掉
                    return null;
                }
                if (!fish || Global.cloudEpoch != epoch) {
                    f.cancel(true);
                    toLocal(Global.cloudEpoch != epoch ? "云端连接已断开或更换" : "前一段云端失败");
                    return null;
                }
                try {
                    Wav.Pcm pcm = f.get(100, TimeUnit.MILLISECONDS);
                    fishOk = true;
                    out.r.backend = "Fish 云端（免费模型 " + Tts.FREE + "）";
                    return pcm;
                } catch (TimeoutException e) {
                    if (SystemClock.elapsedRealtime() - p.fishAt > FISH_CAP_MS) {
                        f.cancel(true);
                        toLocal("超过 " + FISH_CAP_MS / 1000 + " 秒没有返回");
                        return null;
                    }
                } catch (ExecutionException e) {
                    toLocal(Tts.message(e.getCause() == null ? e : e.getCause()));
                    return null;
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    f.cancel(true);
                    return null;
                } catch (java.util.concurrent.CancellationException e) {
                    toLocal("云端请求被取消");
                    return null;
                }
            }
        }

        /** 放弃还没用上的合成（停止、出错时），删掉临时文件 */
        void dropAll() {
            synchronized (open) {
                for (Pending p : open) {
                    if (p.job != null) p.job.drop();
                    if (p.fish != null) p.fish.cancel(true);
                }
                open.clear();
            }
        }
    }

    /** 重连等待：第一次失败后等 0.3 秒，第二次等 1 秒 */
    static long[] RETRY_WAIT = {300, 1000};
    /** 最近一次连接中文引擎时的情况（重连过、换过引擎），写进这次请求的备注 */
    private volatile String backendNote = "";

    /**
     * 连接中文声音引擎。连不上时（小米等手机后台连别的 App 偶尔会被拒绝）：自动重连 2 次；
     * 还不行就换手机里别的中文引擎。连接失败的实例不再留着复用。
     */
    private synchronized SysVoice backend(String pref) throws IOException {
        java.util.Set<String> bad = new java.util.HashSet<>();
        String first = "";
        int tries = 0;
        while (true) {
            String pkg = SysVoice.pick(this, pref, bad);
            if (pkg.isEmpty()) {
                if (first.isEmpty()) throw new IOException("未找到可用的中文朗读声音：手机里没有其他朗读引擎，请安装“Google 语音识别和语音合成”");
                throw new IOException("中文声音引擎没有响应（" + first + "），已自动重连 " + RETRY_WAIT.length + " 次。小米等手机请在 设置 → 应用 → 听页 打开「自启动」，省电策略选「无限制」，然后再试");
            }
            if (first.isEmpty()) first = pkg;
            SysVoice v = voice;
            if (v != null && (!v.pkg.equals(pkg) || v.failed())) {
                v.close();
                v = null;
                voice = null;
            }
            if (v == null) {
                v = new SysVoice(this, pkg);
                voice = v;
            }
            if (v.ready(6000)) {
                if (tries > 0) backendNote = pkg.equals(first) ? "中文声音引擎第一次没连上，已自动重连成功" : "中文声音引擎（" + first + "）连不上，已改用 " + pkg;
                return v;
            }
            v.close();
            voice = null;
            if (tries < RETRY_WAIT.length && pkg.equals(first)) {
                try {
                    Thread.sleep(RETRY_WAIT[tries]);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException("已停止");
                }
                tries++;
                continue;
            }
            bad.add(pkg);
            tries = Math.max(tries, 1);
        }
    }

    /** 提前连好中文引擎（Google 图书开始朗读前会先发一个空请求），不耽误这次请求 */
    private void warm(String pref) {
        try {
            FISH.submit(() -> {
                try {
                    backend(pref);
                } catch (Throwable ignored) {
                }
            });
        } catch (Throwable ignored) {
        }
    }

    /** 云端失败改用本机时提示一下（2 分钟最多一次） */
    private void localToast() {
        long now = SystemClock.elapsedRealtime();
        if (lastLocalToast != 0 && now - lastLocalToast < 120_000) return;
        lastLocalToast = now;
        try {
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                try {
                    android.widget.Toast.makeText(getApplicationContext(), "已切换到本机中文声音", android.widget.Toast.LENGTH_SHORT).show();
                } catch (Throwable ignored) {
                }
            });
        } catch (Throwable ignored) {
        }
    }

    private Wav.Pcm fishPcm(String text) throws IOException {
        byte[] mp3 = Tts.speak(Tts.key(this), Tts.model(this), Tts.ref(this, Tts.cur(this)), text);
        if (mp3.length > 12 && mp3[0] == 'R' && mp3[1] == 'I' && mp3[2] == 'F' && mp3[3] == 'F') return Wav.parse(mp3);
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

    /**
     * 按顺序合成并写出所有小段。流水线：写（播放）这一段之前，下一段已经提交给引擎。
     * 返回 false 表示已停止或失败（失败时已经报告给系统）。
     */
    private boolean speak(Say v, Feed feed) {
        Out out = v.out;
        try {
            Piece first = feed.next();
            if (first == null) return true;
            // 云端声音：整句合成要好几秒，第一句在逗号处切开，前半句先出声，后半句同时在合成
            if (v.fish && Locale.SIMPLIFIED_CHINESE.equals(first.loc)) {
                String[] hs = Txt.headSplit(first.text, 8, 36);
                if (hs != null) {
                    final Piece tail = new Piece(hs[1], first.loc);
                    tail.eager = true;
                    final Feed rest = feed;
                    feed = new Feed() {
                        boolean gave;

                        @Override
                        public Piece next() throws IOException {
                            if (!gave) {
                                gave = true;
                                return tail;
                            }
                            return rest.next();
                        }
                    };
                    first = new Piece(hs[0], first.loc);
                }
            }
            Pending cur = v.start(first);
            while (cur != null) {
                if (out.stopped()) return false;
                IOException later = null;
                Pending nx = null;
                try {
                    Piece np = feed.next();
                    if (np != null) nx = v.start(np);
                } catch (IOException e) {
                    later = e;   // 下一段出错：先把这一段放完再报告
                }
                Wav.Pcm pcm = v.await(cur);
                if (pcm == null || !out.write(pcm)) return false;
                if (later != null) throw later;
                cur = nx;
            }
            return true;
        } catch (TranslateFail e) {
            stopWith(v, "翻译失败：" + e.getMessage(), "翻译失败，请稍后再试。如果一直失败，请在听页里重新下载翻译包。", TextToSpeech.ERROR_SYNTHESIS);
            return false;
        } catch (IOException e) {
            fail(out, e);
            return false;
        } finally {
            v.dropAll();
        }
    }

    private static Locale localeOf(String lang) {
        return "ja".equals(lang) ? Locale.JAPAN : "en".equals(lang) ? Locale.US : "zh".equals(lang) ? Locale.SIMPLIFIED_CHINESE
                : "ko".equals(lang) ? Locale.KOREA : Locale.forLanguageTag(lang);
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
                r.note = "检测到递归：后端引擎把请求转回了听页，已拒绝。请重新选择中文语音引擎";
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
            Global.stat(this, r, out.audioMs());
        }
    }

    private static float rateOf(Global.P p, SynthesisRequest req) {
        if (!"follow".equals(p.speed)) {
            try {
                return Float.parseFloat(p.speed);
            } catch (NumberFormatException ignored) {
            }
        }
        return p.rate ? Math.max(10, req.getSpeechRate()) / 100f : 1f;
    }

    private void run(SynthesisRequest req, Out out, String raw) {
        Global.Rec r = out.r;
        Global.P p = Global.load(this);
        r.mode = p.mode;
        float rate = rateOf(p, req);
        float pitch = Math.max(25, req.getPitch()) / 100f;
        String text = Txt.clean(raw, p.notes);
        if (p.ruby) text = Txt.removeRuby(text);
        if (text.isEmpty()) {
            r.result = "空";
            out.done();
            warm(p.engine);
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
            if (!speak(v, list(Collections.singletonList(Global.PROMPT), Locale.SIMPLIFIED_CHINESE))) return;
        }
        if ("orig".equals(p.mode)) {
            if (speak(v, list(Txt.chunks(text, 60, 200), localeOf(lang)))) out.done();
            return;
        }
        if ("zh".equals(lang)) {
            if (speak(v, list(Txt.chunks(text, 60, 200), Locale.SIMPLIFIED_CHINESE))) out.done();
            return;
        }
        if (!Mt.source(lang)) {
            stopWith(v, "暂不支持把" + Global.langName(lang) + "翻译成中文（目前只支持日语、英语）",
                    "听页目前只能把日语和英语翻译成中文。", TextToSpeech.ERROR_INVALID_REQUEST);
            return;
        }
        // DeepL：用户在听页里连接并允许了这个 App，才用云端翻译；没下载翻译包也能用
        boolean dl = Dl.usable(this, r.app);
        if (!Mt.ready(lang) && !dl) {
            boolean noZh = !Mt.downloaded(false).contains("zh");
            if ("orig".equals(p.onMissing)) {
                r.note = Global.langName(lang) + "翻译包未下载，改读原文";
                if (speak(v, list(Txt.chunks(text, 60, 200), localeOf(lang)))) out.done();
                return;
            }
            stopWith(v, noZh ? "请先准备中文翻译资源（中文翻译包未下载）" : "尚未下载" + Global.langName(lang) + "翻译包",
                    (noZh ? "中文" : Global.langName(lang)) + "翻译包还没有下载。请打开听页，点一键配置翻译朗读。",
                    TextToSpeech.ERROR_NOT_INSTALLED_YET);
            return;
        }
        // 个人词典：本机翻译用记号保护专名，DeepL 用保留标签，翻完都填回你指定的译法
        TranslateFeed feed = new TranslateFeed(lang, Txt.chunks(text, 60, 200), Txt.parseGlossary(p.gloss), dl, out);
        feed.prefetch(0);
        if (speak(v, feed)) out.done();
    }

    private void fail(Out out, IOException e) {
        out.r.result = "错误";
        String m = e.getMessage() == null ? "" : e.getMessage();
        out.r.err = m.isEmpty() ? "声音生成失败，请重新试听" : m.startsWith("声音引擎合成失败") ? "声音生成失败，请重新试听（" + m + "）" : m;
        out.error(m.contains("没有其他朗读引擎") || m.contains("缺少") || m.contains("未找到可用的中文")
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
            Say s2 = new Say(out, Global.load(this), v.rate, v.pitch, false);
            if (speak(s2, list(Txt.chunks(notice, 60, 200), Locale.SIMPLIFIED_CHINESE))) out.done();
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

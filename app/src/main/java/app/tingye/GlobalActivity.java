package app.tingye;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.Settings;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 全局翻译朗读设置页（也是系统“文字转语音输出”里听页引擎的设置按钮打开的页面）。
 * 页面是本地 assets/global.html，只能调用这里的 Gx 接口，不加载任何网页。
 */
public class GlobalActivity extends Activity {
    static final String PAGE = "file:///android_asset/global.html";

    private WebView web;
    private volatile String pageUrl = "";
    private TextToSpeech self;
    private volatile long selfStart;
    private final Map<String, JSONObject> tests = new ConcurrentHashMap<>();
    private volatile boolean probing;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        int bg = Color.rgb(14, 17, 23);
        getWindow().setStatusBarColor(bg);
        getWindow().setNavigationBarColor(bg);
        FrameLayout root = new FrameLayout(this);
        root.setFitsSystemWindows(true);
        root.setBackgroundColor(bg);
        web = new WebView(this);
        web.setBackgroundColor(bg);
        root.addView(web, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setAllowContentAccess(false);
        web.addJavascriptInterface(new Gx(), "Gx");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                return true; // 这个页面不跳转到任何地方
            }

            @Override
            public void onPageStarted(WebView v, String url, android.graphics.Bitmap f) {
                pageUrl = url == null ? "" : url;
            }
        });
        String sec = getIntent() == null ? null : getIntent().getStringExtra("section");
        web.loadUrl(PAGE + ("models".equals(sec) ? "#models" : ""));
        if (!Global.prefs(this).contains("probe")) probe();
    }

    @Override
    protected void onDestroy() {
        if (self != null) self.shutdown();
        if (web != null) web.destroy();
        super.onDestroy();
    }

    private boolean ok() {
        return pageUrl.startsWith(PAGE);
    }

    private void toast(String t) {
        runOnUiThread(() -> Toast.makeText(this, t, Toast.LENGTH_SHORT).show());
    }

    private void result(String kind, boolean ok, String msg) {
        JSONObject o = new JSONObject();
        try {
            o.put("ok", ok).put("msg", msg).put("t", System.currentTimeMillis());
        } catch (JSONException ignored) {
        }
        tests.put(kind, o);
    }

    /** 检测手机里每个其他引擎支持哪些语言（结果存起来，供选择中文声音用） */
    private void probe() {
        if (probing) return;
        probing = true;
        Context c = getApplicationContext();
        new Thread(() -> {
            JSONObject all = new JSONObject();
            try {
                for (String[] e : SysVoice.engines(c)) {
                    SysVoice v = new SysVoice(c, e[0]);
                    JSONObject o = new JSONObject();
                    o.put("zh", v.support(Locale.SIMPLIFIED_CHINESE));
                    o.put("ja", v.support(Locale.JAPAN));
                    o.put("en", v.support(Locale.US));
                    v.close();
                    all.put(e[0], o);
                }
            } catch (Throwable ignored) {
            }
            Global.prefs(c).edit().putString("probe", all.toString()).apply();
            probing = false;
        }, "tingye-probe").start();
    }

    private String defaultEngine() {
        try {
            String d = Settings.Secure.getString(getContentResolver(), Settings.Secure.TTS_DEFAULT_SYNTH);
            if (d != null) return d;
        } catch (Throwable ignored) {
        }
        return self != null ? self.getDefaultEngine() : "";
    }

    private JSONObject state() throws JSONException {
        Context c = this;
        JSONObject o = new JSONObject();
        Global.P p = Global.load(c);
        String def = defaultEngine();
        o.put("self", getPackageName());
        o.put("defaultPkg", def);
        o.put("defaultLabel", def.isEmpty() ? "未知" : Global.label(c, def));
        o.put("isDefault", getPackageName().equals(def));

        JSONObject probe;
        try {
            probe = new JSONObject(Global.prefs(c).getString("probe", "{}"));
        } catch (JSONException e) {
            probe = new JSONObject();
        }
        JSONArray engines = new JSONArray();
        for (String[] e : SysVoice.engines(c)) {
            JSONObject x = new JSONObject().put("pkg", e[0]).put("label", e[1]);
            JSONObject pr = probe.optJSONObject(e[0]);
            // 没检测过就不写这几项（-2 是系统的“不支持”，不能拿来表示“没检测”）
            if (pr != null) for (String l : new String[]{"zh", "ja", "en"}) if (pr.has(l)) x.put(l, pr.optInt(l));
            engines.put(x);
        }
        o.put("engines", engines);
        o.put("probing", probing);
        String chosen = SysVoice.pick(c, p.engine);
        o.put("chosen", chosen);
        o.put("chosenLabel", chosen.isEmpty() ? "" : Global.label(c, chosen));

        o.put("p", new JSONObject().put("mode", p.mode).put("lock", p.lock).put("engine", p.engine).put("onMissing", p.onMissing)
                .put("notes", p.notes).put("rate", p.rate).put("wifi", p.wifi).put("fish", p.fish).put("prompt", p.prompt).put("guide", p.guide));

        Set<String> have = Mt.downloaded(false);
        JSONObject models = new JSONObject();
        for (String l : Mt.MODELS) models.put(l, have.contains(l));
        o.put("models", models);
        o.put("mstate", new JSONObject(Mt.state));
        o.put("freeMB", Mt.free(c) / (1024 * 1024));
        o.put("modelMB", Mt.MODEL_MB);

        JSONObject fish = new JSONObject();
        fish.put("hasKey", !Tts.key(c).isEmpty());
        fish.put("voiceReady", Tts.ready(c));
        Set<String> allowed = Global.fishApps(c);
        JSONObject seen = Global.apps(c);
        if (!seen.has(Global.PLAY_BOOKS) && !Global.version(c, Global.PLAY_BOOKS).isEmpty()) seen.put(Global.PLAY_BOOKS, 0);
        for (String a : allowed) if (!seen.has(a)) seen.put(a, 0);
        JSONArray apps = new JSONArray();
        for (java.util.Iterator<String> it = seen.keys(); it.hasNext(); ) {
            String a = it.next();
            if (a.equals(getPackageName()) || a.startsWith("uid:")) continue;
            apps.put(new JSONObject().put("pkg", a).put("label", Global.label(c, a)).put("on", allowed.contains(a)).put("last", seen.optLong(a)));
        }
        fish.put("apps", apps);
        o.put("fish", fish);

        JSONObject d = new JSONObject();
        d.put("count", Global.prefs(c).getInt("count", 0));
        d.put("recursion", Global.prefs(c).getInt("recursion", 0));
        d.put("lastError", Global.prefs(c).getString("lastError", ""));
        d.put("lastErrorAt", Global.prefs(c).getLong("lastErrorAt", 0));
        JSONArray log = Global.log(c);
        for (int i = 0; i < log.length(); i++) {
            JSONObject r = log.optJSONObject(i);
            if (r != null) r.put("appLabel", Global.label(c, r.optString("app")));
        }
        d.put("log", log);
        o.put("diag", d);
        o.put("tests", new JSONObject(tests));
        o.put("device", device());
        return o;
    }

    private JSONObject device() throws JSONException {
        return new JSONObject()
                .put("maker", Build.MANUFACTURER).put("model", Build.MODEL)
                .put("android", Build.VERSION.RELEASE).put("sdk", Build.VERSION.SDK_INT)
                .put("app", Global.version(this, getPackageName()))
                .put("books", Global.version(this, Global.PLAY_BOOKS));
    }

    // ---------- 测试 ----------

    /** 完整流程：用听页引擎读一句日文（和阅读器调用的路径一样） */
    private void testSelf(String sample) {
        result("self", true, "正在测试…");
        runOnUiThread(() -> {
            if (self == null) {
                self = new TextToSpeech(this, st -> {
                    if (st == TextToSpeech.SUCCESS) speakSelf(sample);
                    else result("self", false, "听页引擎启动失败（" + st + "）");
                }, getPackageName());
                self.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                    long started;

                    @Override
                    public void onStart(String id) {
                        started = SystemClock.elapsedRealtime();
                        result("self", true, String.format(Locale.CHINA, "已开始出声，用时 %.1f 秒…", (started - selfStart) / 1000.0));
                    }

                    @Override
                    public void onDone(String id) {
                        long end = SystemClock.elapsedRealtime();
                        result("self", true, String.format(Locale.CHINA, "完成：开始出声 %.1f 秒，读完 %.1f 秒。请看下方请求记录的语种和后端。",
                                (started - selfStart) / 1000.0, (end - selfStart) / 1000.0));
                    }

                    @Override
                    @SuppressWarnings("deprecation")
                    public void onError(String id) {
                        result("self", false, "朗读出错，请看下方请求记录的错误原因");
                    }

                    @Override
                    public void onError(String id, int code) {
                        result("self", false, "朗读出错（代码 " + code + "），请看下方请求记录的错误原因");
                    }
                });
            } else {
                speakSelf(sample);
            }
        });
    }

    private void speakSelf(String sample) {
        selfStart = SystemClock.elapsedRealtime();
        self.setLanguage(Locale.JAPAN);
        self.speak(sample, TextToSpeech.QUEUE_FLUSH, null, "ty-self-" + selfStart);
    }

    private void testMt() {
        result("mt", true, "正在测试…");
        new Thread(() -> {
            StringBuilder sb = new StringBuilder();
            boolean any = false, good = true;
            for (String l : Mt.SOURCES) {
                String src = "ja".equals(l) ? Global.SAMPLE_JA : Global.SAMPLE_EN;
                if (!Mt.ready(l)) {
                    sb.append(Global.langName(l)).append("：翻译包未下载\n");
                    continue;
                }
                any = true;
                long t = SystemClock.elapsedRealtime();
                try {
                    String zh = Mt.translate(l, src, 15_000);
                    sb.append(Global.langName(l)).append(String.format(Locale.CHINA, "（%.1f 秒）：", (SystemClock.elapsedRealtime() - t) / 1000.0))
                            .append(src).append(" → ").append(Txt.tidyZh(zh)).append('\n');
                } catch (Throwable e) {
                    good = false;
                    sb.append(Global.langName(l)).append("：失败，").append(Mt.reason(e)).append('\n');
                }
            }
            result("mt", any && good, any ? sb.toString().trim() : "还没有下载任何翻译包");
        }, "tingye-test").start();
    }

    private void testVoice() {
        result("voice", true, "正在测试…");
        Context c = getApplicationContext();
        new Thread(() -> {
            String pkg = SysVoice.pick(c, Global.load(c).engine);
            if (pkg.isEmpty()) {
                result("voice", false, "手机里没有其他朗读引擎，无法出中文声音");
                return;
            }
            SysVoice v = new SysVoice(c, pkg);
            long t = SystemClock.elapsedRealtime();
            try {
                Wav.Pcm p = v.synth(Global.SAMPLE_ZH, Locale.SIMPLIFIED_CHINESE, 1f, 1f, () -> false, getCacheDir());
                long ms = SystemClock.elapsedRealtime() - t;
                if (p == null || p.data.length == 0) {
                    result("voice", false, Global.label(c, pkg) + " 没有返回声音");
                    return;
                }
                result("voice", true, String.format(Locale.CHINA, "%s：%.1f 秒合成 %.1f 秒声音，采样率 %d，正在播放…",
                        Global.label(c, pkg), ms / 1000.0, p.data.length / (double) p.rate, p.rate));
                play(p);
                result("voice", true, String.format(Locale.CHINA, "%s：%.1f 秒合成 %.1f 秒声音，采样率 %d，已播放",
                        Global.label(c, pkg), ms / 1000.0, p.data.length / (double) p.rate, p.rate));
            } catch (Throwable e) {
                result("voice", false, Global.label(c, pkg) + "：" + Mt.reason(e));
            } finally {
                v.close();
            }
        }, "tingye-test").start();
    }

    private static void play(Wav.Pcm p) throws InterruptedException {
        AudioTrack at = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setAudioFormat(new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(p.rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(Math.max(2, p.data.length * 2)).build();
        try {
            at.write(p.data, 0, p.data.length);
            at.play();
            Thread.sleep(p.data.length * 1000L / p.rate + 300);
        } finally {
            at.release();
        }
    }

    /** 一键自检：逐项列出是否正常 */
    private void check() {
        result("check", true, "正在检查…");
        new Thread(() -> {
            try {
                JSONObject s = state();
                StringBuilder b = new StringBuilder();
                boolean all = true;
                boolean def = s.optBoolean("isDefault");
                b.append(def ? "✓ 系统首选引擎是听页\n" : "✗ 系统首选引擎是「" + s.optString("defaultLabel") + "」，还不是听页\n");
                all &= def;
                String chosen = s.optString("chosen");
                if (chosen.isEmpty()) {
                    b.append("✗ 没有可借用的中文声音引擎\n");
                    all = false;
                } else {
                    int zh = -99;
                    JSONArray en = s.optJSONArray("engines");
                    for (int i = 0; en != null && i < en.length(); i++)
                        if (chosen.equals(en.optJSONObject(i).optString("pkg"))) zh = en.optJSONObject(i).optInt("zh", -99);
                    boolean zok = zh >= TextToSpeech.LANG_AVAILABLE;
                    b.append(zok ? "✓ " : zh == -99 ? "？ " : "✗ ").append("中文声音：").append(s.optString("chosenLabel"))
                            .append(zh == -99 ? "（还没检测）" : zok ? "（支持中文）" : zh == TextToSpeech.LANG_MISSING_DATA ? "（缺中文语音包）" : "（不支持中文）").append('\n');
                    all &= zok;
                }
                JSONObject m = s.optJSONObject("models");
                for (String l : Mt.MODELS) {
                    boolean h = m != null && m.optBoolean(l);
                    b.append(h ? "✓ " : "✗ ").append(Global.langName(l)).append("翻译包").append(h ? "已下载" : "未下载").append('\n');
                    if ("ja".equals(l) || "zh".equals(l)) all &= h;
                }
                JSONObject f = s.optJSONObject("fish");
                JSONObject p = s.optJSONObject("p");
                b.append("· Fish 云端声音：").append(p != null && p.optBoolean("fish") ? "已开启（只对勾选的 App）" : "关闭（全部本机处理）")
                        .append("，Key ").append(f != null && f.optBoolean("hasKey") ? "已设置" : "未设置").append('\n');
                JSONObject d = s.optJSONObject("diag");
                if (d != null) {
                    b.append("· 收到请求 ").append(d.optInt("count")).append(" 次，递归拦截 ").append(d.optInt("recursion")).append(" 次\n");
                    if (!d.optString("lastError").isEmpty()) b.append("· 最近错误：").append(d.optString("lastError")).append('\n');
                }
                result("check", all, b.toString().trim());
            } catch (Throwable e) {
                result("check", false, "自检出错：" + Mt.reason(e));
            }
        }, "tingye-test").start();
    }

    /** 脱敏报告：不含正文、译文、密钥 */
    private String report() throws JSONException {
        JSONObject s = state();
        SimpleDateFormat f = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.CHINA);
        StringBuilder b = new StringBuilder();
        b.append("听页全局翻译朗读 诊断报告（已脱敏：不含正文、译文、密钥）\n");
        b.append("生成时间：").append(new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(new Date())).append('\n');
        JSONObject d = s.getJSONObject("device");
        b.append("设备：").append(d.optString("maker")).append(' ').append(d.optString("model"))
                .append("，Android ").append(d.optString("android")).append("（SDK ").append(d.optInt("sdk")).append("）\n");
        b.append("听页版本：").append(d.optString("app")).append("；Play 图书版本：")
                .append(d.optString("books").isEmpty() ? "未安装" : d.optString("books")).append('\n');
        b.append("系统首选引擎：").append(s.optString("defaultLabel")).append("（").append(s.optString("defaultPkg")).append("）")
                .append(s.optBoolean("isDefault") ? " = 听页" : "").append('\n');
        b.append("中文声音引擎：").append(s.optString("chosenLabel")).append("（").append(s.optString("chosen")).append("）\n");
        b.append("手机里的其他引擎（中/日/英：0 以上=支持，-1=缺语音包，-2=不支持，空=未检测）：\n");
        JSONArray en = s.getJSONArray("engines");
        for (int i = 0; i < en.length(); i++) {
            JSONObject e = en.getJSONObject(i);
            b.append("  ").append(e.optString("label")).append("（").append(e.optString("pkg")).append("）")
                    .append(e.has("zh") ? e.optInt("zh") + "" : "").append('/').append(e.has("ja") ? e.optInt("ja") + "" : "")
                    .append('/').append(e.has("en") ? e.optInt("en") + "" : "").append('\n');
        }
        b.append("翻译包：").append(s.getJSONObject("models").toString()).append("；剩余空间 ").append(s.optLong("freeMB")).append(" MB\n");
        JSONObject p = s.getJSONObject("p");
        b.append("设置：").append(p.toString()).append('\n');
        JSONObject fish = s.getJSONObject("fish");
        b.append("Fish：Key ").append(fish.optBoolean("hasKey") ? "已设置" : "未设置").append("；允许的 App：");
        JSONArray apps = fish.getJSONArray("apps");
        for (int i = 0; i < apps.length(); i++)
            if (apps.getJSONObject(i).optBoolean("on")) b.append(apps.getJSONObject(i).optString("pkg")).append(' ');
        b.append('\n');
        JSONObject dg = s.getJSONObject("diag");
        b.append("请求总数：").append(dg.optInt("count")).append("；递归拦截：").append(dg.optInt("recursion"))
                .append("；最近错误：").append(dg.optString("lastError").isEmpty() ? "无" : dg.optString("lastError")).append('\n');
        b.append("最近请求（时间 | 来源 | 阅读器语种→识别语种 | 字数 | 假名 | 模式 | 后端 | 段数 | 翻译/合成/首声/总 毫秒 | 结果 | 错误 | 备注）：\n");
        JSONArray log = dg.getJSONArray("log");
        for (int i = log.length() - 1; i >= 0; i--) {
            JSONObject r = log.getJSONObject(i);
            b.append(f.format(new Date(r.optLong("t")))).append(" | ").append(r.optString("app")).append(" | ")
                    .append(r.optString("hint")).append("→").append(r.optString("lang")).append(" | ").append(r.optInt("len"))
                    .append(" | ").append(r.optBoolean("kana") ? "有" : "无").append(" | ").append(r.optString("mode"))
                    .append(" | ").append(r.optString("backend")).append(" | ").append(r.optInt("chunks"))
                    .append(" | ").append(r.optLong("mt")).append('/').append(r.optLong("synth")).append('/').append(r.optLong("first"))
                    .append('/').append(r.optLong("total")).append(" | ").append(r.optString("result"))
                    .append(" | ").append(r.optString("err")).append(" | ").append(r.optString("note")).append('\n');
        }
        JSONObject t = s.getJSONObject("tests");
        if (t.length() > 0) {
            b.append("测试结果：\n");
            for (java.util.Iterator<String> it = t.keys(); it.hasNext(); ) {
                String k = it.next();
                JSONObject x = t.getJSONObject(k);
                // 翻译测试只含固定例句，不含书的内容
                b.append("  ").append(k).append(x.optBoolean("ok") ? " 通过：" : " 失败：").append(x.optString("msg").replace("\n", "；")).append('\n');
            }
        }
        return b.toString();
    }

    private void openSystemTts() {
        Intent i = new Intent("com.android.settings.TTS_SETTINGS").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(i);
        } catch (Exception e) {
            try {
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                toast("请在“文字转语音输出”里选择首选引擎");
            } catch (Exception e2) {
                toast("打不开系统设置，请手动进入：设置 → 无障碍 → 文字转语音输出");
            }
        }
    }

    // ---------- 页面可调用的接口（只给本地 global.html 用） ----------

    final class Gx {
        @JavascriptInterface
        public String state() {
            if (!ok()) return "{}";
            try {
                return GlobalActivity.this.state().toString();
            } catch (Throwable e) {
                return "{\"error\":" + JSONObject.quote(Mt.reason(e)) + "}";
            }
        }

        @JavascriptInterface
        public boolean set(String k, String v) {
            return ok() && Global.set(GlobalActivity.this, k, v);
        }

        @JavascriptInterface
        public void fishApp(String pkg, boolean on) {
            if (ok()) Global.setFishApp(GlobalActivity.this, pkg, on);
        }

        @JavascriptInterface
        public void systemSettings() {
            if (ok()) runOnUiThread(GlobalActivity.this::openSystemTts);
        }

        @JavascriptInterface
        public void download(String lang) {
            if (!ok() || lang == null || !lang.matches("ja|en|zh")) return;
            Mt.download(GlobalActivity.this, lang, Global.load(GlobalActivity.this).wifi);
        }

        @JavascriptInterface
        public void remove(String lang) {
            if (!ok() || lang == null || !lang.matches("ja|en|zh")) return;
            Mt.remove(lang);
        }

        @JavascriptInterface
        public void probe() {
            if (ok()) GlobalActivity.this.probe();
        }

        @JavascriptInterface
        public void test(String kind) {
            if (!ok() || kind == null) return;
            switch (kind) {
                case "self":
                    testSelf(Global.SAMPLE_JA);
                    break;
                case "mt":
                    testMt();
                    break;
                case "voice":
                    testVoice();
                    break;
                case "check":
                    check();
                    break;
                default:
                    break;
            }
        }

        @JavascriptInterface
        public void copy() {
            if (!ok()) return;
            try {
                String r = report();
                runOnUiThread(() -> {
                    ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    cm.setPrimaryClip(ClipData.newPlainText("听页诊断报告", r));
                    Toast.makeText(GlobalActivity.this, "已复制脱敏报告（不含正文和密钥）", Toast.LENGTH_SHORT).show();
                });
            } catch (Throwable e) {
                toast("生成报告失败：" + Mt.reason(e));
            }
        }

        @JavascriptInterface
        public void reset() {
            if (!ok()) return;
            Global.reset(GlobalActivity.this);
            tests.clear();
        }
    }
}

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
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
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
    /** 一键配置的进度和结果（按真实检测结果填写） */
    private final JSONObject setup = new JSONObject();
    private volatile boolean setupRunning;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Crash.install(this);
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
        // 让页面里的确认框能正常弹出（以前没设置，确认框一律当成“取消”）
        web.setWebChromeClient(new android.webkit.WebChromeClient());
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
    protected void onPause() {
        super.onPause();
        // 退出设置页：正在进行的 DeepL 连接测试作废，迟到的结果不改设置
        if (isFinishing()) Dl.cancel();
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

        // DeepL 云端翻译：连接状态（Key 只给末 4 位）和每个 App 的授权
        JSONObject dl = Dl.status(c);
        Set<String> dlOn = Global.dlApps(c);
        JSONObject seen2 = Global.apps(c);
        if (!seen2.has(Global.PLAY_BOOKS) && !Global.version(c, Global.PLAY_BOOKS).isEmpty()) seen2.put(Global.PLAY_BOOKS, 0);
        for (String a : dlOn) if (!seen2.has(a)) seen2.put(a, 0);
        JSONArray dApps = new JSONArray();
        for (java.util.Iterator<String> it = seen2.keys(); it.hasNext(); ) {
            String a = it.next();
            if (a.equals(getPackageName()) || a.startsWith("uid:")) continue;
            dApps.put(new JSONObject().put("pkg", a).put("label", Global.label(c, a)).put("on", dlOn.contains(a)).put("seen", Global.seenApp(c, a)));
        }
        dl.put("apps", dApps);
        o.put("dl", dl);
        Dl.refreshUsage(c);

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
        o.put("registered", registered());
        o.put("net", net());
        SharedPreferencesView sp = new SharedPreferencesView(c);
        o.put("stats", new JSONObject()
                .put("lastReqAt", sp.l("lastReqAt")).put("okStreak", sp.i("okStreak")).put("failStreak", sp.i("failStreak"))
                .put("avgMt", sp.i("nMt") > 0 ? sp.l("sumMt") / sp.i("nMt") : 0).put("avgSynth", sp.i("nSynth") > 0 ? sp.l("sumSynth") / sp.i("nSynth") : 0)
                .put("lastAudioMs", sp.l("lastAudioMs")).put("lastCancel", Global.prefs(c).getString("lastCancel", "")).put("timeouts", SysVoice.timeouts));
        synchronized (setup) {
            o.put("setup", new JSONObject(setup.toString()).put("running", setupRunning));
        }
        return o;
    }

    private JSONObject device() throws JSONException {
        long code = 0;
        try {
            code = getPackageManager().getPackageInfo(getPackageName(), 0).getLongVersionCode();
        } catch (Exception ignored) {
        }
        return new JSONObject()
                .put("maker", Build.MANUFACTURER).put("model", Build.MODEL)
                .put("android", Build.VERSION.RELEASE).put("sdk", Build.VERSION.SDK_INT)
                .put("app", Global.version(this, getPackageName())).put("code", code).put("stage", "V6 Alpha 6")
                .put("books", Global.version(this, Global.PLAY_BOOKS));
    }

    private static final class SharedPreferencesView {
        final android.content.SharedPreferences p;

        SharedPreferencesView(Context c) {
            p = Global.prefs(c);
        }

        long l(String k) {
            return p.getLong(k, 0);
        }

        int i(String k) {
            return p.getInt(k, 0);
        }
    }

    /** 系统能不能找到听页的朗读服务（清单里注册成功） */
    private boolean registered() {
        try {
            for (android.content.pm.ResolveInfo r : getPackageManager().queryIntentServices(new Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE), 0))
                if (r.serviceInfo != null && getPackageName().equals(r.serviceInfo.packageName)) return true;
        } catch (Throwable ignored) {
        }
        return false;
    }

    /** 网络：wifi / mobile / none */
    private String net() {
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            NetworkCapabilities nc = cm.getNetworkCapabilities(cm.getActiveNetwork());
            if (nc == null || !nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return "none";
            if (nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || nc.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) return "wifi";
            return "mobile";
        } catch (Throwable e) {
            return "unknown";
        }
    }

    // ---------- 一键配置翻译朗读 ----------

    private void item(String k, String label, String st, String msg, String fix) {
        synchronized (setup) {
            try {
                JSONArray a = setup.optJSONArray("items");
                if (a == null) setup.put("items", a = new JSONArray());
                JSONObject it = null;
                for (int i = 0; i < a.length(); i++) if (k.equals(a.getJSONObject(i).optString("k"))) it = a.getJSONObject(i);
                if (it == null) a.put(it = new JSONObject().put("k", k));
                it.put("label", label).put("st", st).put("msg", msg).put("fix", fix == null ? "" : fix);
            } catch (JSONException ignored) {
            }
        }
    }

    /** 等某个语种的翻译包下载完（或失败）；最多等 15 分钟 */
    private boolean waitModel(String lang, String k, String label) {
        long end = System.currentTimeMillis() + 15 * 60_000L;
        while (System.currentTimeMillis() < end) {
            String st = Mt.state.get(lang);
            if (st == null) return Mt.downloaded(true).contains(lang);
            if (st.startsWith("失败")) {
                item(k, label, "fail", st, "dl-" + lang);
                return false;
            }
            item(k, label, "run", st, null);
            try {
                Thread.sleep(1000);
            } catch (InterruptedException e) {
                return false;
            }
        }
        item(k, label, "fail", "下载超过 15 分钟没完成，可以重试", "dl-" + lang);
        return false;
    }

    /** 一键配置：逐项真实检测，能自动处理的自动处理（下载翻译包、选中文声音），不能的给出跳转 */
    private void runSetup(boolean allowMobile) {
        if (setupRunning) return;
        setupRunning = true;
        synchronized (setup) {
            try {
                setup.put("items", new JSONArray()).put("ready", false).put("done", false).put("summary", "");
            } catch (JSONException ignored) {
            }
        }
        Context c = getApplicationContext();
        new Thread(() -> {
            int bad = 0;
            try {
                // 1. 网络和空间
                String net = net();
                long freeMb = Mt.free(c) / (1024 * 1024);
                item("net", "网络", net.equals("none") ? "warn" : "ok", net.equals("wifi") ? "已连接 Wi-Fi，适合下载翻译包" : net.equals("mobile") ? "正在用移动数据（翻译包每个约 30 MB）" : net.equals("none") ? "没有联网：已下载的翻译包仍可离线使用" : "网络状态未知", null);
                item("space", "手机空间", freeMb >= 0 && freeMb < 200 ? "fail" : "ok", freeMb < 0 ? "无法读取" : String.format(Locale.CHINA, "剩余 %.1f GB", freeMb / 1024.0), null);
                if (freeMb >= 0 && freeMb < 200) bad++;

                // 2. 翻译包：日语、中文必需；英语按需
                java.util.Set<String> have = Mt.downloaded(true);
                boolean wifiOnly = Global.load(c).wifi && !allowMobile;
                for (String[] m : new String[][]{{"zh", "mzh", "中文翻译包"}, {"ja", "mja", "日语翻译包"}}) {
                    if (have.contains(m[0])) {
                        item(m[1], m[2], "ok", "已就绪", null);
                        continue;
                    }
                    if (net.equals("none")) {
                        item(m[1], m[2], "fail", "尚未下载，需要联网下载一次（约 30 MB）", null);
                        bad++;
                        continue;
                    }
                    if (net.equals("mobile") && wifiOnly) {
                        item(m[1], m[2], "warn", "尚未下载。现在用的是移动数据，连上 Wi-Fi 再点一键配置，或者直接用流量下载（约 30 MB）", "dl-mobile");
                        bad++;
                        continue;
                    }
                    if (freeMb >= 0 && freeMb < 200) {
                        item(m[1], m[2], "fail", "手机剩余空间不足，无法下载", null);
                        bad++;
                        continue;
                    }
                    item(m[1], m[2], "run", "下载中（约 30 MB）…", null);
                    Mt.download(c, m[0], false);
                    if (waitModel(m[0], m[1], m[2])) item(m[1], m[2], "ok", "已下载并就绪", null);
                    else bad++;
                }
                have = Mt.downloaded(true);
                item("men", "英语翻译包", have.contains("en") ? "ok" : "warn", have.contains("en") ? "已就绪（读英文书可用）" : "读英文书时再下载", have.contains("en") ? null : "dl-en");

                // 3. 中文声音：检测手机里的引擎，自动选能读中文的（排除听页自己）
                item("voice", "中文朗读声音", "run", "正在检测手机里的朗读引擎…", null);
                JSONObject all = new JSONObject();
                String pick = "";
                for (String[] e : SysVoice.engines(c)) {
                    SysVoice v = new SysVoice(c, e[0]);
                    int zh = v.support(Locale.SIMPLIFIED_CHINESE);
                    all.put(e[0], new JSONObject().put("zh", zh).put("ja", v.support(Locale.JAPAN)).put("en", v.support(Locale.US)));
                    v.close();
                }
                Global.prefs(c).edit().putString("probe", all.toString()).apply();
                pick = SysVoice.pick(c, Global.load(c).engine);
                JSONObject pr = pick.isEmpty() ? null : all.optJSONObject(pick);
                int zh = pr == null ? TextToSpeech.LANG_NOT_SUPPORTED : pr.optInt("zh", TextToSpeech.LANG_NOT_SUPPORTED);
                if (pick.isEmpty()) {
                    item("voice", "中文朗读声音", "fail", "未找到可用的中文朗读声音：手机里没有其他朗读引擎", "install-voice");
                    bad++;
                } else if (zh < TextToSpeech.LANG_AVAILABLE) {
                    item("voice", "中文朗读声音", "fail", Global.label(c, pick) + (zh == TextToSpeech.LANG_MISSING_DATA ? " 缺中文语音包，请在它的设置里下载" : " 不支持中文"), zh == TextToSpeech.LANG_MISSING_DATA ? "engine-settings" : "install-voice");
                    bad++;
                } else {
                    item("voice", "中文朗读声音", "ok", Global.label(c, pick) + "（已排除听页自己，不会递归）", null);
                }

                // 4. 实际翻译能力：内置例句
                if (Mt.ready("ja")) {
                    long t = SystemClock.elapsedRealtime();
                    try {
                        String zhText = Txt.tidyZh(Mt.translate("ja", Global.SAMPLE_JA, 20_000));
                        Txt.Stat st = Txt.stat(zhText);
                        boolean good = st.han > 0 && st.kana == 0;
                        item("mt", "翻译测试", good ? "ok" : "fail", String.format(Locale.CHINA, "%.1f 秒：%s", (SystemClock.elapsedRealtime() - t) / 1000.0, zhText), good ? null : "dl-ja");
                        if (!good) bad++;
                    } catch (Throwable e) {
                        item("mt", "翻译测试", "fail", "翻译模型异常，请重新下载（" + Mt.reason(e) + "）", "dl-ja");
                        bad++;
                    }
                } else {
                    item("mt", "翻译测试", "fail", "日语翻译包没准备好，无法测试", null);
                    bad++;
                }

                // 5. 完整流程：通过系统朗读服务调用听页引擎（和阅读器同一条路），只合成不外放
                item("e2e", "翻译朗读测试", "run", "正在通过系统朗读服务调用听页…", null);
                String e2e = endToEnd(c);
                if (e2e.startsWith("OK")) item("e2e", "翻译朗读测试", "ok", e2e.substring(3), null);
                else {
                    item("e2e", "翻译朗读测试", "fail", e2e, null);
                    bad++;
                }

                // 6. 系统默认引擎：系统不允许 App 自己改，只能跳转
                boolean def = getPackageName().equals(defaultEngine());
                item("def", "系统朗读引擎", def ? "ok" : "warn", def ? "已设为「听页 · AI 翻译朗读」" : "还没选听页：点右边按钮，在「首选引擎」里选「听页 · AI 翻译朗读」", def ? null : "system");
                if (!def) bad++;
                synchronized (setup) {
                    setup.put("ready", bad == 0).put("done", true)
                            .put("summary", bad == 0 ? "已准备就绪，可以开始翻译听书。" : "还有 " + bad + " 项需要处理，按每项右边的按钮操作后再点一次一键配置。");
                }
            } catch (Throwable e) {
                synchronized (setup) {
                    try {
                        setup.put("done", true).put("ready", false).put("summary", "配置时出错：" + Mt.reason(e));
                    } catch (JSONException ignored) {
                    }
                }
            } finally {
                setupRunning = false;
            }
        }, "tingye-setup").start();
    }

    /**
     * 完整流程测试：像阅读器一样绑定听页引擎，让它把一句日文翻译成中文并合成，结果写进临时文件（不外放）。
     * 返回 "OK " + 说明，或者失败原因。
     */
    private String endToEnd(Context c) {
        java.util.concurrent.CountDownLatch inited = new java.util.concurrent.CountDownLatch(1), done = new java.util.concurrent.CountDownLatch(1);
        final int[] st = {TextToSpeech.ERROR}, code = {TextToSpeech.ERROR};
        TextToSpeech t = new TextToSpeech(c, s -> {
            st[0] = s;
            inited.countDown();
        }, getPackageName());
        java.io.File f = null;
        try {
            if (!inited.await(10, java.util.concurrent.TimeUnit.SECONDS) || st[0] != TextToSpeech.SUCCESS)
                return "系统没能连上听页的朗读服务（初始化失败）";
            t.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override
                public void onStart(String id) {
                }

                @Override
                public void onDone(String id) {
                    code[0] = TextToSpeech.SUCCESS;
                    done.countDown();
                }

                @Override
                @SuppressWarnings("deprecation")
                public void onError(String id) {
                    done.countDown();
                }

                @Override
                public void onError(String id, int e) {
                    code[0] = e;
                    done.countDown();
                }
            });
            t.setLanguage(Locale.JAPAN);
            f = java.io.File.createTempFile("tye2e", ".wav", getCacheDir());
            int before = Global.prefs(c).getInt("count", 0);
            long t0 = SystemClock.elapsedRealtime();
            if (t.synthesizeToFile(Global.SAMPLE_JA, new Bundle(), f, "ty-e2e") != TextToSpeech.SUCCESS) return "听页引擎拒绝了请求";
            if (!done.await(45, java.util.concurrent.TimeUnit.SECONDS)) return "45 秒内没有返回声音（音频返回超时）";
            long ms = SystemClock.elapsedRealtime() - t0;
            JSONArray log = Global.log(c);
            JSONObject last = log.length() > 0 ? log.optJSONObject(log.length() - 1) : null;
            if (Global.prefs(c).getInt("count", 0) <= before || last == null) return "听页没有收到请求";
            if (code[0] != TextToSpeech.SUCCESS) return "失败：" + (last.optString("err").isEmpty() ? "代码 " + code[0] : last.optString("err"));
            Wav.Pcm p = Wav.parse(java.nio.file.Files.readAllBytes(f.toPath()));
            double sec = p.data.length / (double) p.rate;
            if (sec < 0.5) return "返回的声音太短（" + String.format(Locale.CHINA, "%.1f", sec) + " 秒）：" + last.optString("err");
            if (!"ja".equals(last.optString("lang"))) return "语种判断不对（" + last.optString("lang") + "）";
            return String.format(Locale.CHINA, "OK 日文 → 中文，%.1f 秒内返回 %.1f 秒声音（%s）", ms / 1000.0, sec, last.optString("backend"));
        } catch (Throwable e) {
            return "测试出错：" + Mt.reason(e);
        } finally {
            t.shutdown();
            if (f != null) //noinspection ResultOfMethodCallIgnored
                f.delete();
        }
    }

    private void openBooks() {
        Intent i = getPackageManager().getLaunchIntentForPackage(Global.PLAY_BOOKS);
        try {
            if (i != null) startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            else market(Global.PLAY_BOOKS);
        } catch (Exception e) {
            toast("打不开 Google 图书");
        }
    }

    private void market(String pkg) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse("market://details?id=" + pkg)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Exception e) {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://play.google.com/store/apps/details?id=" + pkg)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Exception e2) {
                toast("打不开应用商店");
            }
        }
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

    /**
     * 诊断包：脱敏报告 + 闪退记录 + 听页内朗读状态 + 原始状态数据。
     * withRecent：用户勾选后才附上最近翻译对照和个人词典（含书的原文和译文）。任何地方出现的 Key 都换成末 4 位。
     */
    private String diagPack(boolean withRecent) throws JSONException {
        StringBuilder b = new StringBuilder(report());
        b.append("\n\n——闪退记录——\n").append(Crash.read(this));
        b.append("\n\n——听页内朗读——\n最近用的声音：").append(PlayerService.lastEngine.isEmpty() ? "还没有记录" : PlayerService.lastEngine)
                .append("\n最近错误：").append(PlayerService.lastError.isEmpty() ? "无" : PlayerService.lastError)
                .append("\n云端声音：").append(Tts.key(this).isEmpty() ? "未连接" : "已连接（Key " + Keys.how(this) + "）")
                .append("；当前音色：").append(Tts.name(this, Tts.cur(this)))
                .append("；连接测试：").append(Cloud.status().optString("state")).append(' ').append(Cloud.status().optString("msg"));
        JSONObject st = state();
        JSONObject dl = st.optJSONObject("dl");
        if (dl != null) dl.remove("draft");
        JSONObject p = st.optJSONObject("p");
        if (p != null && !withRecent) p.put("gloss", "（个人词典 " + Txt.parseGlossary(Global.load(this).gloss).size() + " 条，未附上）");
        b.append("\n\n——原始状态数据（JSON）——\n").append(st.toString(1));
        if (withRecent) {
            b.append("\n\n——最近翻译对照（含原文和译文，用户勾选后附上）——\n");
            JSONArray rec = TingyeTtsService.recent();
            SimpleDateFormat f = new SimpleDateFormat("HH:mm:ss", Locale.CHINA);
            if (rec.length() == 0) b.append("没有记录\n");
            for (int i = 0; i < rec.length(); i++) {
                JSONObject x = rec.getJSONObject(i);
                b.append(i + 1).append(". ").append(f.format(new Date(x.optLong("t")))).append(" · ").append(x.optString("lang")).append(" · ").append(x.optString("eng"))
                        .append("\n原文：").append(x.optString("src")).append("\n译文：").append(x.optString("zh")).append("\n");
            }
        }
        String out = b.toString();
        for (String k : new String[]{Tts.key(this), Keys.DEEPL.read(this)})
            if (k != null && k.length() >= 8) out = out.replace(k, Keys.mask(k));
        return out;
    }

    private static final int SAVE_DIAG = 4201;
    private volatile String pendingDiag;

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != SAVE_DIAG) return;
        String text = pendingDiag;
        pendingDiag = null;
        if (res != RESULT_OK || data == null || data.getData() == null || text == null) return;
        try (java.io.OutputStream o = getContentResolver().openOutputStream(data.getData())) {
            if (o == null) throw new java.io.IOException("打不开文件");
            o.write(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            toast("诊断包已保存，可以把这个文件发给开发者");
        } catch (Exception e) {
            toast("保存失败：" + e.getClass().getSimpleName());
        }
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
        b.append("Fish：Key ").append(fish.optBoolean("hasKey") ? "已设置" : "未设置").append("（").append(Keys.how(this)).append("）；允许的 App：");
        JSONArray apps = fish.getJSONArray("apps");
        for (int i = 0; i < apps.length(); i++)
            if (apps.getJSONObject(i).optBoolean("on")) b.append(apps.getJSONObject(i).optString("pkg")).append(' ');
        b.append('\n');
        JSONObject dls = s.getJSONObject("dl");
        b.append("DeepL 云端翻译：").append(dls.optBoolean("connected") ? "已连接（免费版，Key " + Keys.DEEPL.storage(this) + "）" : "未连接")
                .append(dls.optLong("limit") > 0 ? "；已用 " + dls.optLong("used") + " / 上限 " + dls.optLong("limit") + " 字" : "")
                .append(dls.optString("paused").isEmpty() ? "" : "；暂停中：" + dls.optString("paused")).append("；允许的 App：");
        JSONArray dap = dls.getJSONArray("apps");
        for (int i = 0; i < dap.length(); i++) if (dap.getJSONObject(i).optBoolean("on")) b.append(dap.getJSONObject(i).optString("pkg")).append(' ');
        b.append('\n');
        b.append("听页内朗读最近用的声音：").append(PlayerService.lastEngine.isEmpty() ? (Cloud.lastEngine.isEmpty() ? "还没有记录" : Cloud.lastEngine + "（试听）") : PlayerService.lastEngine).append('\n');
        b.append("云端连接测试：").append(Cloud.status().optString("state")).append(' ').append(Cloud.status().optString("kind")).append('\n');
        JSONObject dg = s.getJSONObject("diag");
        JSONObject sx = s.getJSONObject("stats");
        b.append("听页内部版本：").append(d.optString("app")).append("（").append(d.optLong("code")).append("，").append(d.optString("stage")).append("）\n");
        b.append("朗读服务已注册：").append(s.optBoolean("registered") ? "是" : "否").append("；网络：").append(s.optString("net")).append('\n');
        b.append("最近收到请求：").append(sx.optLong("lastReqAt") > 0 ? f.format(new Date(sx.optLong("lastReqAt"))) : "还没有")
                .append("；连续成功 ").append(sx.optInt("okStreak")).append(" 次，连续失败 ").append(sx.optInt("failStreak")).append(" 次\n");
        b.append("平均翻译 ").append(sx.optLong("avgMt")).append(" 毫秒，平均合成 ").append(sx.optLong("avgSynth")).append(" 毫秒；最近返回音频 ")
                .append(sx.optLong("lastAudioMs")).append(" 毫秒；音频返回超时 ").append(sx.optInt("timeouts")).append(" 次；云端连接被中断后自动重试 ").append(Tts.retried).append(" 次\n");
        b.append("最近取消原因：").append(sx.optString("lastCancel").isEmpty() ? "无" : sx.optString("lastCancel")).append('\n');
        JSONObject su = s.getJSONObject("setup");
        if (su.optBoolean("done")) {
            b.append("一键配置：").append(su.optString("summary")).append('\n');
            JSONArray its = su.optJSONArray("items");
            for (int i = 0; its != null && i < its.length(); i++) {
                JSONObject it = its.getJSONObject(i);
                // 翻译测试只含固定例句
                b.append("  ").append(it.optString("label")).append("：").append(it.optString("st")).append(" ").append(it.optString("msg")).append('\n');
            }
        }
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

        // ---------- DeepL 云端翻译 ----------

        @JavascriptInterface
        public void dlDraft(String t) {
            if (ok()) Dl.draft = t == null ? "" : (t.length() > 300 ? t.substring(0, 300) : t);
        }

        /** 只在用户点「粘贴」时读剪贴板 */
        @JavascriptInterface
        public void dlPaste() {
            if (!ok()) return;
            runOnUiThread(() -> {
                String text = "";
                try {
                    ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                    ClipData d = cm == null ? null : cm.getPrimaryClip();
                    if (d != null && d.getItemCount() > 0) {
                        CharSequence cs = d.getItemAt(0).coerceToText(GlobalActivity.this);
                        text = cs == null ? "" : cs.toString();
                    }
                } catch (RuntimeException ignored) {
                }
                if (text.trim().isEmpty()) {
                    Toast.makeText(GlobalActivity.this, "剪贴板是空的：先在 DeepL 官网复制 Key", Toast.LENGTH_SHORT).show();
                    return;
                }
                web.evaluateJavascript("window.onDlPaste&&window.onDlPaste(" + JSONObject.quote(Dl.clean(text)) + ")", null);
            });
        }

        /** Key 显示出来的时候不允许截屏、录屏 */
        @JavascriptInterface
        public void dlReveal(boolean on) {
            if (!ok()) return;
            runOnUiThread(() -> {
                if (on) getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
                else getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
            });
        }

        @JavascriptInterface
        public void dlSite(String which) {
            if (!ok()) return;
            String url = "keys".equals(which) ? Dl.SITE_KEYS : Dl.SITE_SIGNUP;
            runOnUiThread(() -> {
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)));
                } catch (android.content.ActivityNotFoundException e) {
                    Toast.makeText(GlobalActivity.this, "手机上没有浏览器，请手动打开 deepl.com", Toast.LENGTH_LONG).show();
                }
            });
        }

        @JavascriptInterface
        public boolean dlTest(String typed) {
            return ok() && Dl.test(GlobalActivity.this, typed);
        }

        @JavascriptInterface
        public void dlCancel() {
            if (ok()) Dl.cancel();
        }

        /** 某个 App 用不用 DeepL：开启前要用户确认；Google Play 图书要先点过一次朗读 */
        @JavascriptInterface
        public void dlApp(String pkg, boolean on) {
            if (!ok() || pkg == null) return;
            if (!on) {
                Global.setDlApp(GlobalActivity.this, pkg, false);
                return;
            }
            if (!Global.seenApp(GlobalActivity.this, pkg)) {
                toast(Global.PLAY_BOOKS.equals(pkg) ? "先在 Google Play 图书点一次朗读，再回来授权。" : "这个 App 还没调用过听页，先用它朗读一次");
                return;
            }
            String name = Global.label(GlobalActivity.this, pkg);
            runOnUiThread(() -> new android.app.AlertDialog.Builder(GlobalActivity.this)
                    .setTitle("让「" + name + "」用 DeepL 翻译？")
                    .setMessage("「" + name + "」朗读时，原文会发到 DeepL 翻成中文（用你自己的免费额度）。DeepL 失败、额度用完或断网时自动改用本机翻译。可以随时关闭。")
                    .setPositiveButton("允许", (d, w) -> Global.setDlApp(GlobalActivity.this, pkg, true))
                    .setNegativeButton("取消", null)
                    .show());
        }

        @JavascriptInterface
        public void dlOff() {
            if (!ok()) return;
            runOnUiThread(() -> new android.app.AlertDialog.Builder(GlobalActivity.this)
                    .setTitle("断开 DeepL？")
                    .setMessage("会删掉这台手机上保存的 DeepL Key，关掉所有 App 的 DeepL 授权。之后只用本机翻译。")
                    .setPositiveButton("断开", (d, w) -> Dl.disconnect(GlobalActivity.this))
                    .setNegativeButton("取消", null)
                    .show());
        }

        // ---------- 最近翻译对照（只在内存里） ----------

        @JavascriptInterface
        public String recent() {
            return ok() ? TingyeTtsService.recent().toString() : "[]";
        }

        @JavascriptInterface
        public void clearRecent() {
            if (ok()) TingyeTtsService.clearRecent();
        }

        /** 加一条「原词=译法」到个人词典末尾 */
        @JavascriptInterface
        public String addGloss(String a, String b) {
            if (!ok() || a == null || b == null) return "";
            a = a.replaceAll("[=\\r\\n]", "").trim();
            b = b.replaceAll("[=\\r\\n]", "").trim();
            if (a.isEmpty() || b.isEmpty() || a.length() > 40 || b.length() > 40) return "原词和译法都要填，各不超过 40 个字";
            String g = Global.load(GlobalActivity.this).gloss;
            for (String[] e : Txt.parseGlossary(g)) if (e[0].equals(a)) return "词典里已经有「" + a + "」了";
            String next = (g == null || g.isEmpty() ? "" : g.replaceAll("\\s+$", "") + "\n") + a + "=" + b;
            return Global.set(GlobalActivity.this, "gloss", next) ? "ok" : "词典太长，保存失败";
        }

        @JavascriptInterface
        public void openCloud() {
            if (ok()) runOnUiThread(() -> startActivity(new Intent(GlobalActivity.this, CloudActivity.class)));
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
        public void setup() {
            if (ok()) runSetup(false);
        }

        /** 立即修复：dl-ja / dl-zh / dl-en / dl-mobile / install-voice / engine-settings / system / books */
        @JavascriptInterface
        public void fix(String kind) {
            if (!ok() || kind == null) return;
            switch (kind) {
                case "dl-ja":
                case "dl-zh":
                case "dl-en":
                    Mt.download(GlobalActivity.this, kind.substring(3), Global.load(GlobalActivity.this).wifi);
                    break;
                case "dl-mobile":
                    runSetup(true);
                    break;
                case "install-voice":
                    runOnUiThread(() -> market(SysVoice.GOOGLE));
                    break;
                case "engine-settings":
                case "system":
                    runOnUiThread(GlobalActivity.this::openSystemTts);
                    break;
                case "books":
                    runOnUiThread(GlobalActivity.this::openBooks);
                    break;
                default:
                    break;
            }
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

        /** 用系统分享发出诊断包（文字形式，可以发到和开发者的对话、邮件、微信） */
        @JavascriptInterface
        public void shareDiag(boolean withRecent) {
            if (!ok()) return;
            try {
                String text = diagPack(withRecent);
                runOnUiThread(() -> {
                    Intent i = new Intent(Intent.ACTION_SEND).setType("text/plain")
                            .putExtra(Intent.EXTRA_SUBJECT, "听页安卓诊断包 " + new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(new Date()))
                            .putExtra(Intent.EXTRA_TEXT, text);
                    try {
                        startActivity(Intent.createChooser(i, "发送诊断包"));
                    } catch (android.content.ActivityNotFoundException e) {
                        Toast.makeText(GlobalActivity.this, "没有可以分享的 App，请用「保存诊断包到文件」", Toast.LENGTH_LONG).show();
                    }
                });
            } catch (Throwable e) {
                toast("生成诊断包失败：" + Mt.reason(e));
            }
        }

        /** 保存成 .txt 文件（用户自己选位置），方便当附件发送 */
        @JavascriptInterface
        public void saveDiag(boolean withRecent) {
            if (!ok()) return;
            try {
                pendingDiag = diagPack(withRecent);
                String name = "听页诊断_" + new SimpleDateFormat("yyyyMMdd_HHmm", Locale.CHINA).format(new Date()) + ".txt";
                runOnUiThread(() -> {
                    Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                            .setType("text/plain").putExtra(Intent.EXTRA_TITLE, name);
                    try {
                        startActivityForResult(i, SAVE_DIAG);
                    } catch (android.content.ActivityNotFoundException e) {
                        pendingDiag = null;
                        Toast.makeText(GlobalActivity.this, "手机不支持选择保存位置，请用「分享诊断包」", Toast.LENGTH_LONG).show();
                    }
                });
            } catch (Throwable e) {
                toast("生成诊断包失败：" + Mt.reason(e));
            }
        }

        @JavascriptInterface
        public void reset() {
            if (!ok()) return;
            Global.reset(GlobalActivity.this);
            Crash.clear(GlobalActivity.this);
            tests.clear();
        }
    }
}

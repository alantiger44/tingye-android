package app.tingye;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 内置浏览器：打开小说网页后自动注入播放条，朗读交给前台服务。 */
public class MainActivity extends Activity implements PlayerService.Listener {
    static final String HOME = "file:///android_asset/home.html";
    private static final Pattern URL = Pattern.compile("https?://[^\\s\"'<>，。]+");

    private WebView web;
    private String token, playerJs;
    private volatile String pageUrl = "";

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        int bg = Color.parseColor("#0e1117");
        getWindow().setStatusBarColor(bg);
        getWindow().setNavigationBarColor(bg);
        byte[] r = new byte[16];
        new SecureRandom().nextBytes(r);
        StringBuilder sb = new StringBuilder();
        for (byte x : r) sb.append(String.format("%02x", x));
        token = sb.toString();
        playerJs = asset("player.js").replace("__TY_TOKEN__", token);

        FrameLayout root = new FrameLayout(this);
        root.setFitsSystemWindows(true);
        root.setBackgroundColor(bg);
        web = new WebView(this);
        web.setBackgroundColor(bg);
        root.addView(web, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(root);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setSupportMultipleWindows(false);
        s.setJavaScriptCanOpenWindowsAutomatically(false);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);
        web.addJavascriptInterface(new Bridge(), "TyNative");
        web.setWebChromeClient(new WebChromeClient());
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest req) {
                String scheme = req.getUrl().getScheme();
                // 只在 App 里打开网页；广告里跳转其他 App 的链接一律不理
                return !("http".equals(scheme) || "https".equals(scheme) || "file".equals(scheme));
            }

            @Override
            public void onPageStarted(WebView v, String url, Bitmap favicon) {
                pageUrl = url == null ? "" : url;
            }

            @Override
            public void onPageFinished(WebView v, String url) {
                pageUrl = url == null ? "" : url;
                if (url != null && (url.startsWith("https://") || url.startsWith("http://"))) {
                    v.evaluateJavascript(playerJs, null);
                }
            }
        });
        PlayerService.listener = this;
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
        String start = incoming(getIntent());
        web.loadUrl(start != null ? start : HOME);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        String u = incoming(intent);
        if (u != null) web.loadUrl(u);
    }

    /** 从“分享到听页”或链接里取出网址。 */
    private String incoming(Intent i) {
        if (i == null) return null;
        if (Intent.ACTION_SEND.equals(i.getAction())) {
            String text = i.getStringExtra(Intent.EXTRA_TEXT);
            if (text != null) {
                Matcher m = URL.matcher(text);
                if (m.find()) return m.group();
            }
        }
        Uri d = i.getData();
        if (Intent.ACTION_VIEW.equals(i.getAction()) && d != null) {
            String sc = d.getScheme();
            if ("https".equals(sc) || "http".equals(sc)) return d.toString();
        }
        return null;
    }

    @Override
    protected void onResume() {
        super.onResume();
        PlayerService.listener = this;
        web.evaluateJavascript("window.__tySync&&window.__tySync()", null);
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (web.canGoBack()) web.goBack();
        else if (!HOME.equals(pageUrl)) web.loadUrl(HOME);
        else super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        if (PlayerService.listener == this) PlayerService.listener = null;
        web.destroy();
        super.onDestroy();
    }

    @Override
    public void onPlayerEvent(String json) {
        runOnUiThread(() -> web.evaluateJavascript("window.__tyEvt&&window.__tyEvt(" + json + ")", null));
    }

    private String asset(String name) {
        try (InputStream in = getAssets().open(name)) {
            return new String(readAll(in), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return "";
        }
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        return out.toByteArray();
    }

    // ---------- 云端男声设置 ----------

    private void showSetup() {
        if (!Tts.ready(this)) {
            askKey();
            return;
        }
        boolean paid = Tts.PAID.equals(Tts.model(this));
        String[] items = {"重新复刻声音 / 更换 Key", paid ? "改用免费模型" : "改用付费稳定模型", "清除本机语音缓存"};
        new AlertDialog.Builder(this)
                .setTitle("云端男声 · " + (paid ? "付费稳定模型" : "免费模型"))
                .setItems(items, (d, which) -> {
                    if (which == 0) askKey();
                    else if (which == 1) {
                        Tts.prefs(this).edit().putString("model", paid ? Tts.FREE : Tts.PAID).apply();
                        toast(paid ? "已改用免费模型" : "已改用付费稳定模型");
                        refreshPage();
                    } else {
                        new Thread(() -> {
                            Tts.clearCache(this);
                            runOnUiThread(() -> toast("已清除本机语音缓存"));
                        }).start();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void askKey() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad / 2, pad, 0);
        TextView msg = new TextView(this);
        msg.setText("1. 在 fish.audio 注册并登录\n2. 打开 API Keys 页面，新建一个 Key 并复制\n3. 粘贴到下面，选择模型\n\n"
                + "App 会用内置的平静男声样音，在你自己的 Fish Audio 账号里复刻这个声音。"
                + "朗读的文字会发送到 Fish Audio 合成。\n\n"
                + "免费模型不收费，但高峰期可能排队；付费稳定模型中文约每千字 0.045 美元，需先在 fish.audio 充值。");
        msg.setTextSize(14);
        box.addView(msg);
        EditText key = new EditText(this);
        key.setHint("粘贴 Fish Audio API Key");
        key.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        key.setSingleLine(true);
        box.addView(key);
        new AlertDialog.Builder(this)
                .setTitle("设置云端男声")
                .setView(box)
                .setPositiveButton("免费模型", (d, w) -> cloneWith(key.getText().toString().trim(), Tts.FREE))
                .setNeutralButton("付费模型", (d, w) -> cloneWith(key.getText().toString().trim(), Tts.PAID))
                .setNegativeButton("取消", null)
                .show();
    }

    private void cloneWith(String typed, String model) {
        String key = typed.isEmpty() ? Tts.key(this) : typed;
        if (!key.matches("\\S{16,256}")) {
            toast("请粘贴 Fish Audio 的 API Key");
            return;
        }
        AlertDialog wait = new AlertDialog.Builder(this)
                .setTitle("正在复刻声音")
                .setMessage("上传样音并试合成一句，大约需要半分钟…")
                .setCancelable(false)
                .show();
        new Thread(() -> {
            String result;
            try {
                byte[] wav;
                try (InputStream in = getAssets().open("calm.wav")) {
                    wav = readAll(in);
                }
                String voice = Tts.cloneVoice(key, wav, "听页 · 平静男声");
                Tts.prefs(this).edit().putString("key", key).putString("voice", voice).putString("model", model).apply();
                try {
                    Tts.speak(key, model, voice, "你好，我是听页的朗读声音。");
                    result = "云端男声已就绪（" + (Tts.PAID.equals(model) ? "付费稳定模型" : "免费模型") + "）";
                } catch (IOException e) {
                    result = "声音已复刻，但试合成失败：" + Tts.message(e);
                }
            } catch (IOException e) {
                result = Tts.message(e);
            }
            final String text = result;
            runOnUiThread(() -> {
                wait.dismiss();
                new AlertDialog.Builder(this).setMessage(text).setPositiveButton("好", null).show();
                refreshPage();
            });
        }).start();
    }

    private void refreshPage() {
        web.evaluateJavascript("window.__tyEvt&&window.__tyEvt({t:'setup'})", null);
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    // ---------- 网页可调用的接口 ----------

    final class Bridge {
        private boolean ok(String t) {
            return token.equals(t);
        }

        @JavascriptInterface
        public String status() {
            JSONObject o;
            PlayerService p = PlayerService.inst;
            o = p != null ? p.status() : new JSONObject();
            try {
                o.put("ready", Tts.ready(MainActivity.this));
                o.put("paid", Tts.PAID.equals(Tts.model(MainActivity.this)));
                if (p == null) {
                    o.put("playing", false);
                    o.put("rate", Tts.prefs(MainActivity.this).getFloat("rate", 1f));
                }
                o.put("lastUrl", Tts.prefs(MainActivity.this).getString("lastUrl", ""));
                o.put("lastTitle", Tts.prefs(MainActivity.this).getString("lastTitle", ""));
            } catch (JSONException ignored) {
            }
            return o.toString();
        }

        @JavascriptInterface
        public void setup() {
            runOnUiThread(MainActivity.this::showSetup);
        }

        @JavascriptInterface
        public void home() {
            runOnUiThread(() -> web.loadUrl(HOME));
        }

        @JavascriptInterface
        public void open(String url) {
            if (url != null && url.matches("https?://\\S+")) runOnUiThread(() -> web.loadUrl(url));
        }

        @JavascriptInterface
        public void play(String t, String items, int start) {
            if (!ok(t)) return;
            if (!Tts.ready(MainActivity.this)) {
                runOnUiThread(MainActivity.this::showSetup);
                return;
            }
            PlayerService.run(MainActivity.this, p -> p.setQueue(items, start));
        }

        @JavascriptInterface
        public void append(String t, String items) {
            if (ok(t)) PlayerService.run(MainActivity.this, p -> p.append(items));
        }

        @JavascriptInterface
        public void pause(String t) {
            PlayerService p = PlayerService.inst;
            if (ok(t) && p != null) runOnUiThread(p::pause);
        }

        @JavascriptInterface
        public void resume(String t) {
            PlayerService p = PlayerService.inst;
            if (ok(t) && p != null) runOnUiThread(p::resume);
        }

        @JavascriptInterface
        public void skip(String t, int n) {
            PlayerService p = PlayerService.inst;
            if (ok(t) && p != null) runOnUiThread(() -> p.skip(n));
        }

        @JavascriptInterface
        public void rate(String t, float r) {
            if (!ok(t)) return;
            PlayerService p = PlayerService.inst;
            if (p != null) runOnUiThread(() -> p.setRate(r));
            else Tts.prefs(MainActivity.this).edit().putFloat("rate", r).apply();
        }

        @JavascriptInterface
        public void stop(String t) {
            PlayerService p = PlayerService.inst;
            if (ok(t) && p != null) runOnUiThread(p::stopAll);
        }
    }
}

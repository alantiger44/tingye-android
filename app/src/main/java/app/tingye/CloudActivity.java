package app.tingye;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.WindowManager;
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

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 云端声音（Fish Audio）设置页：首次连接、测试并保存、试听、换音色、更换 Key、断开连接、Google Play 图书授权。
 * 页面是本地 assets/cloud.html，只能调用这里的 Cx 接口。
 */
public class CloudActivity extends Activity {
    static final String PAGE = "file:///android_asset/cloud.html";
    /** Fish Audio 官方页面：新用户在 Get Started 创建 Key，已有 Key 在 API Keys 管理 */
    static final String SITE_START = "https://fish.audio/app/developers/get-started/";
    static final String SITE_KEYS = "https://fish.audio/app/api-keys/";

    private WebView web;
    private volatile String pageUrl = "";
    private MediaPlayer player;
    private volatile boolean cloning;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Crash.install(this);
        int bg = Color.rgb(14, 17, 23);
        getWindow().setStatusBarColor(bg);
        getWindow().setNavigationBarColor(bg);
        // 最近任务的预览图里不显示这个页面（Key 输入框在这里）
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(false);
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
        s.setSaveFormData(false);
        web.addJavascriptInterface(new Cx(), "Cx");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                return true; // 这个页面不跳转；官网用手机浏览器打开
            }

            @Override
            public void onPageStarted(WebView v, String url, android.graphics.Bitmap f) {
                pageUrl = url == null ? "" : url;
            }
        });
        web.loadUrl(PAGE);
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 从官网回来：刷新一下（表单内容在内存里保留，不会自动读剪贴板）
        if (web != null) web.evaluateJavascript("window.tyRefresh&&window.tyRefresh()", null);
    }

    @Override
    protected void onPause() {
        super.onPause();
        // 退出这个页面：正在进行的测试作废，迟到的结果不会改动设置
        if (isFinishing()) Cloud.cancel();
    }

    @Override
    protected void onDestroy() {
        stopPlayer();
        if (web != null) {
            web.removeJavascriptInterface("Cx");
            web.destroy();
        }
        super.onDestroy();
    }

    private boolean ok() {
        return PAGE.equals(pageUrl);
    }

    private void toast(String t) {
        runOnUiThread(() -> Toast.makeText(this, t, Toast.LENGTH_SHORT).show());
    }

    private void refreshPage() {
        runOnUiThread(() -> {
            if (web != null) web.evaluateJavascript("window.tyRefresh&&window.tyRefresh()", null);
        });
    }

    private void stopPlayer() {
        MediaPlayer p = player;
        player = null;
        if (p != null) {
            try {
                p.release();
            } catch (Throwable ignored) {
            }
        }
    }

    private void play(byte[] mp3) {
        try {
            File f = new File(getCacheDir(), "cloud-sample.mp3");
            try (FileOutputStream o = new FileOutputStream(f)) {
                o.write(mp3);
            }
            runOnUiThread(() -> {
                stopPlayer();
                try {
                    MediaPlayer p = new MediaPlayer();
                    p.setDataSource(f.getAbsolutePath());
                    p.setOnCompletionListener(MediaPlayer::release);
                    p.prepare();
                    p.start();
                    player = p;
                } catch (IOException | RuntimeException e) {
                    toast("声音已生成，但播放失败：" + e.getClass().getSimpleName());
                }
            });
        } catch (IOException e) {
            toast("声音已生成，但写入临时文件失败");
        }
    }

    /** Google Play 图书最近一次实际用的声音（从请求记录里找） */
    private String booksEngine() {
        JSONArray log = Global.log(this);
        for (int i = log.length() - 1; i >= 0; i--) {
            JSONObject r = log.optJSONObject(i);
            if (r == null || !Global.PLAY_BOOKS.equals(r.optString("app"))) continue;
            String b = r.optString("backend", "");
            String when = new SimpleDateFormat("M月d日 HH:mm", Locale.CHINA).format(new Date(r.optLong("t", 0)));
            String note = r.optString("note", "");
            return (b.isEmpty() ? r.optString("result", "") : b) + (note.contains("本机") ? "（" + note + "）" : "") + " · " + when;
        }
        return "";
    }

    private JSONObject state() throws JSONException {
        JSONObject o = new JSONObject();
        String key = Tts.key(this);
        o.put("connected", !key.isEmpty());
        o.put("mask", Keys.mask(key));
        o.put("keyStore", Keys.how(this));
        o.put("draft", Cloud.draft);
        JSONObject v = new JSONObject();
        String cur = Tts.cur(this);
        v.put("cur", cur);
        v.put("name", Tts.name(this, cur));
        JSONArray list = new JSONArray();
        if (!Tts.voice(this).isEmpty()) list.put(new JSONObject().put("id", "calm").put("name", "平静男声（复刻）"));
        JSONArray a = Tts.voices(this);
        for (int i = 0; i < a.length(); i++) {
            JSONObject x = a.optJSONObject(i);
            list.put(new JSONObject().put("id", x.optString("id")).put("name", x.optString("title")));
        }
        v.put("list", list);
        o.put("voice", v);
        o.put("test", Cloud.status());
        Global.P p = Global.load(this);
        JSONObject bk = new JSONObject();
        boolean installed;
        try {
            getPackageManager().getPackageInfo(Global.PLAY_BOOKS, 0);
            installed = true;
        } catch (Exception e) {
            installed = false;
        }
        bk.put("installed", installed);
        bk.put("seen", Global.seenApp(this, Global.PLAY_BOOKS));
        bk.put("allowed", p.fish && Global.fishApps(this).contains(Global.PLAY_BOOKS));
        o.put("books", bk);
        JSONObject e = new JSONObject();
        String app = PlayerService.lastEngine.isEmpty() ? Cloud.lastEngine : PlayerService.lastEngine;
        e.put("app", app);
        e.put("books", booksEngine());
        o.put("engines", e);
        return o;
    }

    private void cloneCalm() {
        String key = Tts.key(this);
        if (key.isEmpty() || cloning || Cloud.busy()) return;
        cloning = true;
        toast("正在复刻平静男声，大约半分钟…");
        new Thread(() -> {
            String result;
            try {
                byte[] wav;
                try (InputStream in = getAssets().open("calm.wav")) {
                    java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                    wav = out.toByteArray();
                }
                String voice = Tts.cloneVoice(key, wav, "听页 · 平静男声");
                Tts.prefs(this).edit().putString("voice", voice).putString("cur", "calm").apply();
                Tts.bump();
                result = "平静男声已复刻好，已设为当前音色。可以点「试听」听一下。";
            } catch (IOException e) {
                result = "复刻失败：" + Tts.message(e) + "（原来的音色没动）";
            } finally {
                cloning = false;
            }
            final String text = result;
            runOnUiThread(() -> {
                new AlertDialog.Builder(this).setMessage(text).setPositiveButton("好", null).show();
                refreshPage();
            });
        }, "tingye-clone").start();
    }

    final class Cx {
        @JavascriptInterface
        public String state() {
            if (!ok()) return "{}";
            try {
                return CloudActivity.this.state().toString();
            } catch (JSONException e) {
                return "{}";
            }
        }

        @JavascriptInterface
        public void draft(String t) {
            if (ok()) Cloud.draft = t == null ? "" : (t.length() > 400 ? t.substring(0, 400) : t);
        }

        /** 只在用户点「粘贴」时读剪贴板 */
        @JavascriptInterface
        public void paste() {
            if (!ok()) return;
            runOnUiThread(() -> {
                String text = "";
                try {
                    ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                    ClipData d = cm == null ? null : cm.getPrimaryClip();
                    if (d != null && d.getItemCount() > 0) {
                        CharSequence cs = d.getItemAt(0).coerceToText(CloudActivity.this);
                        text = cs == null ? "" : cs.toString();
                    }
                } catch (RuntimeException ignored) {
                }
                if (text.trim().isEmpty()) {
                    Toast.makeText(CloudActivity.this, "剪贴板是空的：先在 Fish Audio 官网复制 Key", Toast.LENGTH_SHORT).show();
                    return;
                }
                web.evaluateJavascript("window.onPaste(" + JSONObject.quote(Cloud.clean(text)) + ")", null);
            });
        }

        /** Key 显示出来的时候不允许截屏和录屏 */
        @JavascriptInterface
        public void reveal(boolean on) {
            if (!ok()) return;
            runOnUiThread(() -> {
                if (on) getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
                else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
            });
        }

        @JavascriptInterface
        public void openSite(String which) {
            if (!ok()) return;
            String url = "keys".equals(which) ? SITE_KEYS : SITE_START;
            runOnUiThread(() -> {
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
                } catch (ActivityNotFoundException e) {
                    Toast.makeText(CloudActivity.this, "手机上没有浏览器，请手动打开 fish.audio", Toast.LENGTH_LONG).show();
                }
            });
        }

        @JavascriptInterface
        public boolean test(String typed, boolean testVoice) {
            return ok() && Cloud.test(CloudActivity.this, typed, testVoice);
        }

        @JavascriptInterface
        public void cancel() {
            if (ok()) Cloud.cancel();
        }

        @JavascriptInterface
        public void listen() {
            if (ok()) Cloud.listen(CloudActivity.this);
        }

        @JavascriptInterface
        public void play() {
            if (!ok()) return;
            byte[] a = Cloud.takeAudio();
            if (a != null) CloudActivity.this.play(a);
        }

        @JavascriptInterface
        public void setVoice(String id) {
            if (!ok() || id == null) return;
            if (!"calm".equals(id) && !(Tts.isId(id) && Tts.has(CloudActivity.this, id))) return;
            Tts.prefs(CloudActivity.this).edit().putString("cur", id).apply();
            Tts.bump();
            toast("已换成「" + Tts.name(CloudActivity.this, id) + "」，可以点「试听」");
        }

        @JavascriptInterface
        public void cloneCalm() {
            if (ok()) runOnUiThread(() -> new AlertDialog.Builder(CloudActivity.this)
                    .setTitle("复刻平静男声")
                    .setMessage("用听页内置的样音，在你的 Fish Audio 账号里复刻一个私有声音（只有你能用）。朗读仍然只用免费模型。")
                    .setPositiveButton("复刻", (d, w) -> CloudActivity.this.cloneCalm())
                    .setNegativeButton("取消", null)
                    .show());
        }

        @JavascriptInterface
        public void clearCache() {
            if (!ok()) return;
            new Thread(() -> {
                Tts.clearCache(CloudActivity.this);
                toast("已清除本机语音缓存");
            }).start();
        }

        @JavascriptInterface
        public void disconnect() {
            if (!ok()) return;
            runOnUiThread(() -> new AlertDialog.Builder(CloudActivity.this)
                    .setTitle("断开 Fish Audio？")
                    .setMessage("会删掉这台手机上保存的 Key，关闭所有 App 的云端授权。之后朗读只用本机声音。声音列表保留，重新连接后还能用。")
                    .setPositiveButton("断开", (d, w) -> {
                        Cloud.disconnect(CloudActivity.this);
                        refreshPage();
                    })
                    .setNegativeButton("取消", null)
                    .show());
        }

        /** Google Play 图书的云端授权：开启前要用户确认 */
        @JavascriptInterface
        public void books(boolean on) {
            if (!ok()) return;
            if (!on) {
                Global.setFishApp(CloudActivity.this, Global.PLAY_BOOKS, false);
                refreshPage();
                return;
            }
            if (!Global.seenApp(CloudActivity.this, Global.PLAY_BOOKS)) {
                toast("先在 Google Play 图书点一次朗读，再回来授权。");
                return;
            }
            runOnUiThread(() -> new AlertDialog.Builder(CloudActivity.this)
                    .setTitle("允许 Google Play 图书用云端声音？")
                    .setMessage("Google Play 图书朗读时，文字会发到 Fish Audio 用免费模型 s3-pro-free 合成。云端失败时这一段改用本机中文声音。可以随时在这里关闭。")
                    .setPositiveButton("允许", (d, w) -> {
                        Global.set(CloudActivity.this, "fish", "1");
                        Global.setFishApp(CloudActivity.this, Global.PLAY_BOOKS, true);
                        refreshPage();
                    })
                    .setNegativeButton("取消", null)
                    .show());
        }

        @JavascriptInterface
        public void openBooks() {
            if (!ok()) return;
            runOnUiThread(() -> {
                Intent i = getPackageManager().getLaunchIntentForPackage(Global.PLAY_BOOKS);
                try {
                    startActivity(i != null ? i : new Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=" + Global.PLAY_BOOKS)));
                } catch (ActivityNotFoundException e) {
                    Toast.makeText(CloudActivity.this, "没有找到 Google Play 图书", Toast.LENGTH_SHORT).show();
                }
            });
        }
    }
}

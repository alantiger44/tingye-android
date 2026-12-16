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
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 内置浏览器：打开小说网页后自动注入播放条，朗读交给前台服务。 */
public class MainActivity extends Activity implements PlayerService.Listener {
    static final String HOME = "file:///android_asset/home.html";
    static final String READER = "file:///android_asset/reader.html";
    static final String LOCAL = "https://tingye.local/";
    private static final int PICK_BOOK = 7;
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
            public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest req) {
                return serveLocal(req.getUrl());
            }

            @Override
            public void onPageStarted(WebView v, String url, Bitmap favicon) {
                pageUrl = url == null ? "" : url;
            }

            @Override
            public void onPageFinished(WebView v, String url) {
                pageUrl = url == null ? "" : url;
                if (url != null && !url.startsWith(LOCAL) && (url.startsWith("https://") || url.startsWith("http://") || url.startsWith(READER))) {
                    v.evaluateJavascript(playerJs, null);
                }
            }
        });
        // 网页里点到 PDF（论文常见）：下载下来提取文字再朗读
        web.setDownloadListener((url, ua, disposition, mime, length) -> {
            String lower = url.toLowerCase();
            if ((mime != null && mime.contains("pdf")) || lower.matches(".*\\.pdf([?#].*)?$") || (disposition != null && disposition.toLowerCase().contains(".pdf"))) {
                downloadPdf(url, ua, disposition);
            } else toast("听页只能朗读网页和 PDF，这个文件不支持");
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

    // ---------- PDF ----------

    /** 把 App 自带的页面和 pdf.js 以 https://tingye.local/ 提供给 WebView（模块脚本不能从 file:// 加载）。 */
    private WebResourceResponse serveLocal(Uri u) {
        if (u == null || !"tingye.local".equals(u.getHost())) return null;
        String path = u.getPath() == null ? "" : u.getPath().replaceFirst("^/", "");
        try {
            if (path.startsWith("pdffile/")) {
                File f = new File(new File(getFilesDir(), "pdf"), path.substring(8).replaceAll("[^0-9a-f]", "") + ".pdf");
                return new WebResourceResponse("application/pdf", null, new FileInputStream(f));
            }
            if (!path.matches("(pdf\\.html|pdftext\\.mjs|pdfjs/[A-Za-z0-9._/-]+)") || path.contains("..")) return notFound();
            String mime = path.endsWith(".html") ? "text/html" : path.endsWith(".mjs") ? "text/javascript" : "application/octet-stream";
            return new WebResourceResponse(mime, path.endsWith(".bcmap") ? null : "utf-8", getAssets().open(path));
        } catch (IOException e) {
            return notFound();
        }
    }

    private WebResourceResponse notFound() {
        WebResourceResponse r = new WebResourceResponse("text/plain", "utf-8", new java.io.ByteArrayInputStream(new byte[0]));
        r.setStatusCodeAndReasonPhrase(404, "Not Found");
        return r;
    }

    private void downloadPdf(String url, String ua, String disposition) {
        AlertDialog wait = new AlertDialog.Builder(this).setMessage("正在下载 PDF…").setCancelable(false).show();
        String cookie = CookieManager.getInstance().getCookie(url);
        new Thread(() -> {
            String error = null, hash = null;
            String name = pdfName(url, disposition);
            try {
                java.net.HttpURLConnection h = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
                h.setConnectTimeout(20000);
                h.setReadTimeout(60000);
                h.setInstanceFollowRedirects(true);
                if (ua != null) h.setRequestProperty("User-Agent", ua);
                if (cookie != null) h.setRequestProperty("Cookie", cookie);
                if (h.getResponseCode() >= 400) throw new IOException("下载失败（HTTP " + h.getResponseCode() + "）");
                try (InputStream in = h.getInputStream()) {
                    hash = savePdf(Books.readAll(in, 60 * 1024 * 1024));
                }
            } catch (IOException | RuntimeException e) {
                error = e.getMessage() == null ? "PDF 下载失败" : e.getMessage();
            }
            final String h2 = hash, err = error;
            runOnUiThread(() -> {
                wait.dismiss();
                if (h2 != null) openPdf(h2, name);
                else toast(err);
            });
        }).start();
    }

    private static String pdfName(String url, String disposition) {
        if (disposition != null) {
            Matcher m = Pattern.compile("filename\\*?=(?:UTF-8'')?\"?([^\";]+)").matcher(disposition);
            if (m.find()) return Uri.decode(m.group(1));
        }
        String last = Uri.parse(url).getLastPathSegment();
        return last == null || last.isEmpty() ? "PDF 文档" : last;
    }

    /** 保存 PDF 并返回文件编号；不是 PDF 就报错。 */
    private String savePdf(byte[] data) throws IOException {
        if (data.length < 5 || data[0] != '%' || data[1] != 'P' || data[2] != 'D' || data[3] != 'F')
            throw new IOException("下载到的不是 PDF（可能需要先登录网站）");
        File dir = new File(getFilesDir(), "pdf");
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("手机空间不足");
        String hash = Tts.hash(data.length + ":" + new String(data, 0, Math.min(4096, data.length), StandardCharsets.ISO_8859_1)).substring(0, 16);
        try (FileOutputStream out = new FileOutputStream(new File(dir, hash + ".pdf"))) {
            out.write(data);
        }
        return hash;
    }

    private void openPdf(String hash, String name) {
        web.loadUrl(LOCAL + "pdf.html#" + hash + "|" + Uri.encode(name));
    }

    // ---------- 本机书籍 ----------

    private void pickBook() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"text/plain", "application/epub+zip", "application/pdf",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "application/octet-stream"});
        try {
            startActivityForResult(i, PICK_BOOK);
        } catch (RuntimeException e) {
            toast("这台手机没有可用的文件选择器");
        }
    }

    @Override
    @SuppressWarnings("deprecation")
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != PICK_BOOK || result != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        String name = displayName(uri);
        if (!name.toLowerCase().matches(".*\\.(txt|text|md|epub|docx|pdf)$") && !name.contains(".")) name = name + ".txt";
        if (!name.toLowerCase().matches(".*\\.(txt|text|md|epub|docx|pdf)$")) {
            toast("支持 TXT、EPUB、DOCX 和 PDF 文件");
            return;
        }
        if (name.toLowerCase().endsWith(".pdf")) {
            final String pdfName = name;
            new Thread(() -> {
                String hash = null, error = null;
                try (InputStream in = getContentResolver().openInputStream(uri)) {
                    if (in == null) throw new IOException("无法读取这个文件");
                    hash = savePdf(Books.readAll(in, 60 * 1024 * 1024));
                } catch (IOException | RuntimeException e) {
                    error = e.getMessage();
                }
                final String h = hash, err = error;
                runOnUiThread(() -> {
                    if (h != null) openPdf(h, pdfName);
                    else toast(err == null ? "无法读取这个文件" : err);
                });
            }).start();
            return;
        }
        final String fileName = name;
        AlertDialog wait = new AlertDialog.Builder(this).setMessage("正在整理章节…").setCancelable(false).show();
        new Thread(() -> {
            String id = null, error = null;
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                if (in == null) throw new IOException("无法读取这个文件");
                id = Books.importBook(this, fileName, Books.readAll(in, Books.MAX_BYTES));
            } catch (IOException | RuntimeException e) {
                error = e.getMessage() == null ? "无法读取这个文件" : e.getMessage();
            }
            final String bookId = id, err = error;
            runOnUiThread(() -> {
                wait.dismiss();
                if (bookId != null) openBook(bookId, Books.lastChapter(this, bookId));
                else toast(err);
            });
        }).start();
    }

    private String displayName(Uri uri) {
        String name = "";
        try (android.database.Cursor c = getContentResolver().query(uri, new String[]{android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) name = c.getString(0);
        } catch (RuntimeException ignored) {
        }
        if (name == null || name.isEmpty()) {
            String p = uri.getLastPathSegment();
            name = p == null ? "本机书籍" : p.replaceAll(".*[/:]", "");
        }
        return name;
    }

    private void openBook(String id, int idx) {
        web.loadUrl(READER + "#" + id.replaceAll("[^0-9a-f]", "") + "/" + Math.max(0, idx));
    }

    private boolean onAssetPage() {
        return pageUrl.startsWith("file:///android_asset/") || pageUrl.startsWith(LOCAL);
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

    // ---------- 云端声音设置（一律免费模型） ----------

    private void showSetup() {
        if (Tts.key(this).isEmpty()) {
            askKey();
            return;
        }
        String[] items = {"更换 Key / 复刻平静男声", "清除本机语音缓存"};
        new AlertDialog.Builder(this)
                .setTitle("云端声音 · 免费模型")
                .setItems(items, (d, which) -> {
                    if (which == 0) askKey();
                    else new Thread(() -> {
                        Tts.clearCache(this);
                        runOnUiThread(() -> toast("已清除本机语音缓存"));
                    }).start();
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
        msg.setText("1. 在 fish.audio 注册并登录\n2. 打开 API Keys 页面，新建一个 Key 并复制\n3. 粘贴到下面\n\n"
                + "听页一律使用免费模型 s3-pro-free（Fish 官方标价 0 元，有合理使用限制，高峰期可能排队）。"
                + "「复刻平静男声」会用内置样音在你的账号里复刻一个私有声音；"
                + "「只保存 Key」则直接用声音库里的公共声音。朗读的文字会发送到 Fish Audio 合成。");
        msg.setTextSize(14);
        box.addView(msg);
        EditText key = new EditText(this);
        key.setHint(Tts.key(this).isEmpty() ? "粘贴 Fish Audio API Key" : "API Key（留空沿用已保存的）");
        key.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        key.setSingleLine(true);
        box.addView(key);
        new AlertDialog.Builder(this)
                .setTitle("设置云端声音")
                .setView(box)
                .setPositiveButton("复刻平静男声", (d, w) -> cloneWith(key.getText().toString().trim()))
                .setNeutralButton("只保存 Key", (d, w) -> keyOnly(key.getText().toString().trim()))
                .setNegativeButton("取消", null)
                .show();
    }

    private void keyOnly(String typed) {
        String key = typed.isEmpty() ? Tts.key(this) : typed;
        if (!key.matches("\\S{16,256}")) {
            toast("请粘贴 Fish Audio 的 API Key");
            return;
        }
        AlertDialog wait = new AlertDialog.Builder(this).setMessage("正在检查 Key，并从声音库挑选声音…").setCancelable(false).show();
        new Thread(() -> {
            String result;
            try {
                Tts.checkKey(key);
                Tts.prefs(this).edit().putString("key", key).apply();
                int n = Tts.seed(this);
                result = "已保存 Key" + (n > 0 ? "，并从声音库加了 " + n + " 种声音" : "") + "。在首页选择朗读声音（全部免费）。";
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

    private void cloneWith(String typed) {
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
                Tts.prefs(this).edit().putString("key", key).putString("voice", voice).putString("model", Tts.FREE).putString("cur", "calm").apply();
                try {
                    Tts.speak(key, Tts.FREE, voice, "你好，我是听页的朗读声音。");
                    result = "平静男声已就绪（免费模型）";
                } catch (IOException e) {
                    result = "声音已复刻，但试合成失败：" + Tts.message(e);
                }
                try {
                    int n = Tts.seed(this);
                    if (n > 0) result += "。另外从声音库加了 " + n + " 种声音，可以在首页切换。";
                } catch (IOException ignored) {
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

    /** 声音库的结果送回首页 */
    private void lib(JSONObject o) {
        runOnUiThread(() -> web.evaluateJavascript("window.__tyLib&&window.__tyLib(" + o + ")", null));
    }

    private void libAsync(String kind, Job job) {
        new Thread(() -> {
            JSONObject o;
            try {
                o = job.run();
                if (o == null) o = new JSONObject();
                if (!o.has("kind")) o.put("kind", kind);
            } catch (IOException | JSONException e) {
                o = new JSONObject();
                try {
                    o.put("kind", "error").put("error", e instanceof IOException ? Tts.message(e) : "出错了");
                } catch (JSONException ignored) {
                }
            }
            try {
                o.put("state", Tts.state(this));
            } catch (JSONException ignored) {
            }
            lib(o);
        }).start();
    }

    interface Job {
        JSONObject run() throws IOException, JSONException;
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
                o.put("voice", Tts.name(MainActivity.this, Tts.cur(MainActivity.this)));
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

        /** 打开全局翻译朗读设置页（只在 App 自己的首页可用） */
        @JavascriptInterface
        public void openGlobal() {
            if (!onAssetPage()) return;
            runOnUiThread(() -> startActivity(new Intent(MainActivity.this, GlobalActivity.class)));
        }

        // ---- 声音（只在 App 自己的首页可用） ----
        @JavascriptInterface
        public String voiceState() {
            return onAssetPage() ? Tts.state(MainActivity.this).toString() : "{}";
        }

        @JavascriptInterface
        public void setVoice(String sel) {
            if (!onAssetPage() || sel == null || Tts.ref(MainActivity.this, sel).isEmpty()) return;
            boolean changed = !sel.equals(Tts.cur(MainActivity.this));
            Tts.prefs(MainActivity.this).edit().putString("cur", sel).apply();
            if (changed) PlayerService.voiceChangedIfRunning();
        }

        @JavascriptInterface
        public void setDialogue(String sel) {
            if (!onAssetPage() || sel == null) return;
            if (!sel.isEmpty() && Tts.ref(MainActivity.this, sel).isEmpty()) return;
            boolean changed = !sel.equals(Tts.dlg(MainActivity.this));
            Tts.prefs(MainActivity.this).edit().putString("dlg", sel).apply();
            if (changed) PlayerService.voiceChangedIfRunning();
        }

        @JavascriptInterface
        public void seed() {
            if (!onAssetPage()) return;
            libAsync("seeded", () -> new JSONObject().put("count", Tts.seed(MainActivity.this)));
        }

        @JavascriptInterface
        public void libSearch(int cat, String q, int page) {
            if (!onAssetPage()) return;
            String query = q == null ? "" : q.trim();
            libAsync("list", () -> {
                JSONArray items;
                String label;
                if (query.isEmpty() && cat >= 0 && cat < Tts.CATS.length) {
                    items = Tts.searchCat(MainActivity.this, cat, page);
                    label = Tts.CATS[cat][0];
                } else {
                    items = Tts.search(MainActivity.this, query, query.matches("[\\x00-\\x7f]+") ? "" : "zh", page);
                    label = query.isEmpty() ? "热门" : "搜索：" + query;
                }
                return new JSONObject().put("items", items).put("page", page).put("label", label);
            });
        }

        @JavascriptInterface
        public void libAdd(String id, String title, String src) {
            if (!onAssetPage() || !Tts.isId(id)) return;
            libAsync("added", () -> {
                String name = Tts.add(MainActivity.this, id, title, src, "");
                return new JSONObject().put("id", id).put("note", "已添加「" + name + "」");
            });
        }

        @JavascriptInterface
        public void libRemove(String id) {
            if (!onAssetPage() || !Tts.isId(id)) return;
            libAsync("removed", () -> {
                Tts.remove(MainActivity.this, id);
                return new JSONObject().put("id", id).put("note", "已删除");
            });
        }

        @JavascriptInterface
        public void libPaste(String text, String name) {
            if (!onAssetPage() || text == null) return;
            Matcher m = Pattern.compile("[0-9a-fA-F]{32}").matcher(text);
            if (!m.find()) {
                libAsync("error", () -> new JSONObject().put("kind", "error").put("error", "没找到 32 位声音 ID"));
                return;
            }
            String id = m.group().toLowerCase();
            libAsync("added", () -> {
                String t = Tts.title(MainActivity.this, id);
                String n = Tts.add(MainActivity.this, id, name == null || name.trim().isEmpty() ? t : name.trim(), t, "");
                return new JSONObject().put("id", id).put("note", "已添加「" + n + "」");
            });
        }

        @JavascriptInterface
        public void libPreview(String sel) {
            if (!onAssetPage() || sel == null) return;
            PlayerService p = PlayerService.inst;
            if (p != null) runOnUiThread(p::pause);
            libAsync("preview", () -> {
                String ref = Tts.isId(sel) ? sel : Tts.ref(MainActivity.this, sel);
                if (ref.isEmpty()) return new JSONObject().put("kind", "error").put("error", "平静男声还没复刻：点「设置」→「复刻平静男声」");
                File f = Tts.synth(MainActivity.this, "嗨，我来为你朗读。夜深了，门外突然传来一阵脚步声。", ref, "");
                byte[] b;
                try (InputStream in = new FileInputStream(f)) {
                    b = readAll(in);
                }
                return new JSONObject().put("id", sel).put("audio", java.util.Base64.getEncoder().encodeToString(b));
            });
        }

        @JavascriptInterface
        public void home() {
            runOnUiThread(() -> web.loadUrl(HOME));
        }

        @JavascriptInterface
        public void open(String url) {
            if (url == null) return;
            Matcher m = Pattern.compile("^tingye-book:([0-9a-f]+)/(\\d+)$").matcher(url);
            if (m.find()) {
                String id = m.group(1);
                int idx = Integer.parseInt(m.group(2));
                runOnUiThread(() -> MainActivity.this.openBook(id, idx));
            } else if (url.matches("https?://\\S+")) runOnUiThread(() -> web.loadUrl(url));
        }

        @JavascriptInterface
        public void pickBook() {
            if (onAssetPage()) runOnUiThread(MainActivity.this::pickBook);
        }

        @JavascriptInterface
        public String books() {
            return onAssetPage() ? Books.shelf(MainActivity.this).toString() : "[]";
        }

        @JavascriptInterface
        public void openBook(String id) {
            if (onAssetPage() && id != null) runOnUiThread(() -> MainActivity.this.openBook(id, Books.lastChapter(MainActivity.this, id)));
        }

        @JavascriptInterface
        public void removeBook(String id) {
            if (onAssetPage() && id != null) Books.remove(MainActivity.this, id);
        }

        @JavascriptInterface
        public String bookMeta(String id) {
            return onAssetPage() && id != null ? Books.meta(MainActivity.this, id) : "";
        }

        @JavascriptInterface
        public void savePdf(String json) {
            if (!pageUrl.startsWith(LOCAL + "pdf.html")) return;
            String id = null, error = null;
            try {
                id = Books.importJson(MainActivity.this, json);
            } catch (IOException e) {
                error = e.getMessage();
            }
            final String bookId = id, err = error;
            runOnUiThread(() -> {
                if (bookId != null) MainActivity.this.openBook(bookId, Books.lastChapter(MainActivity.this, bookId));
                else toast(err == null ? "PDF 保存失败" : err);
            });
        }

        @JavascriptInterface
        public String chapter(String t, String id, int idx) {
            return ok(t) && id != null ? Books.chapter(MainActivity.this, id, idx) : "";
        }

        @JavascriptInterface
        public void play(String t, String items, int start) {
            if (!ok(t)) return;
            if (!Tts.ready(MainActivity.this)) {
                runOnUiThread(() -> {
                    if (Tts.key(MainActivity.this).isEmpty()) showSetup();
                    else {
                        toast("先在首页选一个朗读声音");
                        web.loadUrl(HOME);
                    }
                });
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

        // ---- 正文页：角色声音、发音词典、离线下载 ----
        @JavascriptInterface
        public String roleVoices(String t) {
            if (!ok(t)) return "{}";
            JSONObject o = new JSONObject();
            try {
                android.content.Context c = MainActivity.this;
                JSONArray vs = new JSONArray();
                if (!Tts.voice(c).isEmpty()) vs.put(new JSONObject().put("id", "calm").put("title", "平静男声"));
                JSONArray lib = Tts.voices(c);
                for (int i = 0; i < lib.length(); i++) {
                    JSONObject v = lib.getJSONObject(i);
                    vs.put(new JSONObject().put("id", v.optString("id")).put("title", v.optString("title")));
                }
                o.put("narr", Tts.cur(c)).put("dlg", Tts.dlg(c)).put("voices", vs);
            } catch (JSONException ignored) {
            }
            return o.toString();
        }

        @JavascriptInterface
        public String dict(String t) {
            return ok(t) ? Tts.dictJson(MainActivity.this) : "[]";
        }

        @JavascriptInterface
        public void setDict(String t, String json) {
            if (ok(t) && json != null) Tts.setDict(MainActivity.this, json);
        }

        @JavascriptInterface
        public void update(String t, String json) {
            PlayerService p = PlayerService.inst;
            if (ok(t) && p != null && json != null) p.update(json);
        }

        @JavascriptInterface
        public boolean download(String t, String json) {
            return ok(t) && json != null && Tts.startDownload(MainActivity.this, json);
        }

        @JavascriptInterface
        public String offlineState(String t) {
            return ok(t) ? Tts.offlineState().toString() : "{}";
        }

        @JavascriptInterface
        public void stop(String t) {
            PlayerService p = PlayerService.inst;
            if (ok(t) && p != null) runOnUiThread(p::stopAll);
        }
    }
}

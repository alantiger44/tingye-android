package app.tingye;

import android.content.Context;
import android.content.SharedPreferences;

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
import java.util.Arrays;
import java.util.Comparator;

/** Fish Audio 云端合成与声音复刻。只在后台线程调用。 */
final class Tts {
    static final String FREE = "s3-pro-free";
    static final String PAID = "s3-pro";
    private static final String API = "https://api.fish.audio";
    private static final long CACHE_LIMIT = 200L * 1024 * 1024;

    private Tts() {}

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("tingye", Context.MODE_PRIVATE);
    }

    static String key(Context c) { return prefs(c).getString("key", ""); }

    static String voice(Context c) { return prefs(c).getString("voice", ""); }

    static String model(Context c) {
        return PAID.equals(prefs(c).getString("model", FREE)) ? PAID : FREE;
    }

    static boolean ready(Context c) { return !key(c).isEmpty() && !voice(c).isEmpty(); }

    /** 带 HTTP 状态码的失败，消息已是给用户看的中文。 */
    static final class Fail extends IOException {
        final int code;

        Fail(int code, String message) {
            super(message);
            this.code = code;
        }
    }

    static String reason(int code, String detail, boolean free) {
        if (code == 401) return "Fish Audio 的 Key 无效，请在首页重新设置云端男声";
        if (code == 402) return "余额不足：付费模型要先在 fish.audio 充值，或在首页改用免费模型";
        if (code == 403) return "这个 Key 没有权限（创建时请勾选 tts:write）";
        if (code == 404) return "云端找不到复刻的声音，请在首页重新设置";
        if (code == 429) return "请求太频繁，请稍后再试";
        if (code >= 500) return "云端繁忙，请稍后重试" + (free ? "（免费模型高峰期会排队）" : "");
        return "云端合成失败（HTTP " + code + "）" + (detail.isEmpty() ? "" : "：" + detail);
    }

    static String message(Throwable e) {
        if (e instanceof Fail) return e.getMessage();
        if (e instanceof java.net.UnknownHostException || e instanceof java.net.ConnectException
                || e instanceof java.net.SocketTimeoutException) return "连不上云端，请检查网络";
        String m = e.getMessage();
        return m == null || m.isEmpty() ? "云端合成失败，请重试" : m;
    }

    private static HttpURLConnection open(String path, String key) throws IOException {
        HttpURLConnection h = (HttpURLConnection) new URL(API + path).openConnection();
        h.setConnectTimeout(20000);
        h.setReadTimeout(90000);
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
    static byte[] speak(String key, String model, String voice, String text) throws IOException {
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
            HttpURLConnection h = open("/v1/tts", key);
            try {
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
                if ((code == 429 || code >= 500) && attempt < 2) {
                    sleep(1500L * (attempt + 1) * (attempt + 1));
                    continue;
                }
                throw new Fail(code, reason(code, detail(err), FREE.equals(model)));
            } finally {
                h.disconnect();
            }
        }
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }

    /** 合成一段文字，结果按文字缓存在本机。 */
    static File synth(Context c, String text) throws IOException {
        String voice = voice(c), model = model(c), key = key(c);
        if (key.isEmpty() || voice.isEmpty()) throw new Fail(0, "请先在首页设置云端男声");
        File dir = new File(c.getCacheDir(), "tts");
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("无法写入缓存");
        File f = new File(dir, hash(voice + "\u0001" + model + "\u0001" + text) + ".mp3");
        if (f.length() > 400) {
            f.setLastModified(System.currentTimeMillis());
            return f;
        }
        byte[] audio = speak(key, model, voice, text);
        File tmp = new File(dir, f.getName() + ".part");
        FileOutputStream out = new FileOutputStream(tmp);
        out.write(audio);
        out.close();
        if (!tmp.renameTo(f)) throw new IOException("无法写入缓存");
        prune(dir);
        return f;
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

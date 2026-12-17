package app.tingye;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Bundle;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/**
 * 借用手机里另一个朗读引擎（例如 Google 语音引擎）合成声音。
 * 只按明确的包名绑定，排除听页自己，绝不通过“默认引擎”调用，避免递归。
 * 用 synthesizeToFile 拿到 WAV，再取出 PCM 交给系统。
 */
final class SysVoice {
    static final String GOOGLE = "com.google.android.tts";

    final String pkg;
    private final Context ctx;
    private final TextToSpeech tts;
    private final CountDownLatch inited = new CountDownLatch(1);
    private volatile int initStatus = TextToSpeech.ERROR;
    private final Map<String, CountDownLatch> wait = new ConcurrentHashMap<>();
    private final Map<String, Integer> codes = new ConcurrentHashMap<>();
    private Locale lastLocale;

    /** 手机里的其他朗读引擎：[包名, 名称]。不含听页自己。 */
    static List<String[]> engines(Context c) {
        List<String[]> out = new ArrayList<>();
        PackageManager pm = c.getPackageManager();
        List<ResolveInfo> list = pm.queryIntentServices(new Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE), 0);
        for (ResolveInfo r : list) {
            if (r.serviceInfo == null) continue;
            String p = r.serviceInfo.packageName;
            if (p.equals(c.getPackageName())) continue;
            boolean dup = false;
            for (String[] e : out) dup |= e[0].equals(p);
            if (!dup) out.add(new String[]{p, String.valueOf(r.loadLabel(pm))});
        }
        return out;
    }

    static boolean installed(Context c, String pkg) {
        for (String[] e : engines(c)) if (e[0].equals(pkg)) return true;
        return false;
    }

    /**
     * 选中文声音引擎：用户指定的 > 检测过支持中文的（Google 语音引擎优先）> Google 语音引擎 > 第一个其他引擎。
     * 都没有返回空。
     */
    static String pick(Context c, String pref) {
        return pick(c, pref, java.util.Collections.emptySet());
    }

    /** 同上，但跳过 skip 里的引擎（连不上的引擎换下一个） */
    static String pick(Context c, String pref, java.util.Set<String> skip) {
        List<String[]> list = new ArrayList<>();
        for (String[] e : engines(c)) if (!skip.contains(e[0])) list.add(e);
        if (pref != null && !pref.isEmpty()) {
            for (String[] e : list) if (e[0].equals(pref)) return pref;
        }
        org.json.JSONObject probe;
        try {
            probe = new org.json.JSONObject(Global.prefs(c).getString("probe", "{}"));
        } catch (Exception e) {
            probe = new org.json.JSONObject();
        }
        String zh = "";
        for (String[] e : list) {
            org.json.JSONObject p = probe.optJSONObject(e[0]);
            if (p != null && p.has("zh") && p.optInt("zh") >= TextToSpeech.LANG_AVAILABLE) {
                if (e[0].equals(GOOGLE)) return GOOGLE;
                if (zh.isEmpty()) zh = e[0];
            }
        }
        if (!zh.isEmpty()) return zh;
        for (String[] e : list) if (e[0].equals(GOOGLE)) return GOOGLE;
        return list.isEmpty() ? "" : list.get(0)[0];
    }

    SysVoice(Context c, String pkg) {
        this.ctx = c.getApplicationContext();
        this.pkg = pkg;
        tts = new TextToSpeech(ctx, status -> {
            initStatus = status;
            inited.countDown();
        }, pkg);
        tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override
            public void onStart(String id) {
            }

            @Override
            public void onDone(String id) {
                finish(id, TextToSpeech.SUCCESS);
            }

            @Override
            @SuppressWarnings("deprecation")
            public void onError(String id) {
                finish(id, TextToSpeech.ERROR);
            }

            @Override
            public void onError(String id, int code) {
                finish(id, code);
            }

            @Override
            public void onStop(String id, boolean interrupted) {
                finish(id, TextToSpeech.STOPPED);
            }
        });
    }

    private void finish(String id, int code) {
        codes.put(id, code);
        CountDownLatch l = wait.get(id);
        if (l != null) l.countDown();
    }

    /** 已经知道连接失败了（初始化结束但不成功） */
    boolean failed() {
        return inited.getCount() == 0 && initStatus != TextToSpeech.SUCCESS;
    }

    boolean ready(long ms) {
        try {
            if (!inited.await(ms, TimeUnit.MILLISECONDS)) return false;
        } catch (InterruptedException e) {
            return false;
        }
        return initStatus == TextToSpeech.SUCCESS;
    }

    /** 这个引擎对某语种的支持程度（TextToSpeech.LANG_*） */
    int support(Locale l) {
        if (!ready(6000)) return TextToSpeech.LANG_NOT_SUPPORTED;
        try {
            return tts.isLanguageAvailable(l);
        } catch (Throwable e) {
            return TextToSpeech.LANG_NOT_SUPPORTED;
        }
    }

    /** 一段排队中的合成任务 */
    final class Job {
        final String id = "ty-" + UUID.randomUUID();
        final CountDownLatch done = new CountDownLatch(1);
        final File file;
        final int len;

        Job(File f, int len) {
            this.file = f;
            this.len = len;
        }

        void drop() {
            wait.remove(id);
            codes.remove(id);
            //noinspection ResultOfMethodCallIgnored
            file.delete();
        }
    }

    /** 已经开始等待结果的任务里，超时的次数（诊断用） */
    static volatile int timeouts;

    /**
     * 提交一段合成，马上返回（引擎按顺序处理）。可以在播放上一段的同时提交下一段，段间不用等。
     */
    Job start(String text, Locale loc, float rate, float pitch, File dir) throws IOException {
        if (!ready(6000)) throw new IOException("中文声音引擎没有响应（" + pkg + "）");
        if (!loc.equals(lastLocale)) {
            int r = tts.setLanguage(loc);
            if (r < TextToSpeech.LANG_AVAILABLE) {
                lastLocale = null;
                throw new IOException(r == TextToSpeech.LANG_MISSING_DATA
                        ? "声音引擎缺少" + loc.getDisplayLanguage(Locale.CHINA) + "语音包，请在该引擎设置里下载"
                        : "声音引擎不支持" + loc.getDisplayLanguage(Locale.CHINA));
            }
            lastLocale = loc;
        }
        tts.setSpeechRate(Math.max(0.3f, Math.min(3f, rate)));
        tts.setPitch(Math.max(0.5f, Math.min(2f, pitch)));
        Job j = new Job(File.createTempFile("tyvoice", ".wav", dir), text.length());
        wait.put(j.id, j.done);
        Bundle p = new Bundle();
        // 标记：如果请求被转回了听页自己，听页能认出来并立刻拒绝（防递归）
        p.putBoolean(Global.MARK, true);
        if (tts.synthesizeToFile(text, p, j.file, j.id) != TextToSpeech.SUCCESS) {
            j.drop();
            throw new IOException("声音引擎拒绝了请求");
        }
        return j;
    }

    /** 等一段合成完成，返回 PCM；被停止返回 null。超时从开始等的时候算（前面排队的段不算在内）。 */
    Wav.Pcm await(Job j, BooleanSupplier stopped) throws IOException {
        try {
            long limit = System.currentTimeMillis() + Math.max(15_000, j.len * 150L);
            while (!j.done.await(50, TimeUnit.MILLISECONDS)) {
                if (stopped.getAsBoolean()) {
                    tts.stop();
                    return null;
                }
                if (System.currentTimeMillis() > limit) {
                    tts.stop();
                    timeouts++;
                    throw new IOException("声音引擎超时没有返回（可能把请求转回了听页）");
                }
            }
            Integer code = codes.get(j.id);
            if (code == null || code == TextToSpeech.STOPPED) return null;
            if (code != TextToSpeech.SUCCESS) throw new IOException("声音引擎合成失败（代码 " + code + "）");
            return Wav.parse(Files.readAllBytes(j.file.toPath()));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } finally {
            j.drop();
        }
    }

    /** 合成一段文字，返回 PCM。被停止时返回 null。 */
    Wav.Pcm synth(String text, Locale loc, float rate, float pitch, BooleanSupplier stopped, File dir) throws IOException {
        return await(start(text, loc, rate, pitch, dir), stopped);
    }

    void stop() {
        try {
            tts.stop();
        } catch (Throwable ignored) {
        }
    }

    void close() {
        try {
            tts.shutdown();
        } catch (Throwable ignored) {
        }
    }
}

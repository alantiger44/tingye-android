package app.tingye;

import android.content.Context;
import android.os.StatFs;

import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.common.model.DownloadConditions;
import com.google.mlkit.common.model.RemoteModelManager;
import com.google.mlkit.nl.languageid.LanguageIdentification;
import com.google.mlkit.nl.languageid.LanguageIdentifier;
import com.google.mlkit.nl.translate.TranslateLanguage;
import com.google.mlkit.nl.translate.TranslateRemoteModel;
import com.google.mlkit.nl.translate.Translation;
import com.google.mlkit.nl.translate.Translator;
import com.google.mlkit.nl.translate.TranslatorOptions;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * 本机免费翻译（Google ML Kit）：外语 → 简体中文。
 * 翻译包按需下载，朗读时绝不自动下载；没下载就明确报告，由调用方决定提示或改读原文。
 */
final class Mt {
    private Mt() {
    }

    /** 朗读时支持翻译成中文的语种（Alpha 2：日、英） */
    static final String[] SOURCES = {"ja", "en"};
    /** 翻译包管理里显示的语种（含目标语言中文） */
    static final String[] MODELS = {"ja", "en", "zh"};
    /** 单个翻译包的大约大小（ML Kit 官方说明约 30 MB） */
    static final int MODEL_MB = 30;
    /** 下载前至少要留的空间 */
    static final long MIN_FREE = 200L * 1024 * 1024;

    private static final Map<String, Translator> clients = new HashMap<>();
    private static volatile Set<String> have;
    private static volatile long haveAt;
    private static LanguageIdentifier lid;
    /** 下载状态：语种 → 下载中 / 等待 Wi-Fi / 失败原因 */
    static final Map<String, String> state = new ConcurrentHashMap<>();

    static boolean source(String lang) {
        for (String s : SOURCES) if (s.equals(lang)) return true;
        return false;
    }

    private static String ml(String lang) {
        switch (lang) {
            case "ja":
                return TranslateLanguage.JAPANESE;
            case "en":
                return TranslateLanguage.ENGLISH;
            case "zh":
                return TranslateLanguage.CHINESE;
            default:
                return lang;
        }
    }

    /** 已下载的翻译包（30 秒内用缓存） */
    static Set<String> downloaded(boolean fresh) {
        long now = System.currentTimeMillis();
        Set<String> h = have;
        if (!fresh && h != null && now - haveAt < 30_000) return h;
        Set<String> out = new HashSet<>();
        try {
            for (TranslateRemoteModel m : Tasks.await(RemoteModelManager.getInstance().getDownloadedModels(TranslateRemoteModel.class), 8, TimeUnit.SECONDS))
                out.add(m.getLanguage());
        } catch (Throwable e) {
            if (h != null) return h;
        }
        have = Collections.unmodifiableSet(out);
        haveAt = now;
        return have;
    }

    /** 这个语种翻译成中文需要的包都在本机 */
    static boolean ready(String src) {
        Set<String> d = downloaded(false);
        return d.contains(src) && d.contains("zh");
    }

    private static synchronized Translator client(String src) {
        Translator t = clients.get(src);
        if (t == null) {
            t = Translation.getClient(new TranslatorOptions.Builder().setSourceLanguage(ml(src)).setTargetLanguage(TranslateLanguage.CHINESE).build());
            clients.put(src, t);
        }
        return t;
    }

    /** 先提交翻译，马上返回；之后用 await 拿结果（翻译下一段时可以同时播放这一段） */
    static com.google.android.gms.tasks.Task<String> submit(String src, String text) {
        return client(src).translate(text);
    }

    static String await(com.google.android.gms.tasks.Task<String> t, long ms) throws Exception {
        return Tasks.await(t, ms, TimeUnit.MILLISECONDS);
    }

    /** 在调用线程上同步翻译（不能在主线程调用） */
    static String translate(String src, String text, long ms) throws Exception {
        return Tasks.await(client(src).translate(text), ms, TimeUnit.MILLISECONDS);
    }

    static synchronized void closeAll() {
        for (Translator t : clients.values()) {
            try {
                t.close();
            } catch (Throwable ignored) {
            }
        }
        clients.clear();
        if (lid != null) {
            try {
                lid.close();
            } catch (Throwable ignored) {
            }
            lid = null;
        }
    }

    /** 拉丁字母文字细分语种。识别不了就用备选值。 */
    static String latin(String text, String fallback) {
        try {
            synchronized (Mt.class) {
                if (lid == null) lid = LanguageIdentification.getClient();
            }
            String tag = Tasks.await(lid.identifyLanguage(text), 3, TimeUnit.SECONDS);
            if (tag == null || "und".equals(tag)) return fallback;
            return Global.norm(tag.split("-")[0]);
        } catch (Throwable e) {
            return fallback;
        }
    }

    static long free(Context c) {
        try {
            return new StatFs(c.getFilesDir().getAbsolutePath()).getAvailableBytes();
        } catch (Throwable e) {
            return -1;
        }
    }

    /**
     * 下载某个语种的翻译包（同时确保中文包在）。只在用户点了下载时调用。
     * 结果写进 state，页面轮询显示。
     */
    static void download(Context c, String lang, boolean wifi) {
        String now = state.get(lang);
        if (now != null && now.startsWith("下载中")) return;
        long f = free(c);
        if (f >= 0 && f < MIN_FREE) {
            state.put(lang, "失败：手机剩余空间不足 200 MB");
            return;
        }
        state.put(lang, wifi ? "下载中…（仅 Wi-Fi，没连 Wi-Fi 会一直等）" : "下载中…");
        new Thread(() -> {
            Map<String, Boolean> need = new LinkedHashMap<>();
            need.put(lang, true);
            need.put("zh", true);
            // 日译中等由 ML Kit 经英语中转，英语包也要在本机；已经在的话会立即完成
            need.put("en", true);
            DownloadConditions.Builder b = new DownloadConditions.Builder();
            if (wifi) b.requireWifi();
            DownloadConditions cond = b.build();
            try {
                for (String l : need.keySet()) {
                    Tasks.await(RemoteModelManager.getInstance().download(new TranslateRemoteModel.Builder(ml(l)).build(), cond), 30, TimeUnit.MINUTES);
                }
                state.remove(lang);
            } catch (java.util.concurrent.TimeoutException e) {
                state.put(lang, "失败：30 分钟内没下载完" + (wifi ? "（可能没连 Wi-Fi）" : "") + "，可以重试");
            } catch (Throwable e) {
                state.put(lang, "失败：" + reason(e) + "，可以重试");
            }
            downloaded(true);
        }, "tingye-model").start();
    }

    static void remove(String lang) {
        state.put(lang, "删除中…");
        new Thread(() -> {
            try {
                Tasks.await(RemoteModelManager.getInstance().deleteDownloadedModel(new TranslateRemoteModel.Builder(ml(lang)).build()), 30, TimeUnit.SECONDS);
                state.remove(lang);
            } catch (Throwable e) {
                state.put(lang, "删除失败：" + reason(e));
            }
            downloaded(true);
        }, "tingye-model").start();
    }

    static String reason(Throwable e) {
        Throwable t = e;
        while (t.getCause() != null && t.getCause() != t) t = t.getCause();
        String m = t.getMessage();
        if (m == null || m.isEmpty()) m = t.getClass().getSimpleName();
        return m.length() > 120 ? m.substring(0, 120) : m;
    }
}

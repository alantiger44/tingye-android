package app.tingye;

import android.media.AudioFormat;
import android.speech.tts.SynthesisCallback;
import android.speech.tts.SynthesisRequest;
import android.speech.tts.TextToSpeech;
import android.speech.tts.TextToSpeechService;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 系统朗读引擎「听页 · AI 翻译朗读」（Alpha 2 第一步）。
 * 阅读器把一段文字交过来 → 云端 Fish 合成 → 解码成 PCM → 分块交回系统。
 * 目前只接中文直读；日文、英文的翻译在下一步接入 ML Kit。
 */
public class TingyeTtsService extends TextToSpeechService {

    /** 输出语种：只输出中文 */
    private static final String[] OUTPUT = {"zho", "CHN", ""};
    /** 每组文字的最大字数：太长一次合成慢，太短句间停顿多 */
    private static final int GROUP = 300;

    /** 当前有效的请求代号。停止或来了新请求，代号就变，旧请求看到后停止写入 */
    private final AtomicInteger latest = new AtomicInteger();

    /** 最近一次错误（给诊断页用，不含正文） */
    static volatile String lastError = "";
    /** 本次运行里请求次数（给诊断页用） */
    static final AtomicInteger requests = new AtomicInteger();

    @Override
    protected int onIsLanguageAvailable(String lang, String country, String variant) {
        // 输入：日文、英文、中文。只声明实际能用的语种
        if ("zh".equals(lang) || "ja".equals(lang) || "en".equals(lang)) return TextToSpeech.LANG_AVAILABLE;
        return TextToSpeech.LANG_NOT_SUPPORTED;
    }

    @Override
    protected String[] onGetLanguage() {
        return OUTPUT;
    }

    @Override
    protected int onLoadLanguage(String lang, String country, String variant) {
        return onIsLanguageAvailable(lang, country, variant);
    }

    @Override
    protected void onStop() {
        latest.incrementAndGet();
    }

    @Override
    protected void onSynthesizeText(SynthesisRequest request, SynthesisCallback cb) {
        final int me = latest.incrementAndGet();
        requests.incrementAndGet();
        CharSequence cs = request.getCharSequenceText();
        String text = cs == null ? "" : cs.toString().trim();
        String lang = request.getLanguage();

        if (text.isEmpty()) {
            cb.start(16000, AudioFormat.ENCODING_PCM_16BIT, 1);
            cb.done();
            return;
        }
        // 外语原文还不能直接读：下一步接入翻译。现在明确报错，不用中文声音念日文
        if (!"zh".equals(lang)) {
            fail(cb, "翻译还没接入，暂时不能读外语原文");
            return;
        }
        if (!Tts.ready(this)) {
            fail(cb, "听页还没设置云端声音，请先打开听页设置");
            return;
        }

        String key = Tts.key(this), model = Tts.model(this), voice = Tts.ref(this, Tts.cur(this));
        int rate = 0;
        boolean started = false;
        try {
            for (String g : split(text, GROUP)) {
                if (latest.get() != me) return; // 已停止或换了新请求：不再写入，也不再调用 done
                File tmp = File.createTempFile("tts", ".mp3", getCacheDir());
                try {
                    byte[] mp3 = Tts.speak(key, model, voice, g);
                    try (FileOutputStream out = new FileOutputStream(tmp)) {
                        out.write(mp3);
                    }
                    Audio.Pcm pcm = Audio.decode(tmp);
                    if (!started) {
                        rate = pcm.rate;
                        cb.start(rate, AudioFormat.ENCODING_PCM_16BIT, 1);
                        started = true;
                    }
                    short[] d = Audio.resample(pcm.data, pcm.rate, rate);
                    if (!write(cb, d, rate, me)) return;
                } finally {
                    //noinspection ResultOfMethodCallIgnored
                    tmp.delete();
                }
            }
        } catch (IOException e) {
            fail(cb, Tts.message(e));
            return;
        }
        if (!started) {
            fail(cb, "云端没有返回可用的声音");
            return;
        }
        lastError = "";
        cb.done();
    }

    /** 分块交给系统。返回 false 表示已经被停止。 */
    private boolean write(SynthesisCallback cb, short[] d, int rate, int me) {
        int max = cb.getMaxBufferSize();
        int step = Math.max(2, (max / 2) & ~1);
        for (int off = 0; off < d.length; off += step) {
            if (latest.get() != me) return false;
            int n = Math.min(step, d.length - off);
            ByteBuffer bb = ByteBuffer.allocate(n * 2).order(ByteOrder.LITTLE_ENDIAN);
            for (int i = 0; i < n; i++) bb.putShort(d[off + i]);
            if (cb.audioAvailable(bb.array(), 0, bb.capacity()) != TextToSpeech.SUCCESS) return false;
        }
        return true;
    }

    private void fail(SynthesisCallback cb, String msg) {
        lastError = msg;
        cb.error();
    }

    /** 按句号、问号、感叹号、换行切开，每组不超过 max 字；单句过长就硬切。 */
    static List<String> split(String t, int max) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            cur.append(c);
            boolean end = "。！？!?\n".indexOf(c) >= 0;
            if (end || cur.length() >= max) {
                String s = cur.toString().trim();
                if (!s.isEmpty()) out.add(s);
                cur.setLength(0);
            }
        }
        String rest = cur.toString().trim();
        if (!rest.isEmpty()) out.add(rest);
        // 合并太碎的组，减少请求次数
        List<String> merged = new ArrayList<>();
        StringBuilder acc = new StringBuilder();
        for (String s : out) {
            if (acc.length() + s.length() > max && acc.length() > 0) {
                merged.add(acc.toString());
                acc.setLength(0);
            }
            acc.append(s);
        }
        if (acc.length() > 0) merged.add(acc.toString());
        return merged;
    }
}

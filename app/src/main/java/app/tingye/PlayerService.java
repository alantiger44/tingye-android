package app.tingye;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.media.MediaMetadata;
import android.media.PlaybackParams;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * 前台朗读服务：按顺序合成队列里的段落，解码成 PCM 后连续写进一条 AudioTrack，
 * 所以锁屏、切到别的应用时也能一直读，段与段之间没有空隙。
 */
public class PlayerService extends Service {
    interface Listener {
        void onPlayerEvent(String json);
    }

    static volatile PlayerService inst;
    /** 听页内朗读最近一次实际用的声音（给云端声音页和诊断看） */
    static volatile String lastEngine = "";
    /** 听页内朗读最近一次出错的原因（诊断用，不含正文） */
    static volatile String lastError = "";
    /** 这一轮朗读里云端失败过：之后都用本机声音（只切换一次，不来回切） */
    private volatile boolean fellBack;
    private SysVoice local;
    static volatile Listener listener;
    private static final List<Consumer<PlayerService>> pending = new ArrayList<>();

    static final String ACT_TOGGLE = "app.tingye.TOGGLE", ACT_NEXT = "app.tingye.NEXT",
            ACT_PREV = "app.tingye.PREV", ACT_STOP = "app.tingye.STOP";
    private static final int AHEAD = 4;

    static final class Item {
        final String id, text, title, url;
        volatile String parts;   // 网页分好的片段（角色声音），没有时用 text
        volatile String narr = "", dlg = "";   // 网页分片段时用的旁白、对白声音
        volatile int ver;   // 片段换过的次数：换之前开始合成的音频作废
        volatile Audio.Pcm pcm;
        volatile String error;
        volatile boolean loading;

        Item(String id, String text, String title, String url) {
            this.id = id;
            this.text = text;
            this.title = title;
            this.url = url;
        }
    }

    private final List<Item> queue = new ArrayList<>();
    private final List<long[]> marks = new ArrayList<>();   // {队列序号, 起始帧, 帧数}
    private final Object lock = new Object();
    private final ExecutorService synth = Executors.newSingleThreadExecutor();
    private Handler main;
    private volatile AudioTrack track;
    private volatile Thread writer;
    private volatile int gen;
    private volatile boolean playing, waitingEnd;
    private volatile long written;
    private volatile int cur = -1;
    private int lastItem = -1;
    private long drainedSince;
    private boolean endSent, bufferingSent;
    private float rate = 1f;
    private MediaSession session;
    private PowerManager.WakeLock wake;
    private AudioManager audio;
    private AudioFocusRequest focus;
    private final AudioAttributes attrs = new AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build();

    private final BroadcastReceiver noisy = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            pause();
        }
    };

    /** 在主线程上对服务执行操作；服务没启动就先启动它。 */
    static void run(Context c, Consumer<PlayerService> f) {
        new Handler(Looper.getMainLooper()).post(() -> {
            PlayerService p = inst;
            if (p != null) {
                f.accept(p);
                return;
            }
            synchronized (pending) {
                pending.add(f);
            }
            Intent i = new Intent(c, PlayerService.class);
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i);
            else c.startService(i);
        });
    }

    @Override
    public void onCreate() {
        super.onCreate();
        Crash.install(this);
        main = new Handler(Looper.getMainLooper());
        rate = Tts.prefs(this).getFloat("rate", 1f);
        audio = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "tingye:play");
        wake.setReferenceCounted(false);
        session = new MediaSession(this, "tingye");
        session.setCallback(new MediaSession.Callback() {
            @Override
            public void onPlay() { resume(); }

            @Override
            public void onPause() { pause(); }

            @Override
            public void onSkipToNext() { skip(1); }

            @Override
            public void onSkipToPrevious() { skip(-1); }

            @Override
            public void onStop() { stopAll(); }
        });
        session.setActive(true);
        NotificationManager nm = getSystemService(NotificationManager.class);
        NotificationChannel ch = new NotificationChannel("play", "朗读", NotificationManager.IMPORTANCE_LOW);
        ch.setShowBadge(false);
        nm.createNotificationChannel(ch);
        Notification n = notification();
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        else startForeground(1, n);
        IntentFilter f = new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(noisy, f, Context.RECEIVER_EXPORTED);
        else registerReceiver(noisy, f);
        inst = this;
        main.post(this::tick);
        List<Consumer<PlayerService>> todo;
        synchronized (pending) {
            todo = new ArrayList<>(pending);
            pending.clear();
        }
        for (Consumer<PlayerService> f2 : todo) f2.accept(this);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String a = intent == null ? null : intent.getAction();
        if (ACT_TOGGLE.equals(a)) {
            if (playing) pause();
            else resume();
        } else if (ACT_NEXT.equals(a)) skip(1);
        else if (ACT_PREV.equals(a)) skip(-1);
        else if (ACT_STOP.equals(a)) stopAll();
        return START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    @Override
    public void onDestroy() {
        inst = null;
        gen++;
        releaseTrack();
        synth.shutdownNow();
        SysVoice lv = local;
        local = null;
        if (lv != null) lv.close();
        try {
            unregisterReceiver(noisy);
        } catch (RuntimeException ignored) {
        }
        session.release();
        if (wake.isHeld()) wake.release();
        abandonFocus();
        super.onDestroy();
    }

    // ---------- 网页端调用 ----------

    void setQueue(String json, int start) {
        List<Item> items = parse(json);
        if (items.isEmpty()) return;
        synchronized (queue) {
            queue.clear();
            queue.addAll(items);
        }
        fellBack = false;
        playing = true;
        startFrom(Math.max(0, Math.min(items.size() - 1, start)));
        afterPlayChange();
    }

    void append(String json) {
        List<Item> items = parse(json);
        synchronized (queue) {
            for (Item it : items) {
                boolean dup = false;
                for (Item q : queue) if (q.id.equals(it.id)) { dup = true; break; }
                if (!dup) queue.add(it);
            }
        }
        waitingEnd = false;
        boolean wasEnded = endSent;
        endSent = false;
        wakeWriter();
        ensureAhead(Math.max(0, cur));
        if (wasEnded && !items.isEmpty() && !playing) {   // 网页晚到的下一章：接着读
            playing = true;
            AudioTrack t = track;
            if (t != null) {
                try {
                    t.play();
                } catch (IllegalStateException ignored) {
                }
            }
            afterPlayChange();
        }
    }

    void pause() {
        if (!playing) return;
        playing = false;
        AudioTrack t = track;
        if (t != null) {
            try {
                t.pause();
            } catch (IllegalStateException ignored) {
            }
        }
        afterPlayChange();
    }

    void resume() {
        if (playing) return;
        Item it = item(cur);
        if (it == null) return;
        for (int j = cur; j < cur + AHEAD; j++) {
            Item x = item(j);
            if (x != null) x.error = null;
        }
        ensureAhead(cur);
        playing = true;
        endSent = false;
        if (waitingEnd && cur >= size() - 1 && written > 0 && drained()) {
            startFrom(cur);   // 已读完：从最后一段重新开始
        } else {
            AudioTrack t = track;
            if (t != null) {
                try {
                    t.play();
                } catch (IllegalStateException ignored) {
                }
            }
        }
        wakeWriter();
        afterPlayChange();
    }

    void skip(int n) {
        int to = cur + n;
        if (to < 0 || to >= size()) return;
        Item it = item(to);
        if (it != null) it.error = null;
        playing = true;
        startFrom(to);
        afterPlayChange();
    }

    void setRate(float r) {
        rate = Math.max(0.5f, Math.min(2f, r));
        Tts.prefs(this).edit().putFloat("rate", rate).apply();
        applyRate(track);
        updateSession();
    }

    void stopAll() {
        playing = false;
        gen++;
        releaseTrack();
        synchronized (queue) {
            queue.clear();
        }
        cur = -1;
        emit(state());
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    JSONObject status() {
        JSONObject o = new JSONObject();
        try {
            Item it = item(cur);
            o.put("playing", playing);
            o.put("rate", rate);
            o.put("id", it == null ? "" : it.id);
            o.put("url", it == null ? "" : it.url);
            o.put("title", it == null ? "" : it.title);
        } catch (JSONException ignored) {
        }
        return o;
    }

    // ---------- 播放 ----------

    private List<Item> parse(String json) {
        List<Item> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(json);
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                String text = o.optString("t", "").trim();
                if (text.isEmpty()) continue;
                Item it = new Item(o.optString("id"), text, o.optString("title"), o.optString("url"));
                JSONArray p = o.optJSONArray("p");
                if (p != null && p.length() > 0) it.parts = p.toString();
                it.narr = o.optString("n");
                it.dlg = o.optString("d");
                out.add(it);
            }
        } catch (JSONException ignored) {
        }
        return out;
    }

    /** 角色声音或发音词典改了：还没合成的段落换成新的片段。 */
    void update(String json) {
        boolean restart = false;
        try {
            JSONArray a = new JSONArray(json);
            long lastWritten = -1;
            synchronized (marks) {
                for (long[] x : marks) lastWritten = Math.max(lastWritten, x[0]);
            }
            synchronized (queue) {
                for (int i = 0; i < a.length(); i++) {
                    JSONObject o = a.getJSONObject(i);
                    JSONArray p = o.optJSONArray("p");
                    for (int k = 0; k < queue.size(); k++) {
                        Item it = queue.get(k);
                        if (!it.id.equals(o.optString("id")) || k < cur) continue;
                        it.parts = p != null && p.length() > 0 ? p.toString() : null;
                        it.narr = o.optString("n", it.narr);
                        it.dlg = o.optString("d", it.dlg);
                        it.ver++;
                        it.pcm = null;
                        it.error = null;
                        if (k <= lastWritten) restart = true;   // 已经写进音轨的旧声音也要换掉
                    }
                }
            }
        } catch (JSONException ignored) {
        }
        if (restart) main.post(() -> {
            if (size() > 0) startFrom(Math.max(0, Math.min(cur, size() - 1)));
        });
        else wakeWriter();
    }

    /** 首页换了旁白或对白声音：从当前这段起用新声音重新读，不再播放旧声音。 */
    void voiceChanged() {
        Tts.bump();
        synchronized (queue) {
            for (int k = Math.max(0, cur); k < queue.size(); k++) {
                Item it = queue.get(k);
                it.ver++;
                it.pcm = null;
                it.error = null;
            }
        }
        if (size() > 0 && cur >= 0 && cur < size()) startFrom(cur);
    }

    static void voiceChangedIfRunning() {
        new Handler(Looper.getMainLooper()).post(() -> {
            PlayerService p = inst;
            if (p != null) p.voiceChanged();
        });
    }

    private int size() {
        synchronized (queue) {
            return queue.size();
        }
    }

    private Item item(int k) {
        synchronized (queue) {
            return k >= 0 && k < queue.size() ? queue.get(k) : null;
        }
    }

    private int indexOf(Item it) {
        synchronized (queue) {
            return queue.indexOf(it);
        }
    }

    private void startFrom(int index) {
        gen++;
        releaseTrack();
        synchronized (marks) {
            marks.clear();
        }
        written = 0;
        cur = index;
        lastItem = -1;
        waitingEnd = false;
        endSent = false;
        drainedSince = 0;
        ensureAhead(index);
        final int g = gen;
        Thread t = new Thread(() -> writeLoop(g, index), "tingye-writer");
        writer = t;
        t.start();
        Item it = item(index);
        if (it != null) emitItem(it, index);
    }

    private void writeLoop(int g, int from) {
        AudioTrack tr = null;
        int trackRate = 0;
        try {
            for (int k = from; g == gen; k++) {
                Item it = waitItem(g, k);
                if (it == null || g != gen) return;
                if (it.error != null) {
                    final String msg = it.error;
                    while (g == gen && playing && !drained()) sleepLock(100);   // 先把上一段读完
                    main.post(() -> {
                        if (g == gen) {
                            pause();
                            emitError(msg);
                        }
                    });
                    while (g == gen && it.error != null) sleepLock(300);
                    k--;   // 用户点播放后重试这一段
                    continue;
                }
                Audio.Pcm pcm = it.pcm;
                if (pcm == null) {
                    k--;
                    continue;
                }
                if (tr == null) {
                    trackRate = pcm.rate;
                    tr = makeTrack(trackRate);
                    if (g != gen) {
                        tr.release();
                        return;
                    }
                    track = tr;
                    if (playing) tr.play();
                }
                short[] data = pcm.rate == trackRate ? pcm.data : Audio.resample(pcm.data, pcm.rate, trackRate);
                synchronized (marks) {
                    marks.add(new long[]{k, written, data.length});
                }
                int off = 0;
                while (off < data.length) {
                    if (g != gen) return;
                    if (!playing) {
                        sleepLock(200);
                        continue;
                    }
                    int n = tr.write(data, off, Math.min(4096, data.length - off));
                    if (n < 0) return;
                    off += n;
                }
                written += data.length;
                ensureAhead(k + 1);
            }
        } catch (RuntimeException ignored) {
            // 音轨被释放时写入会失败，直接结束这个写入线程
        }
    }

    /** 等第 k 段合成好；队列到头时通知网页继续追加。 */
    private Item waitItem(int g, int k) {
        boolean asked = false;
        while (g == gen) {
            Item it = item(k);
            if (it != null) {
                waitingEnd = false;
                if (it.pcm != null || it.error != null) return it;
                ensureAhead(k);
            } else {
                waitingEnd = true;
                if (!asked) {
                    asked = true;
                    emit("{\"t\":\"need\"}");
                }
            }
            sleepLock(250);
        }
        return null;
    }

    private void sleepLock(long ms) {
        synchronized (lock) {
            try {
                lock.wait(ms);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private void wakeWriter() {
        synchronized (lock) {
            lock.notifyAll();
        }
    }

    private AudioTrack makeTrack(int sampleRate) {
        int min = AudioTrack.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
        AudioTrack t = new AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(new AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build())
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(Math.max(min * 4, sampleRate))
                .build();
        applyRate(t);
        return t;
    }

    private void applyRate(AudioTrack t) {
        if (t == null) return;
        try {
            t.setPlaybackParams(new PlaybackParams().setSpeed(rate).setPitch(1f));
        } catch (RuntimeException ignored) {
        }
    }

    private void releaseTrack() {
        final AudioTrack t = track;
        final Thread w = writer;
        track = null;
        writer = null;
        wakeWriter();
        if (t == null) return;
        try {
            t.pause();
            t.flush();
            t.stop();
        } catch (IllegalStateException ignored) {
        }
        new Thread(() -> {
            try {
                if (w != null) w.join(800);
            } catch (InterruptedException ignored) {
            }
            t.release();
        }).start();
    }

    /** 提前合成后面几段，并释放已经读过的段落占的内存。 */
    private void ensureAhead(int from) {
        List<Item> todo = new ArrayList<>();
        synchronized (queue) {
            for (int j = Math.max(0, from); j < Math.min(queue.size(), from + AHEAD); j++) {
                Item it = queue.get(j);
                if (it.pcm == null && !it.loading && it.error == null) {
                    it.loading = true;
                    todo.add(it);
                }
            }
            for (int j = 0; j < Math.min(queue.size(), cur - 1); j++) queue.get(j).pcm = null;
        }
        for (Item it : todo) {
            synth.execute(() -> {
                try {
                    int at = indexOf(it);
                    if (at < 0 || at + 1 < cur || at > cur + AHEAD + 2) return;
                    final int v0 = it.ver, g0 = Tts.ver;
                    String p = it.parts;
                    // 离线录音：设置完全一样才用；对不上就联网用新设置读
                    File f = Tts.offline(this, it.url, it.text, p, it.narr, it.dlg);
                    Audio.Pcm pcm = null;
                    if (f == null && (!Tts.ready(this) || fellBack)) {
                        // 没连接云端（或这一轮已经改用本机）：用本机中文声音
                        pcm = localPcm(it, v0);
                        if (pcm == null) return;
                    } else if (f == null) {
                        try {
                            f = p != null ? Tts.synthParts(this, p, it.narr, it.dlg, Tts.cur(this), Tts.dlg(this)) : Tts.synth(this, it.text);
                            lastEngine = "Fish 云端（" + Tts.FREE + "）";
                        } catch (java.io.IOException e) {
                            // 没网：用这本书以前下载的这段录音顶上（声音、读音可能是旧的）
                            File old = Tts.offlineOld(this, it.url, it.text);
                            if (old != null) {
                                f = old;
                                noteOnce("没网，先放这本书之前下载的录音（声音可能是旧的）");
                            } else if (!SysVoice.pick(this, "").isEmpty() && v0 == it.ver) {
                                // 云端失败：这一轮改用本机中文声音（只切换一次）
                                fellBack = true;
                                main.post(() -> android.widget.Toast.makeText(this, "已切换到本机中文声音", android.widget.Toast.LENGTH_SHORT).show());
                                pcm = localPcm(it, v0);
                                if (pcm == null) return;
                            } else throw e;
                        }
                    }
                    if (pcm == null) pcm = Audio.decode(f);
                    if (v0 == it.ver && g0 == Tts.ver) it.pcm = pcm;   // 合成期间换了声音：这段作废，重新合成
                } catch (Exception e) {
                    it.error = Tts.message(e);
                    lastError = it.error;
                } finally {
                    it.loading = false;
                    wakeWriter();
                }
            });
        }
    }

    private boolean noted;

    /** 用本机中文声音合成一段（不经过听页自己的引擎）。被跳过或换段时返回 null。 */
    private Audio.Pcm localPcm(Item it, int v0) throws java.io.IOException {
        String pkg = SysVoice.pick(this, "");
        if (pkg.isEmpty()) throw new java.io.IOException("没有连接云端声音，手机里也没有可用的中文朗读声音");
        SysVoice lv = local;
        if (lv != null && lv.failed()) {
            // 上次没连上：不再复用，重新连接
            lv.close();
            lv = null;
            local = null;
        }
        if (lv == null || !lv.pkg.equals(pkg)) {
            if (lv != null) lv.close();
            lv = new SysVoice(this, pkg);
            local = lv;
        }
        Wav.Pcm w = lv.synth(it.text, java.util.Locale.SIMPLIFIED_CHINESE, 1f, 1f, () -> v0 != it.ver || indexOf(it) < 0, getCacheDir());
        if (w == null) return null;
        lastEngine = "本机：" + pkg;
        return new Audio.Pcm(w.data, w.rate);
    }

    private void noteOnce(String msg) {
        if (noted) return;
        noted = true;
        main.post(() -> android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_LONG).show());
    }

    private boolean drained() {
        AudioTrack t = track;
        if (t == null) return true;
        long head = t.getPlaybackHeadPosition() & 0xffffffffL;
        return head >= written;
    }

    /** 每 0.15 秒根据实际播放到的位置通知网页（高亮、换章）。 */
    private void tick() {
        if (inst != this) return;
        AudioTrack t = track;
        if (t != null) {
            long head = t.getPlaybackHeadPosition() & 0xffffffffL;
            long[] m = null;
            synchronized (marks) {
                for (long[] x : marks) {
                    if (x[1] <= head) m = x;
                    else break;
                }
            }
            if (m != null) {
                int k = (int) m[0];
                Item it = item(k);
                if (k != lastItem && it != null) {
                    lastItem = k;
                    cur = k;
                    emitItem(it, k);
                    ensureAhead(k);
                }
                if (playing && it != null && listener != null) {
                    float f = Math.min(1f, (head - m[1]) / (float) Math.max(1, m[2]));
                    emit("{\"t\":\"prog\",\"id\":" + JSONObject.quote(it.id) + ",\"f\":" + f + "}");
                }
            }
            boolean dry = playing && head >= written;
            if (dry) {
                if (drainedSince == 0) drainedSince = System.currentTimeMillis();
                long idle = System.currentTimeMillis() - drainedSince;
                if (waitingEnd && idle > 15000 && !endSent) {
                    endSent = true;
                    playing = false;
                    emit("{\"t\":\"end\"}");
                    afterPlayChange();
                } else if (!waitingEnd && idle > 600 && !bufferingSent) {
                    bufferingSent = true;
                    emit(state());
                }
            } else {
                drainedSince = 0;
                if (bufferingSent) {
                    bufferingSent = false;
                    emit(state());
                }
            }
        } else if (playing && !bufferingSent) {
            bufferingSent = true;
            emit(state());
        }
        main.postDelayed(this::tick, 150);
    }

    // ---------- 通知、锁屏、音频焦点 ----------

    private void afterPlayChange() {
        if (playing) {
            requestFocus();
            if (!wake.isHeld()) wake.acquire();
        } else if (wake.isHeld()) wake.release();
        updateSession();
        emit(state());
    }

    private void requestFocus() {
        if (focus == null) {
            focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(attrs)
                    .setOnAudioFocusChangeListener(change -> {
                        if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
                            main.post(this::pause);
                    })
                    .build();
        }
        audio.requestAudioFocus(focus);
    }

    private void abandonFocus() {
        if (focus != null) audio.abandonAudioFocusRequest(focus);
    }

    private void updateSession() {
        Item it = item(cur);
        String title = it == null ? "听页" : it.title;
        session.setMetadata(new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, "听页 · 云端声音")
                .build());
        session.setPlaybackState(new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE
                        | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS | PlaybackState.ACTION_STOP)
                .setState(playing ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED,
                        PlaybackState.PLAYBACK_POSITION_UNKNOWN, playing ? rate : 0f)
                .build());
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.notify(1, notification());
    }

    private PendingIntent action(String a, int code) {
        Intent i = new Intent(this, PlayerService.class).setAction(a);
        return PendingIntent.getService(this, code, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private Notification.Action button(int icon, String label, String a, int code) {
        return new Notification.Action.Builder(Icon.createWithResource(this, icon), label, action(a, code)).build();
    }

    private Notification notification() {
        Item it = item(cur);
        Intent open = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent content = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this, "play")
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle(it == null ? "听页" : it.title)
                .setContentText(playing ? "正在朗读 · 云端声音" : "已暂停")
                .setContentIntent(content)
                .setOngoing(playing)
                .setShowWhen(false)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .addAction(button(android.R.drawable.ic_media_previous, "上一段", ACT_PREV, 1))
                .addAction(button(playing ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play,
                        playing ? "暂停" : "播放", ACT_TOGGLE, 2))
                .addAction(button(android.R.drawable.ic_media_next, "下一段", ACT_NEXT, 3))
                .addAction(button(android.R.drawable.ic_menu_close_clear_cancel, "关闭", ACT_STOP, 4))
                .setStyle(new Notification.MediaStyle()
                        .setMediaSession(session.getSessionToken())
                        .setShowActionsInCompactView(0, 1, 2))
                .build();
    }

    // ---------- 事件 ----------

    private String state() {
        JSONObject o = status();
        try {
            o.put("t", "state");
            o.put("buf", playing && (track == null || drained()) && !waitingEnd);
        } catch (JSONException ignored) {
        }
        return o.toString();
    }

    private void emitItem(Item it, int k) {
        Tts.prefs(this).edit().putString("lastUrl", it.url).putString("lastTitle", it.title).apply();
        updateSession();
        emit("{\"t\":\"item\",\"id\":" + JSONObject.quote(it.id) + "}");
    }

    private void emitError(String msg) {
        emit("{\"t\":\"err\",\"msg\":" + JSONObject.quote(msg) + "}");
    }

    private void emit(String json) {
        Listener l = listener;
        if (l != null) l.onPlayerEvent(json);
    }
}

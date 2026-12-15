package app.tingye;

import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;

/** 把云端 MP3 解码成单声道 PCM，并统一每段首尾的停顿，拼接起来更连贯。 */
final class Audio {
    static final class Pcm {
        final short[] data;
        final int rate;

        Pcm(short[] data, int rate) {
            this.data = data;
            this.rate = rate;
        }
    }

    private Audio() {}

    static Pcm decode(File f) throws IOException {
        MediaExtractor ex = new MediaExtractor();
        MediaCodec codec = null;
        try {
            ex.setDataSource(f.getPath());
            MediaFormat fmt = null;
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat m = ex.getTrackFormat(i);
                String mime = m.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) {
                    ex.selectTrack(i);
                    fmt = m;
                    break;
                }
            }
            if (fmt == null) throw new IOException("云端音频格式不对");
            int rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE);
            int channels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
            codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME));
            codec.configure(fmt, null, null, 0);
            codec.start();
            short[] out = new short[rate * 60];
            int n = 0;
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean inputDone = false;
            long deadline = System.currentTimeMillis() + 60000;
            while (System.currentTimeMillis() < deadline) {
                if (!inputDone) {
                    int ii = codec.dequeueInputBuffer(10000);
                    if (ii >= 0) {
                        ByteBuffer b = codec.getInputBuffer(ii);
                        int size = b == null ? -1 : ex.readSampleData(b, 0);
                        if (size < 0) {
                            codec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inputDone = true;
                        } else {
                            codec.queueInputBuffer(ii, 0, size, ex.getSampleTime(), 0);
                            ex.advance();
                        }
                    }
                }
                int oi = codec.dequeueOutputBuffer(info, 10000);
                if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat of = codec.getOutputFormat();
                    rate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                    channels = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                } else if (oi >= 0) {
                    ByteBuffer ob = codec.getOutputBuffer(oi);
                    if (ob != null && info.size > 0) {
                        ob.position(info.offset);
                        ob.limit(info.offset + info.size);
                        ShortBuffer sb = ob.order(ByteOrder.nativeOrder()).asShortBuffer();
                        int frames = sb.remaining() / Math.max(1, channels);
                        if (n + frames > out.length) out = java.util.Arrays.copyOf(out, Math.max(out.length * 2, n + frames));
                        for (int k = 0; k < frames; k++) {
                            int s = 0;
                            for (int c = 0; c < channels; c++) s += sb.get(k * channels + c);
                            out[n++] = (short) (s / Math.max(1, channels));
                        }
                    }
                    codec.releaseOutputBuffer(oi, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break;
                }
            }
            if (n == 0) throw new IOException("云端音频是空的");
            return trim(java.util.Arrays.copyOf(out, n), rate);
        } finally {
            if (codec != null) {
                try {
                    codec.stop();
                } catch (RuntimeException ignored) {
                }
                codec.release();
            }
            ex.release();
        }
    }

    /** 开头只留约 0.06 秒、结尾留约 0.22 秒的静音。 */
    static Pcm trim(short[] d, int rate) {
        int w = Math.max(1, rate / 100);
        int head = quiet(d, w, false), tail = quiet(d, w, true);
        int start = Math.max(0, head - rate * 6 / 100);
        int end = Math.min(d.length, d.length - tail + rate * 22 / 100);
        if (end - start < rate / 5) return new Pcm(d, rate);
        return new Pcm(java.util.Arrays.copyOfRange(d, start, end), rate);
    }

    /** 从开头（或结尾）算起有多少采样是静音，最多 1.5 秒。 */
    private static int quiet(short[] d, int w, boolean fromEnd) {
        int limit = Math.min(d.length, w * 150), k = 0;
        while (k + w <= limit) {
            double e = 0;
            for (int j = 0; j < w; j++) {
                int s = d[fromEnd ? d.length - 1 - k - j : k + j];
                e += (double) s * s;
            }
            if (Math.sqrt(e / w) > 390) break;
            k += w;
        }
        return k;
    }

    /** 采样率不一致时做简单的线性重采样。 */
    static short[] resample(short[] d, int from, int to) {
        if (from == to || d.length == 0) return d;
        int n = (int) ((long) d.length * to / from);
        short[] r = new short[n];
        for (int i = 0; i < n; i++) {
            double p = (double) i * from / to;
            int a = (int) p;
            int b = Math.min(d.length - 1, a + 1);
            double f = p - a;
            r[i] = (short) Math.round(d[Math.min(a, d.length - 1)] * (1 - f) + d[b] * f);
        }
        return r;
    }
}

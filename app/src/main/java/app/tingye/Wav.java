package app.tingye;

import java.io.IOException;

/**
 * 读取其他朗读引擎写出的 WAV，取出 PCM（统一成单声道 16 位）。
 * WAV 文件头不能当成声音交给系统，所以这里只取 data 块。纯 Java，可以单独测试。
 */
final class Wav {
    private Wav() {
    }

    static final class Pcm {
        final short[] data;
        final int rate;

        Pcm(short[] data, int rate) {
            this.data = data;
            this.rate = rate;
        }
    }

    private static int u16(byte[] b, int o) {
        return (b[o] & 0xff) | (b[o + 1] & 0xff) << 8;
    }

    private static long u32(byte[] b, int o) {
        return (u16(b, o) | (long) u16(b, o + 2) << 16) & 0xffffffffL;
    }

    private static String tag(byte[] b, int o) {
        return new String(b, o, 4, java.nio.charset.StandardCharsets.US_ASCII);
    }

    static Pcm parse(byte[] b) throws IOException {
        if (b == null || b.length < 12 || !"RIFF".equals(tag(b, 0)) || !"WAVE".equals(tag(b, 8)))
            throw new IOException("引擎返回的不是 WAV 声音");
        int pos = 12, format = -1, ch = 1, bits = 16, dataOff = -1, dataLen = 0;
        long rate = 0;
        while (pos + 8 <= b.length) {
            String id = tag(b, pos);
            long len = u32(b, pos + 4);
            int body = pos + 8;
            if ("fmt ".equals(id) && body + 16 <= b.length) {
                format = u16(b, body);
                ch = u16(b, body + 2);
                rate = u32(b, body + 4);
                bits = u16(b, body + 14);
                if (format == 0xFFFE && len >= 26 && body + 26 <= b.length) format = u16(b, body + 24);
            } else if ("data".equals(id)) {
                long avail = b.length - body;
                // 中途停止时文件头里的长度可能是 0 或者不准，按实际剩余的读
                dataLen = (int) (len == 0 || len > avail ? avail : len);
                dataOff = body;
                break;
            }
            long next = body + len + (len & 1);
            if (next > b.length || len > Integer.MAX_VALUE) break;
            pos = (int) next;
        }
        if (dataOff < 0) throw new IOException("WAV 里没有声音数据");
        if (format < 0 || rate < 4000 || rate > 192000 || ch < 1 || ch > 8)
            throw new IOException("WAV 格式无法识别");
        int bytes = bits / 8;
        if (bytes < 1 || !(format == 1 && (bits == 8 || bits == 16 || bits == 24 || bits == 32) || format == 3 && bits == 32))
            throw new IOException("不支持的 WAV 编码（" + format + "/" + bits + " 位）");
        int frame = bytes * ch;
        int frames = dataLen / frame;
        short[] out = new short[frames];
        for (int f = 0; f < frames; f++) {
            long sum = 0;
            int o = dataOff + f * frame;
            for (int c = 0; c < ch; c++, o += bytes) sum += sample(b, o, format, bits);
            out[f] = (short) Math.max(-32768, Math.min(32767, sum / ch));
        }
        return new Pcm(out, (int) rate);
    }

    private static int sample(byte[] b, int o, int format, int bits) {
        if (format == 3) {
            float v = Float.intBitsToFloat((int) u32(b, o));
            return Math.round(Math.max(-1f, Math.min(1f, v)) * 32767f);
        }
        switch (bits) {
            case 8:
                return ((b[o] & 0xff) - 128) << 8;
            case 16:
                return (short) u16(b, o);
            case 24:
                return (b[o + 2] << 8) | (b[o + 1] & 0xff);
            default:
                return b[o + 3] << 8 | (b[o + 2] & 0xff);
        }
    }
}

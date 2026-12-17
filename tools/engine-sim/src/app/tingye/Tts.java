package app.tingye;
import android.content.Context;
import java.io.IOException;
/** 模拟用：只保留引擎用到的几个方法。speak 的行为可调：失败 / 成功（返回 WAV）/ 第二次起失败 / 慢 */
final class Tts {
  static final String FREE = "s3-pro-free";
  static volatile int speaks = 0;
  static volatile String mode = "fail";
  static volatile long delayMs = 0;
  static final java.util.List<String> TEXTS = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
  /** 云端成功返回声音的文字 */
  static final java.util.List<String> OK = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
  static String key(Context c) { return c.getSharedPreferences("tingye", 0).getString("key", ""); }
  static String model(Context c) { return FREE; }
  static String cur(Context c) { return "v"; }
  static String ref(Context c, String s) { return key(c).isEmpty() ? "" : "ref"; }
  static boolean ready(Context c) { return !key(c).isEmpty(); }
  static byte[] speak(String key, String model, Object voice, String text) throws IOException {
    int n; synchronized (Tts.class) { n = ++speaks; } TEXTS.add(text);
    if (delayMs > 0) try { Thread.sleep(delayMs); } catch (InterruptedException e) { throw new IOException("模拟：被中断"); }
    if ("fail".equals(mode) || ("failSecond".equals(mode) && n >= 2)) throw new IOException("模拟：网络不可用");
    OK.add(text);
    return wav(text.length() * 2205);
  }
  /** 22050 Hz 单声道 16 位 WAV */
  static byte[] wav(int samples) {
    java.nio.ByteBuffer b = java.nio.ByteBuffer.allocate(44 + samples * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN);
    b.put("RIFF".getBytes()).putInt(36 + samples * 2).put("WAVE".getBytes()).put("fmt ".getBytes()).putInt(16).putShort((short) 1).putShort((short) 1)
     .putInt(22050).putInt(44100).putShort((short) 2).putShort((short) 16).put("data".getBytes()).putInt(samples * 2);
    for (int i = 0; i < samples; i++) b.putShort((short) (Math.sin(i / 10.0) * 3000));
    return b.array();
  }
  static String message(Throwable e) { return e.getMessage(); }
}

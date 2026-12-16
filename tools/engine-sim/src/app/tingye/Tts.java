package app.tingye;
import android.content.Context;
import java.io.IOException;
/** 模拟用：只保留引擎用到的几个方法；speak 一旦被调用就记下来（测试要求默认不上传） */
final class Tts {
  static final String FREE = "s3-pro-free"; static int speaks = 0;
  static String key(Context c) { return c.getSharedPreferences("tingye", 0).getString("key", ""); }
  static String model(Context c) { return FREE; }
  static String cur(Context c) { return "v"; }
  static String ref(Context c, String s) { return key(c).isEmpty() ? "" : "ref"; }
  static boolean ready(Context c) { return !key(c).isEmpty(); }
  static byte[] speak(String key, String model, Object voice, String text) throws IOException { speaks++; throw new IOException("模拟：网络不可用"); }
  static String message(Throwable e) { return e.getMessage(); }
}

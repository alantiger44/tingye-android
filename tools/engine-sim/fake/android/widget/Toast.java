package android.widget;
import android.content.Context;
/** 模拟用：记下显示过的提示 */
public class Toast { public static final int LENGTH_SHORT = 0, LENGTH_LONG = 1; public static final java.util.List<String> SHOWN = new java.util.ArrayList<>(); private final String t;
  private Toast(String t) { this.t = t; } public static Toast makeText(Context c, CharSequence t, int d) { return new Toast(String.valueOf(t)); } public void show() { SHOWN.add(t); } }

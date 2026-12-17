package com.google.mlkit.nl.translate;
import com.google.android.gms.tasks.Task; import java.util.*; import java.util.concurrent.atomic.*;
public class Translation {
  public static final AtomicInteger FAILS = new AtomicInteger();   // 接下来失败几次
  public static final List<String> CALLS = Collections.synchronizedList(new ArrayList<>());
  public static long DELAY = 20;
  /** 接下来几次翻译把专名记号弄丢（模拟翻译器乱改记号） */
  public static final AtomicInteger DROP = new AtomicInteger();
  public static Translator getClient(TranslatorOptions o){ return new Translator(){
    public Task<String> translate(String s){ CALLS.add(o.src+"|"+s); try{Thread.sleep(DELAY);}catch(Exception e){}
      if (FAILS.get()>0){ FAILS.decrementAndGet(); return new Task<>(null, new RuntimeException("模拟翻译失败")); }
      if (s.startsWith("日本のアイドル文化は時代とともに変化している")) return new Task<>("日本的 偶像文化正在随着时代而变化。", null);
      // 和真实翻译器一样把看不懂的记号原样留下
      StringBuilder keep = new StringBuilder(); java.util.regex.Matcher m = java.util.regex.Pattern.compile("ZQX[A-Z]").matcher(s);
      while (m.find()) keep.append(' ').append(m.group());
      if (DROP.get() > 0 && keep.length() > 0) { DROP.decrementAndGet(); keep.setLength(0); }
      return new Task<>("译文：" + s.length() + "字" + keep, null); }
    public void close(){} }; }
}

package com.google.mlkit.nl.translate;
import com.google.android.gms.tasks.Task; import java.util.*; import java.util.concurrent.atomic.*;
public class Translation {
  public static final AtomicInteger FAILS = new AtomicInteger();   // 接下来失败几次
  public static final List<String> CALLS = Collections.synchronizedList(new ArrayList<>());
  public static long DELAY = 20;
  public static Translator getClient(TranslatorOptions o){ return new Translator(){
    public Task<String> translate(String s){ CALLS.add(o.src+"|"+s); try{Thread.sleep(DELAY);}catch(Exception e){}
      if (FAILS.get()>0){ FAILS.decrementAndGet(); return new Task<>(null, new RuntimeException("模拟翻译失败")); }
      if (s.startsWith("日本のアイドル文化は時代とともに変化している")) return new Task<>("日本的 偶像文化正在随着时代而变化。", null);
      return new Task<>("译文：" + s.length() + "字", null); }
    public void close(){} }; }
}

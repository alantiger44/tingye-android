package android.speech.tts;
import java.io.*; import java.util.*; import java.util.concurrent.*;
/** 假的其他引擎：按包名查 SPECS，模拟初始化、语种支持、合成耗时、停止 */
public class TextToSpeech {
  public static final int SUCCESS=0, ERROR=-1, STOPPED=-2, QUEUE_FLUSH=0, QUEUE_ADD=1;
  public static final int LANG_COUNTRY_VAR_AVAILABLE=2, LANG_COUNTRY_AVAILABLE=1, LANG_AVAILABLE=0, LANG_MISSING_DATA=-1, LANG_NOT_SUPPORTED=-2;
  public static final int ERROR_SYNTHESIS=-3, ERROR_SERVICE=-4, ERROR_OUTPUT=-5, ERROR_NETWORK=-6, ERROR_NETWORK_TIMEOUT=-7, ERROR_INVALID_REQUEST=-8, ERROR_NOT_INSTALLED_YET=-9;
  public interface OnInitListener { void onInit(int status); }
  public static class Engine { public static final String INTENT_ACTION_TTS_SERVICE="android.intent.action.TTS_SERVICE"; }
  public static class Spec { public Set<String> langs = new HashSet<>(); public long msPerChar = 2; public long base = 30; public int rate = 24000; public boolean hang; public final java.util.concurrent.atomic.AtomicInteger failInits = new java.util.concurrent.atomic.AtomicInteger(); }
  public static final Map<String, Spec> SPECS = new ConcurrentHashMap<>();
  public static final List<String> CALLS = Collections.synchronizedList(new ArrayList<>());   // 记录合成过的文字（测试用）
  public static final List<android.os.Bundle> PARAMS = Collections.synchronizedList(new ArrayList<>());
  public static final List<String> EVENTS = Collections.synchronizedList(new ArrayList<>());
  public static volatile float LAST_RATE = 1;
  public static final java.util.concurrent.atomic.AtomicInteger CREATED = new java.util.concurrent.atomic.AtomicInteger();
  final String pkg; final Spec spec; UtteranceProgressListener l; volatile boolean stop; float rate=1;
  public TextToSpeech(android.content.Context c, OnInitListener li, String engine){ pkg=engine; spec=SPECS.get(engine); CREATED.incrementAndGet();
    // 模拟小米等手机：后台连别的 App 的引擎偶尔会被拒绝（failInits 次）
    final boolean refuse = spec != null && spec.failInits.getAndUpdate(n -> n > 0 ? n - 1 : 0) > 0;
    new Thread(() -> { try{Thread.sleep(10);}catch(Exception e){} li.onInit(spec==null||refuse?ERROR:SUCCESS); }).start(); }
  public void setOnUtteranceProgressListener(UtteranceProgressListener l){ this.l=l; }
  public int isLanguageAvailable(Locale loc){ return spec!=null && spec.langs.contains(loc.getLanguage()) ? LANG_COUNTRY_AVAILABLE : LANG_NOT_SUPPORTED; }
  public int setLanguage(Locale loc){ return isLanguageAvailable(loc); }
  public int setSpeechRate(float r){ rate=r; LAST_RATE=r; return SUCCESS; } public int setPitch(float p){ return SUCCESS; }
  public int synthesizeToFile(CharSequence text, android.os.Bundle params, File f, String id){
    stop=false; CALLS.add(pkg+"|"+text); PARAMS.add(params); EVENTS.add("submit:"+text);
    new Thread(() -> {
      long dur = spec.base + spec.msPerChar*text.length(); long end = System.currentTimeMillis()+ (spec.hang? 600000: dur);
      while (System.currentTimeMillis()<end) { if (stop) { l.onStop(id, true); return; } try{Thread.sleep(5);}catch(Exception e){} }
      try (DataOutputStream o = new DataOutputStream(new FileOutputStream(f))) {
        int n = text.length()*200; int dl=n*2; java.nio.ByteBuffer b=java.nio.ByteBuffer.allocate(44+dl).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        b.put("RIFF".getBytes()).putInt(36+dl).put("WAVE".getBytes()).put("fmt ".getBytes()).putInt(16).putShort((short)1).putShort((short)1).putInt(spec.rate).putInt(spec.rate*2).putShort((short)2).putShort((short)16).put("data".getBytes()).putInt(dl);
        for (int i=0;i<n;i++) b.putShort((short)(1000*Math.sin(i/10.0)));
        o.write(b.array());
      } catch (IOException e) { l.onError(id, ERROR_OUTPUT); return; }
      l.onDone(id);
    }).start();
    return SUCCESS;
  }
  public int stop(){ stop=true; return SUCCESS; } public void shutdown(){ stop=true; }
}

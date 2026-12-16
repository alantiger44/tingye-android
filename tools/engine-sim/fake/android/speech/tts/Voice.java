package android.speech.tts;
public class Voice { public static final int QUALITY_NORMAL=300, LATENCY_NORMAL=300; public final String name; public final java.util.Locale locale;
  public Voice(String n, java.util.Locale l, int q, int lat, boolean net, java.util.Set<String> f){name=n;locale=l;} }

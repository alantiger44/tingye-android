package android.speech.tts;
import java.util.*;
public abstract class TextToSpeechService extends android.content.Context {
  public void onCreate(){} public void onDestroy(){}
  protected abstract int onIsLanguageAvailable(String l, String c, String v);
  protected abstract String[] onGetLanguage();
  protected abstract int onLoadLanguage(String l, String c, String v);
  protected abstract void onStop();
  protected abstract void onSynthesizeText(SynthesisRequest r, SynthesisCallback cb);
  public List<Voice> onGetVoices(){ return null; }
  public String onGetDefaultVoiceNameFor(String l, String c, String v){ return null; }
  public int onIsValidVoiceName(String n){ return -1; }
  public int onLoadVoice(String n){ return -1; }
}

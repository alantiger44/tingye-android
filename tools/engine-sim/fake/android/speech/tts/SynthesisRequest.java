package android.speech.tts;
public final class SynthesisRequest {
  final CharSequence t; final String lang, country; final int uid; final android.os.Bundle p; int rate=100, pitch=100;
  public SynthesisRequest(CharSequence t, String lang, String country, int uid, android.os.Bundle p){this.t=t;this.lang=lang;this.country=country;this.uid=uid;this.p=p;}
  public CharSequence getCharSequenceText(){return t;} public String getLanguage(){return lang;} public String getCountry(){return country;} public String getVariant(){return "";}
  public int getCallerUid(){return uid;} public android.os.Bundle getParams(){return p;} public int getSpeechRate(){return rate;} public int getPitch(){return pitch;} public String getVoiceName(){return null;}
  public void setRate(int r){rate=r;}
}

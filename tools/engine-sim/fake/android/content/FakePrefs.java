package android.content;
import java.util.*;
public class FakePrefs implements SharedPreferences {
  public static volatile boolean failCommit;
  public final Map<String,Object> m = new HashMap<>();
  synchronized Object g(String k){ return m.get(k); }
  public String getString(String k, String d){ Object v=g(k); return v==null?d:(String)v; }
  public boolean getBoolean(String k, boolean d){ Object v=g(k); return v==null?d:(Boolean)v; }
  public int getInt(String k, int d){ Object v=g(k); return v==null?d:(Integer)v; }
  public long getLong(String k, long d){ Object v=g(k); return v==null?d:(Long)v; }
  public float getFloat(String k, float d){ Object v=g(k); return v==null?d:(Float)v; }
  public synchronized boolean contains(String k){ return m.containsKey(k); }
  public Editor edit(){ Map<String,Object> pend = new HashMap<>(); Set<String> rm = new HashSet<>(); FakePrefs self=this; return new Editor(){
    public Editor putString(String k,String v){pend.put(k,v);return this;} public Editor putBoolean(String k,boolean v){pend.put(k,v);return this;}
    public Editor putInt(String k,int v){pend.put(k,v);return this;} public Editor putLong(String k,long v){pend.put(k,v);return this;}
    public Editor putFloat(String k,float v){pend.put(k,v);return this;} public Editor remove(String k){rm.add(k);return this;}
    public void apply(){ synchronized(self){ for(String k:rm) m.remove(k); m.putAll(pend);} } public boolean commit(){ if(failCommit) return false; apply();return true;} }; }
}

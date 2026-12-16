package android.content;
import java.io.File; import java.util.*;
public class Context {
  public static final int MODE_PRIVATE = 0;
  public static final Map<String, SharedPreferences> P = new HashMap<>();
  public SharedPreferences getSharedPreferences(String n, int m) { synchronized (P) { return P.computeIfAbsent(n, k -> new FakePrefs()); } }
  public Context getApplicationContext() { return this; }
  public String getPackageName() { return "app.tingye"; }
  public File getCacheDir() { File f = new File("/tmp/simcache"); f.mkdirs(); return f; }
  public File getFilesDir() { File f = new File("/tmp/simfiles"); f.mkdirs(); return f; }
  public android.content.pm.PackageManager getPackageManager() { return android.content.pm.PackageManager.I; }
}

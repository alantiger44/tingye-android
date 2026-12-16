package android.content.pm;
import java.util.*;
public class PackageManager {
  public static final PackageManager I = new PackageManager();
  public static final Map<Integer,String> UIDS = new HashMap<>();
  public static final Map<String,String> LABELS = new LinkedHashMap<>();   // installed packages → label
  public static final List<String> ENGINES = new ArrayList<>();             // packages that provide TTS
  public static class NameNotFoundException extends Exception {}
  public String[] getPackagesForUid(int uid){ String p=UIDS.get(uid); return p==null?null:new String[]{p}; }
  public ApplicationInfo getApplicationInfo(String p, int f) throws NameNotFoundException { if(!LABELS.containsKey(p)) throw new NameNotFoundException(); ApplicationInfo a=new ApplicationInfo(); a.packageName=p; return a; }
  public CharSequence getApplicationLabel(ApplicationInfo a){ return LABELS.get(a.packageName); }
  public PackageInfo getPackageInfo(String p, int f) throws NameNotFoundException { if(!LABELS.containsKey(p)) throw new NameNotFoundException(); PackageInfo i=new PackageInfo(); i.versionName="9.9"; return i; }
  public List<ResolveInfo> queryIntentServices(android.content.Intent i, int f){ List<ResolveInfo> l=new ArrayList<>(); for(String p:ENGINES){ ResolveInfo r=new ResolveInfo(); r.serviceInfo=new ServiceInfo(); r.serviceInfo.packageName=p; l.add(r);} return l; }
}

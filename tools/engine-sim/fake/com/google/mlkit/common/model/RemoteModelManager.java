package com.google.mlkit.common.model;
import com.google.android.gms.tasks.Task; import java.util.*; import com.google.mlkit.nl.translate.TranslateRemoteModel;
public class RemoteModelManager {
  public static final Set<String> HAVE = Collections.synchronizedSet(new HashSet<>());
  static final RemoteModelManager I = new RemoteModelManager();
  public static RemoteModelManager getInstance(){ return I; }
  @SuppressWarnings("unchecked") public <T extends RemoteModel> Task<Set<T>> getDownloadedModels(Class<T> c){ Set<T> s=new HashSet<>(); synchronized(HAVE){ for(String l:HAVE) s.add((T) new TranslateRemoteModel(l)); } return new Task<>(s,null); }
  public Task<Void> download(RemoteModel m, DownloadConditions c){ HAVE.add(((TranslateRemoteModel)m).getLanguage()); return new Task<>(null,null); }
  public Task<Void> deleteDownloadedModel(RemoteModel m){ HAVE.remove(((TranslateRemoteModel)m).getLanguage()); return new Task<>(null,null); }
}

package com.google.android.gms.tasks;
import java.util.concurrent.*;
public final class Tasks {
  public static <T> T await(Task<T> t) throws ExecutionException, InterruptedException { if (t.e!=null) throw new ExecutionException(t.e); return t.r; }
  public static <T> T await(Task<T> t, long timeout, TimeUnit u) throws ExecutionException, InterruptedException, TimeoutException { return await(t); }
}

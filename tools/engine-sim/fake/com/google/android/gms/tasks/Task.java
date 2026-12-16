package com.google.android.gms.tasks;
public class Task<T> { public final T r; public final Exception e; public Task(T r, Exception e){this.r=r;this.e=e;}
  public boolean isComplete(){return true;} public boolean isSuccessful(){return e==null;} public T getResult(){return r;} public Exception getException(){return e;} }

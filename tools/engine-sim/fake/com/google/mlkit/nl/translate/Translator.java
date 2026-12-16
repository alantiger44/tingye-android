package com.google.mlkit.nl.translate;
import com.google.android.gms.tasks.Task;
public interface Translator extends java.io.Closeable { Task<String> translate(String s); void close(); }

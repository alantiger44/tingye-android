package android.os;
/** 模拟用：直接在当前线程执行，记录次数 */
public class Handler { public static int posts = 0; public Handler(Looper l) {} public boolean post(Runnable r) { posts++; r.run(); return true; } }

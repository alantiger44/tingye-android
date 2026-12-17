package app.tingye;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 闪退记录：听页崩溃时把出错位置（异常类型、简短说明、调用位置）记到本机文件，导出诊断包时一起带上。
 * 只记代码位置，不记书的正文；说明文字最多 160 个字。最多保留最近 5 次，约 20 KB。
 */
final class Crash {
    private static volatile boolean installed;
    private static File file;

    private Crash() {}

    static synchronized void install(Context ctx) {
        if (installed) return;
        installed = true;
        Context c = ctx.getApplicationContext() == null ? ctx : ctx.getApplicationContext();
        file = new File(c.getFilesDir(), "crash.log");
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            try {
                write(t, e);
            } catch (Throwable ignored) {
            }
            if (prev != null) prev.uncaughtException(t, e);
        });
    }

    static String format(Thread t, Throwable e) {
        StringBuilder b = new StringBuilder();
        b.append("== ").append(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(new Date()))
                .append(" · 线程 ").append(t == null ? "?" : t.getName()).append('\n');
        int depth = 0;
        for (Throwable x = e; x != null && depth < 3; x = x.getCause(), depth++) {
            String m = x.getMessage() == null ? "" : x.getMessage().replaceAll("\\s+", " ");
            if (m.length() > 160) m = m.substring(0, 160) + "…";
            b.append(depth == 0 ? "" : "原因：").append(x.getClass().getName()).append(m.isEmpty() ? "" : "：" + m).append('\n');
            StackTraceElement[] st = x.getStackTrace();
            for (int i = 0; i < Math.min(st.length, depth == 0 ? 18 : 8); i++) b.append("  at ").append(st[i]).append('\n');
        }
        return b.toString();
    }

    private static synchronized void write(Thread t, Throwable e) throws IOException {
        if (file == null) return;
        String old = file.exists() ? new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8) : "";
        String[] parts = old.split("(?m)^(?===)");
        StringBuilder keep = new StringBuilder();
        for (int i = Math.max(0, parts.length - 4); i < parts.length; i++) keep.append(parts[i]);
        keep.append(format(t, e));
        try (FileOutputStream o = new FileOutputStream(file)) {
            o.write(keep.toString().getBytes(StandardCharsets.UTF_8));
        }
    }

    static String read(Context c) {
        File f = new File(c.getFilesDir(), "crash.log");
        if (!f.exists()) return "没有闪退记录";
        try {
            return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).trim();
        } catch (IOException e) {
            return "闪退记录读取失败";
        }
    }

    static void clear(Context c) {
        //noinspection ResultOfMethodCallIgnored
        new File(c.getFilesDir(), "crash.log").delete();
    }
}

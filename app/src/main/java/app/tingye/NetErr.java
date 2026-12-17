package app.tingye;

import java.util.Locale;

/** 网络错误分类（Fish、DeepL 共用） */
final class NetErr {
    private NetErr() {}

    /**
     * 连接半路被断开这类一般重试就好的错误：换网络、VPN 重连、系统省电断开后台连接、复用了已经失效的旧连接。
     * 不含超时、找不到服务器，也不含服务器明确返回的错误（那些重试也没用）。
     */
    static boolean transientNet(Throwable e) {
        if (e == null || e instanceof java.net.SocketTimeoutException || e instanceof java.net.UnknownHostException) return false;
        String m = String.valueOf(e.getMessage()).toLowerCase(Locale.ROOT);
        return e instanceof java.net.SocketException || e instanceof java.io.EOFException
                || m.contains("connection abort") || m.contains("connection reset") || m.contains("broken pipe")
                || m.contains("unexpected end of stream") || m.contains("stream was reset");
    }
}

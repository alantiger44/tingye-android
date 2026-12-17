package android.text;
/** 模拟用：只为让引用它的代码能编译（云端连接测试用不到） */
public final class Html { public static final int FROM_HTML_MODE_LEGACY = 0; public static CharSequence fromHtml(String s, int f) { return s.replaceAll("<[^>]*>", ""); } }

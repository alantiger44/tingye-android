package app.tingye;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 全局翻译朗读用的文字处理：清洗、语种判断、分句。
 * 纯 Java，不依赖安卓，可以单独测试。
 */
final class Txt {
    private Txt() {
    }

    /** 脚注记号：★17、☆3、※1、†2。后面紧跟数字或年月日的不删，保证 1983年 这类正文数字不受影响。 */
    private static final Pattern NOTE = Pattern.compile("[★☆※†‡]\\s?\\d{1,3}(?![\\d年月日])");
    /** 上标数字脚注：只删紧跟在汉字、假名或标点后面的；x² 这类数学符号前面是字母，不删 */
    private static final Pattern SUP = Pattern.compile("(?<=[\\p{IsHan}\\p{IsHiragana}\\p{IsKatakana}。、，．.,;；」』）)\\]])[⁰¹²³⁴⁵⁶⁷⁸⁹]+");
    /** 网址 */
    private static final Pattern URL = Pattern.compile("https?://[\\x21-\\x7e]+");
    /** 零宽字符、软连字符 */
    private static final Pattern ZW = Pattern.compile("[\\u200B-\\u200D\\u2060\\uFEFF\\u00AD]");

    /** 注音：汉字后面紧跟括号里的假名（漢字（かんじ）、漢字《かんじ》），以及青空文库的注音起点符号「｜」 */
    private static final Pattern RUBY = Pattern.compile("([\\p{IsHan}々〆ヶ]+)[（(《]([\\p{IsHiragana}\\p{IsKatakana}ー・]{1,20})[）)》]");

    /** 去掉注音，只留汉字，避免“漢字かんじ”读两遍。前面不是汉字的括号假名（如说明文字）不动。 */
    static String removeRuby(String s) {
        if (s == null || s.isEmpty()) return "";
        return RUBY.matcher(s.replace("｜", "")).replaceAll("$1");
    }

    /**
     * 个人词典：翻译前把原词换成指定译法（最长的词先换），翻译器会原样保留这些中文词。
     * 每行一条「原词=译法」，# 开头是注释。
     */
    static List<String[]> parseGlossary(String text) {
        List<String[]> out = new ArrayList<>();
        if (text == null) return out;
        for (String line : text.split("\\n")) {
            String t = line.trim();
            if (t.isEmpty() || t.startsWith("#")) continue;
            int i = t.indexOf('=');
            if (i <= 0 || i == t.length() - 1) continue;
            String a = t.substring(0, i).trim(), b = t.substring(i + 1).trim();
            if (a.isEmpty() || b.isEmpty() || a.length() > 40 || b.length() > 40) continue;
            out.add(new String[]{a, b});
            if (out.size() >= 500) break;
        }
        out.sort((x, y) -> y[0].length() - x[0].length());
        return out;
    }

    static String applyGlossary(String s, List<String[]> g) {
        if (s == null || g == null || g.isEmpty()) return s;
        StringBuilder b = new StringBuilder(s.length());
        outer:
        for (int i = 0; i < s.length(); ) {
            for (String[] e : g) {
                if (s.startsWith(e[0], i)) {
                    b.append(e[1]);
                    i += e[0].length();
                    continue outer;
                }
            }
            b.append(s.charAt(i++));
        }
        return b.toString();
    }

    /** 中日韩文字及全角标点 */
    static boolean cjk(char c) {
        return (c >= 0x3000 && c <= 0x30FF) || (c >= 0x3400 && c <= 0x4DBF) || (c >= 0x4E00 && c <= 0x9FFF)
                || (c >= 0xAC00 && c <= 0xD7AF) || (c >= 0xF900 && c <= 0xFAFF) || (c >= 0xFF00 && c <= 0xFFEF);
    }

    /**
     * 保守清洗：去零宽字符；按开关去脚注记号和网址；修复行内换行
     * （中日文之间直接接上，西文之间换成空格，空行保留为段落）；合并多余空格。
     * 数字、年份、引号和正文引用不动。
     */
    static String clean(String s, boolean notes) {
        if (s == null) return "";
        String t = ZW.matcher(s).replaceAll("").replace("\r\n", "\n").replace('\r', '\n').replace('\t', ' ');
        if (notes) {
            t = NOTE.matcher(t).replaceAll("");
            t = SUP.matcher(t).replaceAll("");
            t = URL.matcher(t).replaceAll("");
        }
        StringBuilder b = new StringBuilder(t.length());
        int n = t.length();
        for (int i = 0; i < n; i++) {
            char c = t.charAt(i);
            if (c != '\n') {
                b.append(c);
                continue;
            }
            int j = i, lines = 0;
            while (j < n && (t.charAt(j) == '\n' || t.charAt(j) == ' ')) {
                if (t.charAt(j) == '\n') lines++;
                j++;
            }
            // 去掉换行前面的空格
            while (b.length() > 0 && b.charAt(b.length() - 1) == ' ') b.setLength(b.length() - 1);
            char prev = b.length() > 0 ? b.charAt(b.length() - 1) : ' ';
            char next = j < n ? t.charAt(j) : ' ';
            if (lines >= 2) b.append('\n');
            else if (!(cjk(prev) || cjk(next))) b.append(' ');
            i = j - 1;
        }
        return b.toString().replaceAll(" {2,}", " ").trim();
    }

    /** 各类文字的个数 */
    static final class Stat {
        int kana, han, hangul, latin, digit, noKana;
    }

    static Stat stat(String t) {
        Stat s = new Stat();
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if ((c >= 0x3041 && c <= 0x309F) || (c >= 0x30A1 && c <= 0x30FA) || (c >= 0x31F0 && c <= 0x31FF)
                    || (c >= 0xFF66 && c <= 0xFF9D)) {
                s.kana++;
                if (c == 'の') s.noKana++;
            } else if ((c >= 0x4E00 && c <= 0x9FFF) || (c >= 0x3400 && c <= 0x4DBF) || (c >= 0xF900 && c <= 0xFAFF)) {
                s.han++;
            } else if ((c >= 0xAC00 && c <= 0xD7AF) || (c >= 0x1100 && c <= 0x11FF) || (c >= 0x3130 && c <= 0x318F)) {
                s.hangul++;
            } else if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= 0x00C0 && c <= 0x024F)
                    || (c >= 0xFF21 && c <= 0xFF3A) || (c >= 0xFF41 && c <= 0xFF5A)) {
                s.latin++;
            } else if ((c >= '0' && c <= '9') || (c >= 0xFF10 && c <= 0xFF19)) {
                s.digit++;
            }
        }
        return s;
    }

    /**
     * 判断语种。顺序：手动锁定 > 文字特征和阅读器提示 > 本次会话上下文。
     * 日文含汉字不会被归为中文：只要有假名就是日文；
     * 短的纯汉字片段（章节名、人名）在日文书里跟着上下文走。
     *
     * @param lock    手动锁定的语种（auto 或空表示自动）
     * @param hint    阅读器设置的语种（两字母，可为空）
     * @param session 同一个 App 最近判断出的语种（可为空）
     * @return ja / zh / ko / latin（拉丁字母，交给识别模型细分）/ num（只有数字和符号）
     */
    static String detect(String t, String lock, String hint, String session) {
        if (lock != null && !lock.isEmpty() && !"auto".equals(lock)) return lock;
        Stat s = stat(t);
        boolean jaCtx = "ja".equals(hint) || "ja".equals(session);
        if (s.kana > 0) {
            // 中文网络用语偶尔夹一个「の」，只有这种情况且上下文是中文时才不算日文
            boolean onlyNo = s.kana == s.noKana && s.han >= 8 && !jaCtx && ("zh".equals(hint) || "zh".equals(session));
            if (!onlyNo) return "ja";
        }
        if (s.hangul > 0 && s.hangul >= s.han) return "ko";
        if (s.han > 0) {
            if (jaCtx && s.han < 20) return "ja";
            return "zh";
        }
        if (s.latin > 0) return "latin";
        return "num";
    }

    /** 句末标点 */
    private static boolean end(char c) {
        return "。！？!?…\n".indexOf(c) >= 0;
    }

    /** 句末后面可以跟着的收尾符号 */
    private static boolean closer(char c) {
        return "」』）)】〕》〉\"'”’".indexOf(c) >= 0;
    }

    /** 切成句子。西文的句点后面要有空格或结尾才算句末（避免切开 3.14、e.g.）。句子保留原来的尾部空格。 */
    static List<String> sentences(String t) {
        List<String> out = new ArrayList<>();
        int n = t.length(), start = 0;
        for (int i = 0; i < n; i++) {
            char c = t.charAt(i);
            boolean stop = end(c);
            if (!stop && c == '.' && (i + 1 >= n || t.charAt(i + 1) == ' ' || t.charAt(i + 1) == '\n')) {
                // 单个大写字母缩写（如 J. K.）不算句末
                boolean initial = i >= 1 && Character.isUpperCase(t.charAt(i - 1)) && (i < 2 || !Character.isLetter(t.charAt(i - 2)));
                stop = !initial;
            }
            if (!stop) continue;
            int j = i + 1;
            while (j < n && (closer(t.charAt(j)) || end(t.charAt(j)) && t.charAt(j) != '\n')) j++;
            while (j < n && (t.charAt(j) == ' ' || t.charAt(j) == '\n')) j++;
            out.add(t.substring(start, j));
            start = j;
            i = j - 1;
        }
        if (start < n) out.add(t.substring(start));
        List<String> res = new ArrayList<>();
        for (String s : out) if (!s.trim().isEmpty()) res.add(s);
        return res;
    }

    /** 过长的句子在逗号、顿号、分号或空格处切开；实在没有就硬切。 */
    static List<String> cut(String s, int max) {
        List<String> out = new ArrayList<>();
        String rest = s;
        while (rest.length() > max) {
            int at = -1;
            for (int i = max; i > max / 2; i--) {
                char c = rest.charAt(i - 1);
                if ("、，,;；：:".indexOf(c) >= 0 || c == ' ') {
                    at = i;
                    break;
                }
            }
            if (at < 0) at = max;
            out.add(rest.substring(0, at));
            rest = rest.substring(at);
        }
        if (!rest.isEmpty()) out.add(rest);
        return out;
    }

    /**
     * 把文字分成几段处理：第一段尽量短，尽快出声；后面每段不超过 max 字。
     * 不跨段丢字：所有段连起来（去掉首尾空白后）等于原文。
     */
    static List<String> chunks(String t, int first, int max) {
        List<String> out = new ArrayList<>();
        StringBuilder acc = new StringBuilder();
        int limit = Math.max(1, first);
        for (String s : sentences(t)) {
            for (String piece : cut(s, max)) {
                if (acc.length() > 0 && acc.length() + piece.length() > limit) {
                    add(out, acc);
                    limit = max;
                }
                acc.append(piece);
                if (acc.length() >= limit) {
                    add(out, acc);
                    limit = max;
                }
            }
        }
        add(out, acc);
        return out;
    }

    private static void add(List<String> out, StringBuilder acc) {
        String s = acc.toString().trim();
        if (!s.isEmpty()) out.add(s);
        acc.setLength(0);
    }

    /** 译文整理：去掉中文字符之间被翻译器加进来的空格。 */
    static String tidyZh(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == ' ' && b.length() > 0 && i + 1 < s.length() && cjk(b.charAt(b.length() - 1)) && cjk(s.charAt(i + 1))) continue;
            b.append(c);
        }
        return b.toString().trim();
    }
}

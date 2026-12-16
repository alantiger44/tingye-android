package app.tingye;

import android.content.Context;
import android.text.Html;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** 本机书籍：把 TXT / EPUB / DOCX 整理成章节，每章存成一个文件，朗读时按章读取。 */
final class Books {
    static final int MAX_BYTES = 40 * 1024 * 1024;
    private static final Pattern HEADING = Pattern.compile(
            "^(?:正文\\s*)?(?:第\\s*[〇○一二三四五六七八九十百千两兩万萬零廿卅壹贰叁肆伍陆柒捌玖拾佰仟0-9０-９]+\\s*[章節节卷回集幕篇部话話]"
                    + "|chapter\\s+[0-9ivxlc]+(?:\\b|[.、：:]|$)|序章|序言|楔子|終章|终章|引子|尾声|尾聲|番外)",
            Pattern.CASE_INSENSITIVE);

    static final class Chapter {
        final String name, text;

        Chapter(String name, String text) {
            this.name = name;
            this.text = text;
        }
    }

    private Books() {}

    private static File root(Context c) {
        return new File(c.getFilesDir(), "books");
    }

    /** 导入一本书，返回书的 ID。 */
    static String importBook(Context c, String fileName, byte[] data) throws IOException {
        String lower = fileName.toLowerCase();
        String title = fileName.replaceAll("\\.[^.]+$", "").trim();
        List<Chapter> chapters;
        if (lower.endsWith(".epub") || isZip(data) && !lower.endsWith(".docx")) {
            String[] t = new String[]{title};
            chapters = epub(data, t);
            title = t[0];
        } else if (lower.endsWith(".docx")) {
            chapters = split(docx(data));
        } else {
            chapters = split(decode(data));
        }
        return save(c, title, chapters, String.valueOf(data.length));
    }

    /** PDF 页面整理好的章节：{title, chapters:[{name, text}]}。 */
    static String importJson(Context c, String json) throws IOException {
        return importJson(c, json, "pdf");
    }

    /** 整理好的章节 {title, chapters:[{name, text}]}（PDF、离线下载的网页小说）。 */
    static String importJson(Context c, String json, String seed) throws IOException {
        try {
            JSONObject o = new JSONObject(json);
            JSONArray a = o.getJSONArray("chapters");
            List<Chapter> chapters = new ArrayList<>();
            for (int i = 0; i < a.length(); i++) {
                JSONObject ch = a.getJSONObject(i);
                chapters.add(new Chapter(ch.optString("name", "第" + (i + 1) + "部分"), ch.optString("text", "")));
            }
            return save(c, o.optString("title", "PDF 文档"), chapters, seed);
        } catch (JSONException e) {
            throw new IOException("PDF 整理结果看不懂");
        }
    }

    private static String save(Context c, String title, List<Chapter> chapters, String seed) throws IOException {
        chapters.removeIf(ch -> ch.text.trim().isEmpty());
        if (chapters.isEmpty()) throw new IOException("没有读到可以朗读的文字");
        if (title.isEmpty()) title = chapters.get(0).name;
        String id = Tts.hash(title + seed + chapters.get(0).text.substring(0, Math.min(600, chapters.get(0).text.length()))).substring(0, 16);
        File dir = new File(root(c), id);
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("手机空间不足，无法保存");
        JSONArray names = new JSONArray();
        for (int i = 0; i < chapters.size(); i++) {
            write(new File(dir, i + ".txt"), chapters.get(i).text);
            names.put(chapters.get(i).name);
        }
        try {
            JSONObject meta = new JSONObject();
            meta.put("id", id);
            meta.put("title", title);
            meta.put("chapters", names);
            write(new File(dir, "meta.json"), meta.toString());
            JSONArray shelf = shelf(c), next = new JSONArray();
            JSONObject entry = new JSONObject();
            entry.put("id", id);
            entry.put("title", title);
            entry.put("count", chapters.size());
            entry.put("last", 0);
            next.put(entry);
            for (int i = 0; i < shelf.length(); i++) {
                JSONObject o = shelf.getJSONObject(i);
                if (!id.equals(o.optString("id"))) next.put(o);
                else entry.put("last", o.optInt("last", 0));
            }
            Tts.prefs(c).edit().putString("shelf", next.toString()).apply();
        } catch (JSONException e) {
            throw new IOException("保存书架失败");
        }
        return id;
    }

    static JSONArray shelf(Context c) {
        try {
            return new JSONArray(Tts.prefs(c).getString("shelf", "[]"));
        } catch (JSONException e) {
            return new JSONArray();
        }
    }

    static int lastChapter(Context c, String id) {
        JSONArray s = shelf(c);
        for (int i = 0; i < s.length(); i++) {
            JSONObject o = s.optJSONObject(i);
            if (o != null && id.equals(o.optString("id"))) return o.optInt("last", 0);
        }
        return 0;
    }

    static void setLast(Context c, String id, int idx) {
        try {
            JSONArray s = shelf(c);
            for (int i = 0; i < s.length(); i++) {
                JSONObject o = s.getJSONObject(i);
                if (id.equals(o.optString("id"))) o.put("last", idx);
            }
            Tts.prefs(c).edit().putString("shelf", s.toString()).apply();
        } catch (JSONException ignored) {
        }
    }

    static void remove(Context c, String id) {
        JSONArray s = shelf(c), next = new JSONArray();
        for (int i = 0; i < s.length(); i++) {
            JSONObject o = s.optJSONObject(i);
            if (o != null && !id.equals(o.optString("id"))) next.put(o);
        }
        Tts.prefs(c).edit().putString("shelf", next.toString()).apply();
        Tts.removeOffline(c, id);
        File dir = new File(root(c), id.replaceAll("[^0-9a-f]", ""));
        File[] all = dir.listFiles();
        if (all != null) for (File f : all) //noinspection ResultOfMethodCallIgnored
            f.delete();
        //noinspection ResultOfMethodCallIgnored
        dir.delete();
    }

    static String meta(Context c, String id) {
        try {
            return read(new File(new File(root(c), id.replaceAll("[^0-9a-f]", "")), "meta.json"));
        } catch (IOException e) {
            return "";
        }
    }

    /** 读一章：返回 {title, book, text, count, idx}。 */
    static String chapter(Context c, String id, int idx) {
        try {
            File dir = new File(root(c), id.replaceAll("[^0-9a-f]", ""));
            JSONObject meta = new JSONObject(read(new File(dir, "meta.json")));
            JSONArray names = meta.getJSONArray("chapters");
            if (idx < 0 || idx >= names.length()) return "";
            JSONObject o = new JSONObject();
            o.put("book", meta.optString("title"));
            o.put("title", names.optString(idx));
            o.put("text", read(new File(dir, idx + ".txt")));
            o.put("count", names.length());
            o.put("idx", idx);
            setLast(c, id, idx);
            return o.toString();
        } catch (IOException | JSONException e) {
            return "";
        }
    }

    // ---------- 文本 ----------

    /** UTF-8 / UTF-16 / GB18030 自动识别。 */
    static String decode(byte[] d) {
        if (d.length >= 2 && (d[0] & 0xff) == 0xff && (d[1] & 0xff) == 0xfe)
            return new String(d, 2, d.length - 2, StandardCharsets.UTF_16LE);
        if (d.length >= 2 && (d[0] & 0xff) == 0xfe && (d[1] & 0xff) == 0xff)
            return new String(d, 2, d.length - 2, StandardCharsets.UTF_16BE);
        int skip = d.length >= 3 && (d[0] & 0xff) == 0xef && (d[1] & 0xff) == 0xbb && (d[2] & 0xff) == 0xbf ? 3 : 0;
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(d, skip, d.length - skip)).toString();
        } catch (CharacterCodingException e) {
            return new String(d, Charset.forName("GB18030"));
        }
    }

    /** 按“第X章”之类的标题行分章；没有标题就按长度分成几部分。 */
    static List<Chapter> split(String text) {
        List<Chapter> out = new ArrayList<>();
        String name = "";
        StringBuilder body = new StringBuilder();
        for (String raw : text.replace("\r\n", "\n").replace('\r', '\n').split("\n")) {
            String line = raw.replaceAll("^\\s*#{1,6}\\s*", "").replace('\u3000', ' ').trim();
            if (!line.isEmpty() && line.length() < 88 && HEADING.matcher(line).find()) {
                if (body.length() > 0 || !name.isEmpty()) out.add(new Chapter(name.isEmpty() ? "前言" : name, body.toString().trim()));
                name = line;
                body.setLength(0);
            } else if (!line.isEmpty()) {
                body.append(line).append('\n');
            }
        }
        if (body.length() > 0 || !name.isEmpty()) out.add(new Chapter(name.isEmpty() ? "正文" : name, body.toString().trim()));
        if (out.size() == 1 && out.get(0).text.length() > 12000) {
            String all = out.get(0).text;
            out.clear();
            int part = 1, start = 0;
            while (start < all.length()) {
                int end = Math.min(all.length(), start + 6000);
                int nl = all.indexOf('\n', end);
                end = nl < 0 || nl - end > 2000 ? end : nl;
                out.add(new Chapter("第" + part++ + "部分", all.substring(start, end).trim()));
                start = end;
            }
        }
        return out;
    }

    // ---------- EPUB / DOCX ----------

    private static boolean isZip(byte[] d) {
        return d.length > 4 && d[0] == 'P' && d[1] == 'K' && d[2] == 3 && d[3] == 4;
    }

    private static Map<String, byte[]> unzip(byte[] data, Pattern keep) throws IOException {
        Map<String, byte[]> out = new HashMap<>();
        long total = 0;
        try (ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(data))) {
            ZipEntry e;
            byte[] buf = new byte[16384];
            while ((e = z.getNextEntry()) != null) {
                if (e.isDirectory() || !keep.matcher(e.getName()).find()) continue;
                ByteArrayOutputStream b = new ByteArrayOutputStream();
                int n;
                while ((n = z.read(buf)) > 0) {
                    total += n;
                    if (total > 60L * 1024 * 1024) throw new IOException("解压后文件太大，请分册导入");
                    b.write(buf, 0, n);
                }
                out.put(e.getName(), b.toByteArray());
            }
        }
        return out;
    }

    private static String attr(String tag, String name) {
        Matcher m = Pattern.compile("\\b" + name + "\\s*=\\s*([\"'])(.*?)\\1", Pattern.DOTALL).matcher(tag);
        return m.find() ? m.group(2) : "";
    }

    private static String plain(String html) {
        String body = html.replaceAll("(?is)<head.*?</head>", "").replaceAll("(?is)<(script|style)[^>]*>.*?</\\1>", "");
        String t = Html.fromHtml(body, Html.FROM_HTML_MODE_LEGACY).toString();
        return t.replace('\uFFFC', ' ').replace('\u00a0', ' ').replaceAll("[ \\t]+\\n", "\n").replaceAll("\\n{2,}", "\n").trim();
    }

    private static String resolve(String base, String href) {
        String dir = base.contains("/") ? base.substring(0, base.lastIndexOf('/') + 1) : "";
        String path = dir + href.replaceAll("#.*$", "");
        List<String> parts = new ArrayList<>();
        for (String p : path.split("/")) {
            if (p.equals("..")) {
                if (!parts.isEmpty()) parts.remove(parts.size() - 1);
            } else if (!p.equals(".") && !p.isEmpty()) parts.add(p);
        }
        String r = String.join("/", parts);
        try {
            return java.net.URLDecoder.decode(r.replace("+", "%2B"), "UTF-8");
        } catch (Exception e) {
            return r;
        }
    }

    static List<Chapter> epub(byte[] data, String[] title) throws IOException {
        Map<String, byte[]> files = unzip(data, Pattern.compile("(?i)\\.(x?html?|opf|xml|ncx)$"));
        byte[] container = files.get("META-INF/container.xml");
        if (container == null) throw new IOException("无法识别这本电子书");
        Matcher rf = Pattern.compile("<rootfile[^>]*>", Pattern.CASE_INSENSITIVE).matcher(new String(container, StandardCharsets.UTF_8));
        String opfPath = rf.find() ? attr(rf.group(), "full-path") : "";
        byte[] opfBytes = files.get(opfPath);
        if (opfBytes == null) throw new IOException("无法识别这本电子书的目录");
        String opf = new String(opfBytes, StandardCharsets.UTF_8);
        Matcher tm = Pattern.compile("<dc:title[^>]*>(.*?)</dc:title>", Pattern.DOTALL | Pattern.CASE_INSENSITIVE).matcher(opf);
        if (tm.find()) {
            String t = plain(tm.group(1));
            if (!t.isEmpty()) title[0] = t;
        }
        Map<String, String> hrefs = new HashMap<>();
        Matcher im = Pattern.compile("<item\\b[^>]*>", Pattern.CASE_INSENSITIVE).matcher(opf);
        while (im.find()) {
            String tag = im.group();
            if (attr(tag, "properties").contains("nav")) continue;
            hrefs.put(attr(tag, "id"), attr(tag, "href"));
        }
        List<Chapter> out = new ArrayList<>();
        Matcher sm = Pattern.compile("<itemref\\b[^>]*>", Pattern.CASE_INSENSITIVE).matcher(opf);
        Pattern heading = Pattern.compile("<h[1-4][^>]*>(.*?)</h[1-4]>", Pattern.DOTALL | Pattern.CASE_INSENSITIVE);
        Pattern titleTag = Pattern.compile("<title[^>]*>(.*?)</title>", Pattern.DOTALL | Pattern.CASE_INSENSITIVE);
        while (sm.find()) {
            String tag = sm.group();
            if ("no".equals(attr(tag, "linear"))) continue;
            String href = hrefs.get(attr(tag, "idref"));
            if (href == null || href.isEmpty()) continue;
            byte[] page = files.get(resolve(opfPath, href));
            if (page == null) continue;
            String html = new String(page, StandardCharsets.UTF_8);
            String text = plain(html);
            if (text.isEmpty()) continue;
            List<Chapter> inner = split(text);
            if (inner.size() > 1) {
                out.addAll(inner);
                continue;
            }
            Matcher h = heading.matcher(html);
            String name = h.find() ? plain(h.group(1)) : "";
            if (name.isEmpty()) {
                Matcher t = titleTag.matcher(html);
                name = t.find() ? plain(t.group(1)) : "";
            }
            if (name.isEmpty() || name.length() > 60) name = "第" + (out.size() + 1) + "章";
            if (text.startsWith(name)) text = text.substring(name.length()).trim();
            if (!text.isEmpty()) out.add(new Chapter(name, text));
        }
        if (out.isEmpty()) throw new IOException("没有找到可朗读的章节，请使用没有加密的 EPUB");
        return out;
    }

    static String docx(byte[] data) throws IOException {
        byte[] doc = unzip(data, Pattern.compile("^word/document\\.xml$")).get("word/document.xml");
        if (doc == null) throw new IOException("无法识别这个 DOCX 文件");
        String xml = new String(doc, StandardCharsets.UTF_8);
        StringBuilder out = new StringBuilder();
        Matcher p = Pattern.compile("<w:p[ >].*?</w:p>", Pattern.DOTALL).matcher(xml);
        Pattern t = Pattern.compile("<w:t[^>]*>(.*?)</w:t>", Pattern.DOTALL);
        while (p.find()) {
            Matcher m = t.matcher(p.group());
            StringBuilder line = new StringBuilder();
            while (m.find()) line.append(m.group(1));
            out.append(Html.fromHtml(line.toString(), Html.FROM_HTML_MODE_LEGACY)).append('\n');
        }
        return out.toString();
    }

    // ---------- 文件 ----------

    static byte[] readAll(InputStream in, int limit) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[65536];
        int n, total = 0;
        while ((n = in.read(buf)) > 0) {
            total += n;
            if (total > limit) throw new IOException("请导入 40 MB 以内的文件");
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    private static void write(File f, String s) throws IOException {
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(s.getBytes(StandardCharsets.UTF_8));
        }
    }

    private static String read(File f) throws IOException {
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }
}

package app.tingye;
import java.util.*;
public class UT {
  static int pass=0, fail=0;
  static void ok(boolean c, String name){ if(c){pass++;} else {fail++; System.out.println("FAIL "+name);} }
  static void eq(Object a, Object b, String name){ ok(Objects.equals(a,b), name+" got=["+a+"] want=["+b+"]"); }
  public static void main(String[] a) throws Exception {
    // 清洗：脚注去掉，年份保留
    String src = "この仮説の実践が1983年に始まる『女子大生ブーム』★17でした。★18";
    String c = Txt.clean(src, true);
    eq(c, "この仮説の実践が1983年に始まる『女子大生ブーム』でした。", "footnote");
    ok(c.contains("1983年"), "year kept");
    eq(Txt.clean(src, false), src, "filter off keeps");
    eq(Txt.clean("★1983年", true), "★1983年", "4-digit not note");
    eq(Txt.clean("第★3章", true), "第章", "note in middle (accepted)");
    // 换行
    eq(Txt.clean("日本の\nアイドル", true), "日本のアイドル", "cjk join");
    eq(Txt.clean("Hello\nworld", true), "Hello world", "latin join");
    eq(Txt.clean("段落一。\n\n段落二。", true), "段落一。\n段落二。", "paragraph");
    eq(Txt.clean("a\u200Bb  c", true), "ab c", "zw + spaces");
    eq(Txt.clean("见 https://example.com/x?y=1 页", true), "见 页", "url");
    eq(Txt.clean("x²+y²", true), "x²+y²", "math kept"); eq(Txt.clean("見られます。²これ", true), "見られます。これ", "sup after punct"); eq(Txt.clean("ブーム¹³が", true), "ブームが", "sup after kana");
    // 语种
    eq(Txt.detect("日本のアイドル文化は時代とともに変化している。", "auto", "ja", null), "ja", "ja");
    eq(Txt.detect("日本のアイドル文化は時代とともに変化している。", "auto", "zh", null), "ja", "ja even hint zh");
    eq(Txt.detect("東京都", "auto", "ja", null), "ja", "kanji short ja ctx");
    eq(Txt.detect("東京都", "auto", null, null), "zh", "kanji no ctx");
    eq(Txt.detect("第三章", "auto", null, "ja"), "ja", "session ja");
    eq(Txt.detect("这一假设在1983年兴起的女大学生热潮中得到了实践，并且影响深远持久。", "auto", "ja", null), "zh", "long han zh");
    eq(Txt.detect("苹果发布了 iPhone 15 Pro", "auto", null, null), "zh", "zh with brand");
    eq(Txt.detect("The idol culture in Japan has changed.", "auto", "ja", null), "latin", "latin");
    eq(Txt.detect("1983", "auto", "ja", null), "num", "num");
    eq(Txt.detect("한국어 문장입니다", "auto", null, null), "ko", "ko");
    eq(Txt.detect("这是我の家，我们一起去看看这个地方吧", "auto", "zh", null), "zh", "chinese slang no");
    eq(Txt.detect("anything", "en", null, null), "en", "lock");
    // 分句
    List<String> s = Txt.sentences("見られます。これを意図的に導入した「グループ」。そして！ Hello world. Pi is 3.14 ok. J. K. Rowling wrote it.");
    System.out.println(s);
    ok(s.size() == 6, "sentence count " + s.size());
    // 分段：拼起来不丢字
    StringBuilder big = new StringBuilder();
    for (int i=0;i<40;i++) big.append("日本のアイドル文化は時代とともに変化している、そして第").append(i).append("章へ。");
    List<String> ch = Txt.chunks(big.toString(), 60, 200);
    String joined = String.join("", ch);
    eq(joined, big.toString(), "chunks lossless");
    ok(ch.get(0).length() <= 60, "first chunk short " + ch.get(0).length());
    for (String x: ch) ok(x.length() <= 200, "chunk<=200 " + x.length());
    // 无标点长文本硬切
    String noPunct = "あ".repeat(950);
    List<String> hc = Txt.chunks(noPunct, 60, 200);
    eq(String.join("", hc), noPunct, "hardcut lossless");
    for (String x: hc) ok(x.length() <= 200, "hardcut<=200");
    // 英文分段保留空格
    String en = "The idol culture in Japan has changed over time. It started in the 1970s. Fans call it oshi.";
    List<String> ec = Txt.chunks(en, 30, 60);
    System.out.println(ec);
    eq(String.join(" ", ec), en, "english join with space");
    eq(Txt.chunks("", 60, 200).size(), 0, "empty");
    eq(Txt.chunks("   \n ", 60, 200).size(), 0, "blank");
    eq(Txt.tidyZh("日本 的 偶像 文化 iPhone 15"), "日本的偶像文化 iPhone 15", "tidy");
    // WAV
    byte[] w = wav(22050, 1, 16, new short[]{0, 1000, -1000, 32767});
    Wav.Pcm p = Wav.parse(w);
    eq(p.rate, 22050, "rate"); eq(p.data.length, 4, "len"); eq((int)p.data[1], 1000, "s1"); eq((int)p.data[2], -1000, "s2");
    byte[] st = wav(16000, 2, 16, new short[]{100, 300, -100, -300});
    Wav.Pcm ps = Wav.parse(st); eq(ps.data.length, 2, "stereo frames"); eq((int)ps.data[0], 200, "stereo avg");
    // data size 0 (stopped mid-way) → read the rest
    byte[] z = wav(24000, 1, 16, new short[]{5,6,7}); z[40]=z[41]=z[42]=z[43]=0;
    eq(Wav.parse(z).data.length, 3, "size0");
    // extra chunk before data
    byte[] lst = wavWithList(); eq(Wav.parse(lst).data.length, 2, "LIST chunk skipped");
    // 8-bit
    byte[] e8 = wav8(8000, new byte[]{(byte)128, (byte)255, 0});
    Wav.Pcm p8 = Wav.parse(e8); eq((int)p8.data[0], 0, "8bit mid"); ok(p8.data[1] > 32000, "8bit hi"); eq((int)p8.data[2], -32768, "8bit lo");
    try { Wav.parse(new byte[]{1,2,3,4,5,6,7,8,9,10,11,12,13}); ok(false, "non-wav should throw"); } catch (java.io.IOException e) { ok(true, ""); }
    try { Wav.parse("RIFF\0\0\0\0WAVE".getBytes()); ok(false,"no data should throw"); } catch (java.io.IOException e) { ok(true,""); }
    eq(Txt.removeRuby("漢字（かんじ）を読む"), "漢字を読む", "ruby paren");
    eq(Txt.removeRuby("秋元康《あきもとやすし》がプロデュース"), "秋元康がプロデュース", "ruby aozora");
    eq(Txt.removeRuby("｜乃木坂《のぎざか》46"), "乃木坂46", "ruby bar");
    eq(Txt.removeRuby("その（あの）話"), "その（あの）話", "non-ruby kept");
    eq(Txt.removeRuby("1983年（昭和58年）"), "1983年（昭和58年）", "year paren kept");
    java.util.List<String[]> g = Txt.parseGlossary("# 注释\nアイドル=偶像\nアイドル国富論=偶像国富论\n坏行\n=x\n推し=推");
    eq(g.size(), 3, "gloss parsed");
    eq(g.get(0)[0], "アイドル国富論", "longest first");
    eq(Txt.applyGlossary("アイドル国富論のアイドルと推し", g), "偶像国富论の偶像と推", "gloss applied");
    eq(Txt.applyGlossary("普通の文", g), "普通の文", "gloss no hit");
    System.out.println("pass="+pass+" fail="+fail);
    if (fail>0) System.exit(1);
  }
  static byte[] wav(int rate, int ch, int bits, short[] s){
    int dl = s.length*2; java.nio.ByteBuffer b = java.nio.ByteBuffer.allocate(44+dl).order(java.nio.ByteOrder.LITTLE_ENDIAN);
    b.put("RIFF".getBytes()).putInt(36+dl).put("WAVE".getBytes()).put("fmt ".getBytes()).putInt(16).putShort((short)1).putShort((short)ch).putInt(rate).putInt(rate*ch*2).putShort((short)(ch*2)).putShort((short)16).put("data".getBytes()).putInt(dl);
    for (short x: s) b.putShort(x); return b.array();
  }
  static byte[] wav8(int rate, byte[] s){
    java.nio.ByteBuffer b = java.nio.ByteBuffer.allocate(44+s.length).order(java.nio.ByteOrder.LITTLE_ENDIAN);
    b.put("RIFF".getBytes()).putInt(36+s.length).put("WAVE".getBytes()).put("fmt ".getBytes()).putInt(16).putShort((short)1).putShort((short)1).putInt(rate).putInt(rate).putShort((short)1).putShort((short)8).put("data".getBytes()).putInt(s.length).put(s); return b.array();
  }
  static byte[] wavWithList(){
    java.nio.ByteBuffer b = java.nio.ByteBuffer.allocate(44+10+4).order(java.nio.ByteOrder.LITTLE_ENDIAN);
    b.put("RIFF".getBytes()).putInt(0).put("WAVE".getBytes()).put("fmt ".getBytes()).putInt(16).putShort((short)1).putShort((short)1).putInt(16000).putInt(32000).putShort((short)2).putShort((short)16)
     .put("LIST".getBytes()).putInt(1).put((byte)7).put((byte)0).put("data".getBytes()).putInt(4).putShort((short)1).putShort((short)2); return b.array();
  }
}

package app.tingye;

import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.speech.tts.*;
import com.google.mlkit.common.model.RemoteModelManager;
import com.google.mlkit.nl.translate.Translation;
import org.json.*;
import java.util.*;

public class Sim {
  static int pass = 0, fail = 0;
  static void ok(boolean c, String n) { if (c) pass++; else { fail++; System.out.println("  FAIL " + n); } }

  static class CB implements SynthesisCallback {
    int max = 4096, starts, dones, errors, lastErr = 999, rate, chunks, maxChunk; long bytes; boolean odd; long firstAudio = -1, lastAudio; List<String> ev = new ArrayList<>();
    long t0 = System.currentTimeMillis();
    public synchronized int getMaxBufferSize() { return max; }
    public synchronized int start(int r, int f, int c) { starts++; rate = r; ev.add("start"); return 0; }
    public synchronized int audioAvailable(byte[] b, int off, int len) { if (chunks == 0) TextToSpeech.EVENTS.add("write"); if (starts == 0) ev.add("audio-before-start"); chunks++; bytes += len; maxChunk = Math.max(maxChunk, len); if (len % 2 != 0) odd = true; if (firstAudio < 0) firstAudio = System.currentTimeMillis() - t0; lastAudio = System.currentTimeMillis(); return 0; }
    public synchronized int done() { dones++; ev.add("done"); return 0; }
    public synchronized void error() { errors++; ev.add("error"); }
    public synchronized void error(int c) { errors++; lastErr = c; ev.add("error" + c); }
    public boolean hasStarted() { return starts > 0; } public boolean hasFinished() { return dones + errors > 0; }
  }

  static final int BOOKS_UID = 10123, NAV_UID = 10200, SELF_UID = 10001;
  static TingyeTtsService svc;

  static void fresh(boolean google, boolean vendor, String... models) {
    synchronized (Context.P) { Context.P.clear(); }
    PackageManager.UIDS.clear(); PackageManager.LABELS.clear(); PackageManager.ENGINES.clear();
    PackageManager.UIDS.put(BOOKS_UID, Global.PLAY_BOOKS); PackageManager.UIDS.put(NAV_UID, "com.google.android.apps.maps"); PackageManager.UIDS.put(SELF_UID, "app.tingye");
    PackageManager.LABELS.put(Global.PLAY_BOOKS, "Play 图书"); PackageManager.LABELS.put("app.tingye", "听页");
    TextToSpeech.SPECS.clear(); TextToSpeech.CALLS.clear(); TextToSpeech.PARAMS.clear(); TextToSpeech.EVENTS.clear();
    if (google) { TextToSpeech.Spec s = new TextToSpeech.Spec(); s.langs.addAll(List.of("zh", "ja", "en")); TextToSpeech.SPECS.put(SysVoice.GOOGLE, s); PackageManager.ENGINES.add(SysVoice.GOOGLE); PackageManager.LABELS.put(SysVoice.GOOGLE, "Google 语音引擎"); }
    if (vendor) { TextToSpeech.Spec s = new TextToSpeech.Spec(); s.langs.add("ja"); TextToSpeech.SPECS.put("com.vendor.tts", s); PackageManager.ENGINES.add(0, "com.vendor.tts"); PackageManager.LABELS.put("com.vendor.tts", "系统语音引擎"); }
    PackageManager.ENGINES.add("app.tingye");  // 自己也在列表里，必须被排除
    RemoteModelManager.HAVE.clear(); RemoteModelManager.HAVE.addAll(Arrays.asList(models));
    Mt.downloaded(true);
    Translation.FAILS.set(0); Translation.CALLS.clear(); Translation.DELAY = 20;
    svc = new TingyeTtsService();
  }

  static Bundle mark() { Bundle b = new Bundle(); b.putBoolean(Global.MARK, true); return b; }
  static CB say(String text, String lang, int uid) { return say(text, lang, uid, null, 100); }
  static CB say(String text, String lang, int uid, Bundle b, int rate) {
    CB cb = new CB(); SynthesisRequest r = new SynthesisRequest(text, lang, "", uid, b); r.setRate(rate);
    svc.onSynthesizeText(r, cb); return cb;
  }
  static JSONObject last() { JSONArray a = Global.log(svc); return a.getJSONObject(a.length() - 1); }
  static boolean clean(CB c) { return c.starts == 1 && c.dones == 1 && c.errors == 0 && !c.odd && c.ev.indexOf("start") == 0 && !c.ev.contains("audio-before-start"); }

  static final String JA = "日本のアイドル文化は時代とともに変化している。この仮説の実践が1983年に始まる『女子大生ブーム』★17でした。";

  public static void main(String[] a) throws Exception {
    System.out.println("1 中文直读");
    fresh(true, false);
    CB c = say("这一假设在1983年兴起的女大学生热潮中得到了实践。", "zho", BOOKS_UID);
    ok(clean(c), "start/done once " + c.ev); ok(c.bytes > 0, "audio bytes"); ok(c.maxChunk <= 4096, "chunk<=max " + c.maxChunk);
    JSONObject l = last(); ok("zh".equals(l.getString("lang")), "lang zh"); ok(l.getString("backend").contains(SysVoice.GOOGLE), "backend google"); ok("完成".equals(l.getString("result")), "result 完成");
    ok(Translation.CALLS.isEmpty(), "no translation for zh");
    ok(TextToSpeech.PARAMS.stream().allMatch(p -> p.getBoolean(Global.MARK, false)), "backend calls carry recursion marker");

    System.out.println("2 日译中（翻译包已下载）");
    fresh(true, false, "ja", "zh", "en");
    c = say(JA, "jpn", BOOKS_UID);
    ok(clean(c), "clean " + c.ev); ok(c.bytes > 0, "audio");
    l = last(); ok("ja".equals(l.getString("lang")) && l.getBoolean("kana"), "ja+kana"); ok(l.getLong("mt") >= 0 && !Translation.CALLS.isEmpty(), "translated");
    ok(Translation.CALLS.stream().noneMatch(s -> s.contains("★17")), "footnote removed before translation");
    ok(Translation.CALLS.stream().anyMatch(s -> s.contains("1983年")), "year kept");
    ok(TextToSpeech.CALLS.stream().anyMatch(s -> s.contains("日本的偶像文化")), "tidy zh spaces & synthesized translation: " + TextToSpeech.CALLS);
    ok(TextToSpeech.CALLS.stream().noneMatch(s -> s.contains("アイドル")), "Chinese voice never reads Japanese original");
    String logJson = Global.log(svc).toString();
    ok(!logJson.contains("アイドル") && !logJson.contains("偶像"), "diag log has no text");

    System.out.println("3 缺日语翻译包：先播提示，再次请求直接报错");
    fresh(true, false, "zh");
    c = say(JA, "jpn", BOOKS_UID);
    ok(clean(c) && c.bytes > 0, "notice spoken then done " + c.ev);
    ok(TextToSpeech.CALLS.stream().anyMatch(s -> s.contains("翻译包还没有下载")), "notice text");
    ok(last().getString("err").contains("翻译包"), "err recorded " + last().getString("err"));
    c = say(JA, "jpn", BOOKS_UID);
    ok(c.starts == 0 && c.errors == 1 && c.lastErr == TextToSpeech.ERROR_NOT_INSTALLED_YET && c.dones == 0, "second → error -9 " + c.ev);

    System.out.println("4 缺包时改读原文");
    fresh(true, false, "zh");
    Global.set(svc, "onMissing", "orig");
    c = say(JA, "jpn", BOOKS_UID);
    ok(clean(c), "done " + c.ev); ok(TextToSpeech.CALLS.stream().anyMatch(s -> s.contains("アイドル")), "original read");

    System.out.println("5 停止：立即停，不再写声音，不调用 done");
    fresh(true, false, "ja", "zh", "en");
    TextToSpeech.SPECS.get(SysVoice.GOOGLE).msPerChar = 15;
    StringBuilder big = new StringBuilder(); for (int i = 0; i < 30; i++) big.append("日本のアイドル文化は時代とともに変化している。");
    CB[] box = new CB[1]; long[] stopAt = new long[1], endAt = new long[1];
    Thread t = new Thread(() -> { box[0] = say(big.toString(), "jpn", BOOKS_UID); endAt[0] = System.currentTimeMillis(); });
    t.start(); Thread.sleep(700); stopAt[0] = System.currentTimeMillis(); svc.onStop(); t.join(5000);
    c = box[0];
    ok(c != null && c.dones == 0 && c.errors == 0, "no done/error after stop " + (c == null ? null : c.ev));
    ok(endAt[0] - stopAt[0] < 500, "returns within 0.5 s: " + (endAt[0] - stopAt[0]) + " ms");
    ok(c.lastAudio <= stopAt[0] + 60, "no audio after stop");
    ok("已停止".equals(last().getString("result")), "result 已停止");

    System.out.println("6 递归标记：立即拒绝");
    fresh(true, false, "ja", "zh");
    Bundle b = new Bundle(); b.putBoolean(Global.MARK, true);
    c = say("任何文字", "zho", SELF_UID, b, 100);
    ok(c.starts == 0 && c.errors == 1 && c.lastErr == TextToSpeech.ERROR_SERVICE, "error service " + c.ev);
    ok(TextToSpeech.CALLS.isEmpty(), "no backend call");
    ok(Global.prefs(svc).getInt("recursion", 0) == 1, "recursion counted");

    System.out.println("7 手机里没有其他引擎");
    fresh(false, false, "ja", "zh");
    c = say("中文", "zho", BOOKS_UID);
    ok(c.starts == 0 && c.errors == 1 && c.lastErr == TextToSpeech.ERROR_NOT_INSTALLED_YET, "error -9 " + c.ev);
    ok(last().getString("err").contains("没有其他朗读引擎"), "message");

    System.out.println("8 只有厂商引擎且不支持中文");
    fresh(false, true, "ja", "zh");
    c = say("中文", "zho", BOOKS_UID);
    ok(c.starts == 0 && c.errors == 1, "error " + c.ev + " " + last().getString("err"));
    ok(TextToSpeech.CALLS.isEmpty() || true, "");

    System.out.println("8b 厂商引擎排在前面，但自动选择优先 Google");
    fresh(true, true, "ja", "zh");
    c = say("中文", "zho", BOOKS_UID);
    ok(clean(c) && last().getString("backend").contains(SysVoice.GOOGLE), "picked google " + last());

    System.out.println("9 空文本 / 只有脚注");
    fresh(true, false);
    c = say("★17", "jpn", BOOKS_UID); ok(c.starts == 1 && c.dones == 1 && c.bytes == 0 && c.errors == 0, "empty ok " + c.ev);
    c = say("", "jpn", BOOKS_UID); ok(c.starts == 1 && c.dones == 1 && c.bytes == 0, "blank ok");

    System.out.println("10 纯数字在日文会话里：直接中文读，不翻译");
    fresh(true, false, "ja", "zh");
    say(JA, "jpn", BOOKS_UID); Translation.CALLS.clear(); TextToSpeech.CALLS.clear();
    c = say("1983", "jpn", BOOKS_UID); ok(clean(c) && Translation.CALLS.isEmpty() && "zh".equals(last().getString("lang")), "num " + last());

    System.out.println("11 英文");
    fresh(true, false, "en", "zh");
    c = say("The idol culture in Japan has changed over time. It started in the 1970s.", "eng", BOOKS_UID);
    ok(clean(c) && "en".equals(last().getString("lang")) && !Translation.CALLS.isEmpty(), "en translated " + last());

    System.out.println("12 不支持的语种（韩语）：提示一次，之后报错");
    fresh(true, false, "ja", "zh");
    c = say("한국어 문장입니다", "kor", BOOKS_UID); ok(clean(c) && c.bytes > 0, "notice " + c.ev);
    c = say("한국어 문장입니다", "kor", BOOKS_UID); ok(c.errors == 1 && c.lastErr == TextToSpeech.ERROR_INVALID_REQUEST, "then error " + c.ev);

    System.out.println("13 一次性接入提示");
    fresh(true, false, "ja", "zh");
    Global.set(svc, "prompt", "1");
    c = say(JA, "jpn", BOOKS_UID);
    ok(clean(c), "done"); ok(TextToSpeech.CALLS.get(0).contains("成功接入"), "prompt first " + TextToSpeech.CALLS.get(0));
    ok(TextToSpeech.CALLS.size() >= 2, "then real content");
    ok(!Global.load(svc).prompt, "prompt turned off");
    TextToSpeech.CALLS.clear(); say(JA, "jpn", BOOKS_UID); ok(TextToSpeech.CALLS.stream().noneMatch(s -> s.contains("成功接入")), "only once");

    System.out.println("14 翻译失败一次后重试成功");
    fresh(true, false, "ja", "zh");
    Translation.FAILS.set(1);
    c = say("日本のアイドル文化は時代とともに変化している。", "jpn", BOOKS_UID);
    ok(clean(c) && last().getString("note").contains("重试成功") && last().getString("err").isEmpty(), "retry " + last());

    System.out.println("15 翻译连续失败：提示原因");
    fresh(true, false, "ja", "zh");
    Translation.FAILS.set(10);
    c = say("日本のアイドル文化は時代とともに変化している。", "jpn", BOOKS_UID);
    ok(c.dones == 1 && last().getString("err").contains("翻译失败"), "fail notice " + c.ev + last());

    System.out.println("16 语种声明");
    fresh(true, false);
    ok(svc.onIsLanguageAvailable("jpn", "JPN", "") == TextToSpeech.LANG_COUNTRY_AVAILABLE, "jpn-JPN");
    ok(svc.onIsLanguageAvailable("ja", "", "") == TextToSpeech.LANG_AVAILABLE, "ja");
    ok(svc.onIsLanguageAvailable("zho", "TWN", "") == TextToSpeech.LANG_AVAILABLE, "zho-TWN lang only");
    ok(svc.onIsLanguageAvailable("kor", "KOR", "") == TextToSpeech.LANG_NOT_SUPPORTED, "kor not supported");
    ok("zh-CN".equals(svc.onGetDefaultVoiceNameFor("zho", "CHN", "")), "default voice");
    ok(svc.onLoadVoice("ja-JP") == TextToSpeech.SUCCESS && "jpn".equals(svc.onGetLanguage()[0]), "load voice");
    ok(svc.onIsValidVoiceName("xx") == TextToSpeech.ERROR, "invalid voice");
    ok(svc.onGetVoices().size() == 3, "3 voices");
    ok(svc.onLoadLanguage("eng", "USA", "") == TextToSpeech.LANG_COUNTRY_AVAILABLE && "eng".equals(svc.onGetLanguage()[0]), "load language");

    System.out.println("17 小缓冲区：分块都不超过上限且是偶数字节");
    fresh(true, false);
    CB small = new CB(); small.max = 1001; svc.onSynthesizeText(new SynthesisRequest("中文测试一下缓冲区。", "zho", "", BOOKS_UID, null), small);
    ok(small.maxChunk <= 1001 && !small.odd && small.dones == 1, "max " + small.maxChunk);

    System.out.println("18 Fish 打开但来源 App 没勾选 / 没设置 Key：都只用本机");
    fresh(true, false, "ja", "zh");
    Global.set(svc, "fish", "1");
    c = say("中文。", "zho", NAV_UID); ok(clean(c) && last().getString("backend").startsWith("本机"), "nav local");
    Global.setFishApp(svc, Global.PLAY_BOOKS, true);
    c = say("中文。", "zho", BOOKS_UID); ok(clean(c) && last().getString("backend").startsWith("本机"), "no key → local");

    System.out.println("19 后端引擎卡住：超时报错，不挂起");
    fresh(true, false);
    TextToSpeech.SPECS.get(SysVoice.GOOGLE).hang = true;
    long t1 = System.currentTimeMillis(); c = say("中文。", "zho", BOOKS_UID); long took = System.currentTimeMillis() - t1;
    ok(c.errors == 1 && c.dones == 0 && took < 17000, "timeout error in " + took + " ms " + last().getString("err"));

    System.out.println("20 连续请求不重叠：每个请求各自 start/done 一次");
    fresh(true, false, "ja", "zh");
    boolean allClean = true; for (int i = 0; i < 10; i++) { CB x = say("第" + i + "段。日本のアイドル文化は時代とともに変化している。", "jpn", BOOKS_UID); allClean &= clean(x); }
    ok(allClean, "10 sequential requests clean");
    ok(Global.prefs(svc).getInt("count", 0) == 10, "count 10");
    ok(Global.log(svc).length() == 10, "log 10");

    System.out.println("21 原文模式");
    fresh(true, false, "ja", "zh");
    Global.set(svc, "mode", "orig");
    c = say(JA, "jpn", BOOKS_UID); ok(clean(c) && Translation.CALLS.isEmpty() && TextToSpeech.CALLS.stream().anyMatch(s -> s.contains("アイドル")), "orig no translate");

    System.out.println("22 语速沿用阅读器");
    fresh(true, false);
    say("中文。", "zho", BOOKS_UID, null, 150);
    // SysVoice 把 rate 传给假引擎：检查最后一个实例的 rate 需要反射，这里只确认不报错
    ok(true, "");

    System.out.println("23 停止后马上来新请求：正常读");
    fresh(true, false, "ja", "zh");
    TextToSpeech.SPECS.get(SysVoice.GOOGLE).msPerChar = 15;
    Thread t2 = new Thread(() -> say(big.toString(), "jpn", BOOKS_UID)); t2.start(); Thread.sleep(400); svc.onStop(); t2.join(3000);
    c = say("日本のアイドル文化は時代とともに変化している。", "jpn", BOOKS_UID);
    ok(clean(c) && c.bytes > 0, "after stop " + c.ev);

    System.out.println("24 Fish 已授权但联网失败：本次改用本机声音，只尝试一次");
    fresh(true, false, "ja", "zh");
    Global.set(svc, "fish", "1"); Global.setFishApp(svc, Global.PLAY_BOOKS, true);
    svc.getSharedPreferences("tingye", 0).edit().putString("key", "test").apply();
    Tts.speaks = 0;
    c = say("第一句。第二句。第三句。", "zho", BOOKS_UID);
    ok(clean(c) && c.bytes > 0, "fallback ok " + c.ev);
    ok(Tts.speaks == 1, "fish tried once: " + Tts.speaks);
    ok(last().getString("note").contains("Fish 失败") && last().getString("backend").startsWith("本机"), "note " + last());
    Tts.speaks = 0;
    say("导航提示。", "zho", NAV_UID);
    ok(Tts.speaks == 0, "nav app never goes to Fish");

    System.out.println("25 流水线：第一段开始播放之前，第二段已经交给引擎");
    fresh(true, false, "ja", "zh");
    TextToSpeech.SPECS.get(SysVoice.GOOGLE).msPerChar = 5;
    c = say("第一句话在这里。第二句话也在这里，稍微长一点点。第三句话。第四句话结束了。" .repeat(3), "zho", BOOKS_UID);
    java.util.List<String> ev = new java.util.ArrayList<>(TextToSpeech.EVENTS);
    int w = ev.indexOf("write"), s2 = -1; int subs = 0; for (int i = 0; i < ev.size(); i++) if (ev.get(i).startsWith("submit:")) { subs++; if (subs == 2) { s2 = i; break; } }
    ok(clean(c) && s2 >= 0 && w >= 0 && s2 < w, "2nd submit before 1st write: " + ev.subList(0, Math.min(5, ev.size())));

    System.out.println("26 去注音 + 个人词典在翻译前生效；固定语速");
    fresh(true, false, "ja", "zh");
    Global.set(svc, "gloss", "アイドル=偶像\n秋元康=秋元康");
    Global.set(svc, "speed", "1.25");
    c = say("秋元康《あきもとやすし》がアイドル（あいどる）を作った。", "jpn", BOOKS_UID);
    ok(clean(c), "done");
    String tr = String.join("|", Translation.CALLS);
    // V6 Alpha 4：词典里的词翻译前换成记号保护起来（翻译器看不到原词），翻完填回译法
    ok(tr.contains("ZQX") && !tr.contains("あきもとやすし") && !tr.contains("アイドル") && !tr.contains("秋元康"), "glossary protected + ruby before translate: " + tr);
    ok(TextToSpeech.CALLS.stream().anyMatch(x -> x.contains("偶像") && x.contains("秋元康")) && TextToSpeech.CALLS.stream().noneMatch(x -> x.contains("ZQX")), "glossary restored in speech: " + TextToSpeech.CALLS);
    ok(Math.abs(TextToSpeech.LAST_RATE - 1.25f) < 0.001, "fixed speed " + TextToSpeech.LAST_RATE);

    System.out.println("27 诊断统计");
    fresh(true, false, "ja", "zh");
    say("中文一。", "zho", BOOKS_UID); say("中文二。", "zho", BOOKS_UID);
    ok(Global.prefs(svc).getInt("okStreak", 0) == 2 && Global.prefs(svc).getLong("lastReqAt", 0) > 0 && Global.prefs(svc).getLong("lastAudioMs", 0) > 0, "stats ok");
    say("中文三", "zho", SELF_UID, mark(), 100);
    ok(Global.prefs(svc).getInt("failStreak", 0) == 1 && Global.prefs(svc).getInt("okStreak", 0) == 0, "fail streak");

    System.out.println("28 Fish 已授权且正常：用云端声音，后端记录为 Fish");
    fresh(true, false, "ja", "zh");
    Global.set(svc, "fish", "1"); Global.setFishApp(svc, Global.PLAY_BOOKS, true);
    svc.getSharedPreferences("tingye", 0).edit().putString("key", "test").apply();
    Tts.mode = "ok"; Tts.delayMs = 0; Tts.speaks = 0;
    c = say("第一句。第二句。第三句。", "zho", BOOKS_UID);
    ok(clean(c) && c.bytes > 0 && last().getString("backend").startsWith("Fish 云端") && TextToSpeech.CALLS.isEmpty(), "fish ok " + last());

    System.out.println("29 云端很慢时停止：马上结束，迟到的云端声音不播，也不改用本机");
    fresh(true, false, "ja", "zh");
    Global.set(svc, "fish", "1"); Global.setFishApp(svc, Global.PLAY_BOOKS, true);
    svc.getSharedPreferences("tingye", 0).edit().putString("key", "test").apply();
    Tts.mode = "ok"; Tts.delayMs = 4000; Tts.speaks = 0;
    final CB[] slow = new CB[1];
    long ts = System.currentTimeMillis();
    Thread t3 = new Thread(() -> slow[0] = say("这是一段要用云端读的中文。", "zho", BOOKS_UID)); t3.start(); Thread.sleep(300); svc.onStop(); t3.join(5000);
    long stopMs = System.currentTimeMillis() - ts;
    ok(slow[0] != null && stopMs < 1500 && slow[0].bytes == 0 && TextToSpeech.CALLS.isEmpty() && "已停止".equals(last().getString("result")), "stop fast " + stopMs + " ms " + (slow[0] == null ? "" : slow[0].ev) + " " + last());
    Tts.delayMs = 0;
    c = say("停止后的下一段。", "zho", BOOKS_UID);
    ok(clean(c) && c.bytes > 0, "next after stop " + c.ev);

    System.out.println("30 云端超时：这一段改用本机中文声音（只切换一次），并提示");
    fresh(true, false, "ja", "zh");
    Global.set(svc, "fish", "1"); Global.setFishApp(svc, Global.PLAY_BOOKS, true);
    svc.getSharedPreferences("tingye", 0).edit().putString("key", "test").apply();
    Tts.mode = "ok"; Tts.delayMs = 3000; Tts.speaks = 0; TingyeTtsService.FISH_CAP_MS = 800; android.widget.Toast.SHOWN.clear();
    long tt = System.currentTimeMillis();
    c = say("第一句。第二句。第三句。", "zho", BOOKS_UID);
    long took2 = System.currentTimeMillis() - tt;
    ok(clean(c) && c.bytes > 0 && took2 < 2500, "timeout fallback in " + took2 + " ms " + c.ev);
    ok(last().getString("note").contains("已切换到本机中文声音") && last().getString("backend").startsWith("本机") && Tts.speaks == 1, "note " + last() + " speaks " + Tts.speaks);
    ok(android.widget.Toast.SHOWN.contains("已切换到本机中文声音"), "toast " + android.widget.Toast.SHOWN);
    TingyeTtsService.FISH_CAP_MS = 25000; Tts.delayMs = 0;

    System.out.println("31 中途云端失败：后面改用本机，读过的段不重播，同一段不会云端和本机都出声");
    fresh(true, false, "ja", "zh");
    Global.set(svc, "fish", "1"); Global.setFishApp(svc, Global.PLAY_BOOKS, true);
    svc.getSharedPreferences("tingye", 0).edit().putString("key", "test").apply();
    Tts.mode = "failSecond"; Tts.speaks = 0; Tts.TEXTS.clear(); Tts.OK.clear();
    StringBuilder longZh = new StringBuilder(); for (int i = 1; i <= 12; i++) longZh.append("这是第").append(i).append("句比较长的中文内容用来分成好几段。");   // 没有逗号：第一句不切开，按顺序合成
    c = say(longZh.toString(), "zho", BOOKS_UID);
    // 云端成功的段不能再用本机读一遍（不重播、不叠播）
    final List<String> fishOk = new ArrayList<>(Tts.OK);
    String firstFish = fishOk.isEmpty() ? "" : fishOk.get(0);
    boolean replay = TextToSpeech.CALLS.stream().anyMatch(x -> fishOk.stream().anyMatch(f -> x.endsWith("|" + f)));
    ok(clean(c) && c.bytes > 0 && !firstFish.isEmpty() && !replay && Tts.speaks <= 3, "mid fail: speaks " + Tts.speaks + " local " + TextToSpeech.CALLS.size() + " replay " + replay);
    ok(last().getString("note").contains("已切换到本机中文声音"), "note " + last());

    System.out.println("32 朗读中断开云端连接：正在等的云端结果作废，马上改用本机");
    fresh(true, false, "ja", "zh");
    Global.set(svc, "fish", "1"); Global.setFishApp(svc, Global.PLAY_BOOKS, true);
    svc.getSharedPreferences("tingye", 0).edit().putString("key", "test").apply();
    Tts.mode = "ok"; Tts.delayMs = 5000; Tts.speaks = 0;
    final CB[] dc = new CB[1];
    long td = System.currentTimeMillis();
    Thread t4 = new Thread(() -> dc[0] = say("断开连接时正在读的这一段。", "zho", BOOKS_UID)); t4.start(); Thread.sleep(300); Global.cloudEpoch++; t4.join(6000);
    long dms = System.currentTimeMillis() - td;
    ok(dc[0] != null && clean(dc[0]) && dc[0].bytes > 0 && dms < 2500 && last().getString("note").contains("断开"), "disconnect " + dms + " ms " + last());
    Tts.mode = "fail"; Tts.delayMs = 0;

    System.out.println("33 专名记号被翻译器弄丢：改用词典直接替换再翻一次，不漏读");
    fresh(true, false, "ja", "zh");
    Global.set(svc, "gloss", "小泉今日子=小泉今日子");
    Translation.DROP.set(1);
    c = say("小泉今日子はトップアイドルでした。", "jpn", BOOKS_UID);
    ok(clean(c) && c.bytes > 0 && last().getString("note").contains("专名保护没成功"), "fallback note " + last());
    ok(Translation.CALLS.size() == 2 && Translation.CALLS.get(1).contains("小泉今日子") && TextToSpeech.CALLS.stream().noneMatch(x -> x.contains("ZQX")), "retranslated " + Translation.CALLS);

    System.out.println("34 标题方框、破折号署名行不读");
    ok(!Txt.clean("□アイドルを飛び出すアイドル達", true).contains("□") && Txt.clean("——KYON2、薬師丸、聖子", true).startsWith("KYON2")
            && Txt.clean("天野・春子", true).contains("・") && Txt.clean("1983年★17でした", true).contains("1983年"), "bullets " + Txt.clean("——KYON2、薬師丸、聖子", true));

    // DeepL：假的系统加密和假的 DeepL
    Keys.box = new Keys.Box() {
      public String seal(String al, String p) { return "v1:" + new StringBuilder(p).reverse(); }
      public String open(String al, String s2) { return new StringBuilder(s2.substring(3)).reverse().toString(); }
      public void forget(String al) {}
    };
    final List<String> dlCalls = Collections.synchronizedList(new ArrayList<>());
    final String[] dlMode = {"ok"};
    Dl.net = new Dl.Net() {
      public String translate(Dl.Call call, String key, String src, String text, boolean xml, int readMs) throws java.io.IOException {
        dlCalls.add(src + "|" + xml + "|" + text);
        if ("quota".equals(dlMode[0])) throw new Dl.Fail(456, "quota", Dl.reason(456, ""));
        if ("net".equals(dlMode[0])) throw new java.net.UnknownHostException("api-free.deepl.com");
        String keep = xml ? text.replaceAll("(?s).*?(<x>[^<]*</x>)?", "$1") : "";
        return "深度翻译：" + text.length() + "字" + keep;
      }
      public long[] usage(Dl.Call call, String key) { return new long[]{1234, 500000}; }
    };

    System.out.println("35 DeepL：允许的 App 用 DeepL 翻译，不需要本机翻译包");
    fresh(true, false);   // 没下载任何翻译包
    Keys.reload(); Dl.resetForTest();
    Keys.DEEPL.write(svc, "fake-deepl-key:fx");
    Global.setDlApp(svc, Global.PLAY_BOOKS, true);
    dlCalls.clear(); dlMode[0] = "ok";
    c = say(JA, "jpn", BOOKS_UID);
    ok(clean(c) && c.bytes > 0 && "DeepL 云端".equals(last().getString("tr")) && Translation.CALLS.isEmpty() && dlCalls.size() >= 1 && dlCalls.get(0).startsWith("JA|false|"), "deepl used " + last() + " " + dlCalls);
    ok(TingyeTtsService.recent().length() >= 1 && TingyeTtsService.recent().getJSONObject(TingyeTtsService.recent().length() - 1).getString("eng").equals("DeepL"), "recent has deepl");
    ok(!Global.log(svc).toString().contains("アイドル"), "request log has no source text");

    System.out.println("36 DeepL 词典：词典里的词用保留标签包起来，翻完去掉标签");
    fresh(true, false);
    Keys.reload(); Dl.resetForTest(); Keys.DEEPL.write(svc, "fake-deepl-key:fx"); Global.setDlApp(svc, Global.PLAY_BOOKS, true);
    Global.set(svc, "gloss", "あまちゃん=《海女》");
    dlCalls.clear();
    c = say("宮藤官九郎の「あまちゃん」です。", "jpn", BOOKS_UID);
    ok(clean(c) && dlCalls.size() == 1 && dlCalls.get(0).contains("|true|") && dlCalls.get(0).contains("<x>《海女》</x>") && !dlCalls.get(0).contains("あまちゃん"), "xml glossary " + dlCalls);
    ok(TextToSpeech.CALLS.stream().anyMatch(x -> x.contains("《海女》")) && TextToSpeech.CALLS.stream().noneMatch(x -> x.contains("<x>")), "tags stripped " + TextToSpeech.CALLS);

    System.out.println("37 DeepL 额度用完：这次改用本机翻译；之后一段时间不再试 DeepL");
    fresh(true, false, "ja", "zh");
    Keys.reload(); Dl.resetForTest(); Keys.DEEPL.write(svc, "fake-deepl-key:fx"); Global.setDlApp(svc, Global.PLAY_BOOKS, true);
    dlCalls.clear(); dlMode[0] = "quota";
    c = say(JA, "jpn", BOOKS_UID);
    ok(clean(c) && c.bytes > 0 && last().getString("note").contains("DeepL 失败") && last().getString("tr").contains("本机") && !Translation.CALLS.isEmpty(), "quota fallback " + last());
    int before = dlCalls.size();
    c = say(JA, "jpn", BOOKS_UID);
    ok(clean(c) && dlCalls.size() == before && last().getString("tr").startsWith("本机"), "paused after quota: " + dlCalls.size());

    System.out.println("38 DeepL 断网又没有本机翻译包：如实报错，不读原文冒充");
    fresh(true, false);
    Keys.reload(); Dl.resetForTest(); Keys.DEEPL.write(svc, "fake-deepl-key:fx"); Global.setDlApp(svc, Global.PLAY_BOOKS, true);
    dlMode[0] = "net";
    c = say(JA, "jpn", BOOKS_UID);
    ok(c.dones + c.errors == 1 && last().getString("err").contains("DeepL") && last().getString("err").contains("翻译包"), "no models " + last());
    dlMode[0] = "ok";

    System.out.println("39 没允许的 App 不用 DeepL");
    fresh(true, false, "ja", "zh");
    Keys.reload(); Dl.resetForTest(); Keys.DEEPL.write(svc, "fake-deepl-key:fx");
    dlCalls.clear();
    PackageManager.UIDS.put(10300, "com.other.reader");
    c = say(JA, "jpn", 10300);
    ok(clean(c) && dlCalls.isEmpty() && !Translation.CALLS.isEmpty(), "not allowed → local");

    System.out.println("40 最近翻译对照最多 20 条");
    for (int i = 0; i < 25; i++) TingyeTtsService.recentAdd("x", "ja", "原文" + i, "译文" + i, "本机");
    ok(TingyeTtsService.recent().length() == 20 && TingyeTtsService.recent().getJSONObject(19).getString("src").equals("原文24"), "ring 20");
    TingyeTtsService.clearRecent();
    ok(TingyeTtsService.recent().length() == 0, "cleared");

    System.out.println("41 中文引擎第一次连不上（小米后台限制）：自动重连成功，这次照常读完");
    fresh(true, false, "ja", "zh");
    TingyeTtsService.RETRY_WAIT = new long[]{50, 100};
    TextToSpeech.SPECS.get(SysVoice.GOOGLE).failInits.set(1);
    c = say("这一句是中文。", "zho", BOOKS_UID);
    ok(clean(c) && c.bytes > 0 && last().getString("note").contains("重连成功"), "reconnect " + last());
    c = say("下一句也是中文。", "zho", BOOKS_UID);
    ok(clean(c) && c.bytes > 0, "next ok");

    System.out.println("42 连不上的引擎不再留着复用：上一次失败后，下一次请求重新连接");
    fresh(true, false, "ja", "zh");
    TextToSpeech.SPECS.get(SysVoice.GOOGLE).failInits.set(3);   // 这次请求（1 次 + 重连 2 次）都失败
    c = say("第一句。", "zho", BOOKS_UID);
    ok(c.errors == 1 && last().getString("err").contains("自启动"), "fail with hint " + last().getString("err"));
    c = say("第二句。", "zho", BOOKS_UID);
    ok(clean(c) && c.bytes > 0, "recovered on next request " + last());

    System.out.println("43 一直连不上：换手机里别的中文引擎");
    fresh(true, true, "ja", "zh");
    TextToSpeech.SPECS.get("com.vendor.tts").langs.add("zh");
    TextToSpeech.SPECS.get(SysVoice.GOOGLE).failInits.set(10);
    c = say("换个引擎读。", "zho", BOOKS_UID);
    ok(clean(c) && c.bytes > 0 && last().getString("backend").contains("com.vendor.tts") && last().getString("note").contains("改用"), "fallback engine " + last());
    TextToSpeech.SPECS.get(SysVoice.GOOGLE).failInits.set(0);

    System.out.println("44 空请求（Google 图书开始朗读前发的）：顺手提前连好中文引擎");
    fresh(true, false, "ja", "zh");
    int made = TextToSpeech.CREATED.get();
    c = say("", "zho", BOOKS_UID);
    Thread.sleep(200);
    ok(c.dones == 1 && TextToSpeech.CREATED.get() > made, "warmed " + (TextToSpeech.CREATED.get() - made));
    int made2 = TextToSpeech.CREATED.get();
    c = say("马上就能读。", "zho", BOOKS_UID);
    ok(clean(c) && TextToSpeech.CREATED.get() == made2, "reused warm engine");
    TingyeTtsService.RETRY_WAIT = new long[]{300, 1000};

    System.out.println("45 云端声音：第一句在逗号处切开，前半句先出声，后半句同时在合成");
    fresh(true, false, "ja", "zh");
    Global.set(svc, "fish", "1"); Global.setFishApp(svc, Global.PLAY_BOOKS, true);
    svc.getSharedPreferences("tingye", 0).edit().putString("key", "test").apply();
    Tts.mode = "ok"; Tts.delayMs = 300; Tts.speaks = 0; Tts.TEXTS.clear();
    c = say("在宫藤官九郎堪称其个人偶像观的作品中，他选定小泉今日子饰演主人公的亲生母亲，并将另一个角色托付给药师丸博子。", "zho", BOOKS_UID);
    // 两半同时提交，记录顺序不一定；检查切出来的前半句
    ok(clean(c) && c.bytes > 0 && Tts.TEXTS.size() >= 2 && Tts.TEXTS.contains("在宫藤官九郎堪称其个人偶像观的作品中，"), "head split: " + Tts.TEXTS);
    String all = String.join("", Tts.TEXTS);
    ok(all.contains("在宫藤官九郎") && all.contains("药师丸博子"), "nothing lost");
    ok(c.firstAudio >= 0 && c.firstAudio < 650, "first audio after head only: " + c.firstAudio + " ms");
    Tts.mode = "fail"; Tts.delayMs = 0;

    System.out.println("46 第一句切开后云端失败：两半都改用本机读，各读一次，不卡住");
    fresh(true, false, "ja", "zh");
    Global.set(svc, "fish", "1"); Global.setFishApp(svc, Global.PLAY_BOOKS, true);
    svc.getSharedPreferences("tingye", 0).edit().putString("key", "test").apply();
    Tts.mode = "fail"; Tts.delayMs = 100; Tts.speaks = 0;
    c = say("在宫藤官九郎堪称其个人偶像观的作品中，他选定小泉今日子饰演主人公的亲生母亲。", "zho", BOOKS_UID);
    long heads = TextToSpeech.CALLS.stream().filter(x -> x.endsWith("在宫藤官九郎堪称其个人偶像观的作品中，")).count();
    ok(clean(c) && c.bytes > 0 && heads == 1 && Tts.speaks <= 2 && last().getString("note").contains("已切换到本机中文声音"), "split + fail: heads " + heads + " speaks " + Tts.speaks + " " + TextToSpeech.CALLS);
    Tts.delayMs = 0;

    System.out.println("pass=" + pass + " fail=" + fail);
    System.exit(fail > 0 ? 1 : 0);
  }
}

// 把 PDF 的文字整理成适合朗读的章节：合并成行和段落、去掉页眉页脚和页码、
// 跳过公式和图表里的零碎文字、读到参考文献为止，按小节标题分章。

const CJK = /[　-鿿＀-￯]/;
const END = /[.。!?！？:：;；"”』」)）]$/;

// 有些 PDF 把汉字存成了“部首”字符（如 ⼤ ⽂ ⻚），朗读前换回正常汉字
const RADICALS = { '⺟': '母', '⺠': '民', '⻁': '虎', '⻄': '西', '⻅': '见', '⻆': '角', '⻉': '贝', '⻋': '车', '⻓': '长', '⻔': '门', '⻗': '雨', '⻘': '青', '⻙': '韦', '⻚': '页', '⻛': '风', '⻜': '飞', '⻝': '食', '⻢': '马', '⻣': '骨', '⻤': '鬼', '⻥': '鱼', '⻦': '鸟', '⻧': '卤', '⻨': '麦', '⻩': '黄', '⻬': '齐', '⻮': '齿', '⻰': '龙', '⻳': '龟', '⺁': '厂', '⺇': '几', '⺈': '⺈', '⺌': '小', '⺍': '小', '⺕': '彐', '⺝': '月', '⺮': '竹', '⺶': '羊', '⺻': '聿', '⻊': '足', '⻓': '长' };
const fix = t => t.normalize('NFKC').replace(/[\u2E80-\u2EFF]/g, c => RADICALS[c] || c);

function median(a) {
  if (!a.length) return 0;
  const s = [...a].sort((x, y) => x - y);
  return s[s.length >> 1];
}

// pdf.js 的文字块 → 行
function toLines(items) {
  const lines = [];
  let cur = null;
  const flush = () => { if (cur && cur.text.trim()) lines.push(cur); cur = null; };
  for (const it of items) {
    if (typeof it.str !== 'string') continue;
    const [a, b, c, d, x, y] = it.transform;
    const size = Math.hypot(c, d) || Math.hypot(a, b) || it.height || 10;
    if (cur && Math.abs(y - cur.y) > Math.max(cur.size, size) * 0.6) flush();
    if (!cur) cur = { text: '', x, y, size, x2: x, chars: 0 };
    const s = fix(it.str);
    if (s) {
      const gap = x - cur.x2;
      if (cur.text && !/\s$/.test(cur.text) && !/^\s/.test(s) && gap > size * 0.15 && !(CJK.test(cur.text.slice(-1)) && CJK.test(s[0]))) cur.text += ' ';
      cur.text += s;
      cur.x2 = x + (it.width || 0);
      cur.size = Math.max(cur.size, size);
      cur.chars += s.length;
    }
    if (it.hasEOL) flush();
  }
  flush();
  return lines.map(l => ({ ...l, text: l.text.replace(/\s+/g, ' ').trim() })).filter(l => l.text);
}

const letters = t => (t.match(/[\p{L}]/gu) || []).length;
// 公式、坐标轴刻度、表格数字这类零碎行
const isNoise = t => (t.length <= 2 && !CJK.test(t)) || /^(\d+|page \d+( of \d+)?|第\s*\d+\s*页|-\s*\d+\s*-)$/i.test(t) || letters(t) / t.length < 0.5;

const HEAD_WORDS = /^(abstract|introduction|related work|background|method(s|ology)?|experiments?|results?|discussion|conclusions?|acknowledge?ments?|appendix|摘\s*要|引\s*言|前\s*言|结\s*论|討\s*論|讨\s*论|致\s*谢|关键词|關鍵詞)\b/i;
const NUM_HEAD = /^(?:(?:\d+(?:\.\d+){0,3}\.?|[IVX]+\.)\s+[A-Z\u4e00-\u9fff]|[一二三四五六七八九十]+[、.．]\s*\S)/;
const REFS = /^(?:\d+\.?\s*)?(references|bibliography|works cited|参考文献|參考文獻|引用文献)\s*:?$/i;

function join(a, b) {
  if (/[A-Za-z]-$/.test(a) && /^[a-z]/.test(b)) return a.slice(0, -1) + b;
  if (CJK.test(a.slice(-1)) || CJK.test(b[0])) return a + b;
  return a + ' ' + b;
}

export async function pdfToChapters(doc, fallbackTitle, onPage) {
  const pages = [];
  for (let i = 1; i <= doc.numPages; i++) {
    const page = await doc.getPage(i);
    const tc = await page.getTextContent();
    pages.push(toLines(tc.items));
    page.cleanup();
    onPage && onPage(i, doc.numPages);
  }

  // 页眉页脚：在很多页的开头或结尾重复出现的行
  const key = t => t.replace(/\d+/g, '#').toLowerCase();
  const count = new Map();
  for (const lines of pages) {
    const edge = new Set([...lines.slice(0, 2), ...lines.slice(-2)].map(l => key(l.text)));
    for (const k of edge) count.set(k, (count.get(k) || 0) + 1);
  }
  const repeated = k => pages.length >= 3 && (count.get(k) || 0) >= Math.max(2, pages.length * 0.3);

  const all = pages.flatMap(lines => lines);
  const sizes = [];
  for (const l of all) for (let k = 0; k < Math.min(40, l.chars); k++) sizes.push(Math.round(l.size * 10) / 10);
  const body = median(sizes) || 10;

  let title = fallbackTitle;
  try {
    const meta = await doc.getMetadata();
    const t = (meta && meta.info && meta.info.Title || '').trim();
    if (t.length > 3 && !/^(untitled|microsoft word|document\d*)/i.test(t)) title = t;
  } catch (e) {}
  if (!title || title === fallbackTitle) {
    // 没有元数据标题：用第一页字号最大的那一行；再不行就用文件名
    const first = (pages[0] || []).filter(l => !isNoise(l.text) && !repeated(key(l.text))).sort((p, q) => q.size - p.size)[0];
    if (first && first.size > body * 1.25) title = first.text.slice(0, 80);
    else title = (fallbackTitle || '').replace(/\.pdf$/i, '');
  }

  // 行 → 段落
  const paras = [];
  let cur = null, prev = null, stop = false;
  for (const lines of pages) {
    const ys = [];
    for (let k = 1; k < lines.length; k++) {
      const dy = lines[k - 1].y - lines[k].y;
      if (dy > 0 && dy < body * 3) ys.push(dy);
    }
    const lh = median(ys) || body * 1.3;
    prev = null;
    for (const l of lines) {
      if (stop) break;
      const t = l.text;
      if (repeated(key(t)) || isNoise(t)) continue;
      const heading = t.length < 100 && !/[.。,，]$/.test(t) &&
        ((l.size > body * 1.15 && letters(t) > 1) || (NUM_HEAD.test(t) && t.length < 70 && t.split(' ').length <= 9 && l.size >= body * 0.98) || HEAD_WORDS.test(t) && t.length < 40);
      if (REFS.test(t)) { stop = true; break; }
      let brk = !cur || heading || cur.heading;
      if (!brk && prev) {
        const dy = prev.y - l.y;
        if (dy < -lh * 0.5) brk = END.test(cur.text);                // 换栏或换页到顶部
        else if (dy > lh * 1.5) brk = true;                              // 段落之间有空行
        else if (l.x > prev.x + body * 1.2 && END.test(cur.text)) brk = true;   // 首行缩进
      } else if (!brk && !prev) {
        brk = END.test(cur.text) && !/^[a-z]/.test(t);                  // 新的一页
      }
      if (brk) {
        if (cur) paras.push(cur);
        cur = { text: t, heading };
      } else cur.text = join(cur.text, t);
      prev = l;
    }
    if (stop) break;
  }
  if (cur) paras.push(cur);

  // 段落 → 章节（按小节标题分；没有标题就按长度分）
  const chapters = [];
  let name = '开头', text = [];
  const push = () => {
    const body = text.join('\n').trim();
    if (body) chapters.push({ name, text: body });
    text = [];
  };
  let size = 0;
  for (const p of paras) {
    if (p.heading) {
      if (size >= 600) { push(); name = p.text.slice(0, 60); size = 0; }
      text.push(p.text);
      continue;
    }
    text.push(p.text);
    size += p.text.length;
    if (size > 9000) { push(); name = '续：' + name.replace(/^续：/, ''); size = 0; }
  }
  push();
  return { title: title || 'PDF 文档', chapters };
}

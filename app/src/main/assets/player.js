// 听页 Safari 书签：在小说网页里用云端复刻男声朗读。CFG 由听页 App 生成时写入。
(() => {
  const CFG = {};
  const W = window, D = document;
  if (W.__tingye) { if (W.__tingye.show) W.__tingye.show(); return; }

  // ---------- 正文提取 ----------
  const SKIP = /^(SCRIPT|STYLE|NOSCRIPT|IFRAME|SVG|BUTTON|SELECT|FORM|INS|AUDIO|VIDEO|TEMPLATE|ASIDE|NAV|FOOTER|SUP|TABLE|INPUT|TEXTAREA|FIGURE|FIGCAPTION|PRE|CANVAS|IMG|PICTURE|HEADER)$/;
  const ADS = /(^|\s)(gadblock|adblock|ad|ads|advert|adsbygoogle|trc_related_container|foot-nav|noprint|mw-editsection|tingye-host|navbox|infobox|toc|mw-references-wrap|reflist|references|footnotes?|ltx_bibliography|ltx_bibitem|ltx_note|ltx_figure|ltx_table|ltx_tag_equation|share|social|breadcrumbs?|related|comments?|cookie)(\s|$)/i;
  const MATH = /(^|\s)(ltx_Math|ltx_equation|ltx_equationgroup|MathJax|MathJax_Display|MathJax_Preview|katex|katex-display|mwe-math-element|math)(\s|$)/i;
  const FORMULA = '\u2063';
  const BLOCK = /^(P|DIV|H[1-6]|LI|SECTION|ARTICLE|BLOCKQUOTE|DD|DT|PRE|UL|OL|MAIN)$/;
  const NAV = /^(上一[章页頁节節]|下一[章页頁节節]|返回(目[录錄]|[书書]页|列表|首页)?|目[录錄]|章[节節]目[录錄]|章[节節]列表|加入[书書][签簽]|[书書][签簽]|投推荐票|上一章目[录錄]下一章)$/;
  const JUNK = /^(?:[请請]收藏|本章未完|未完待[續续]|[（(]?本章完|[觉覺]得本[书書]|手[机機][阅閱][读讀]|最新[网網]址|[记記]住本站|[點点][擊击]下一[页頁]|[温溫]馨提示|友情提示|[本小]站提示)/;
  const NOTICE = /(加入[书書]架|加入[书書][签簽]|避免下次找不到|[请請][记記]得收藏|收藏本站|本站域名|[请請]{0,1}[记記]住[本我]站|[换換]源|[阅閱][读讀]最新章[节節])/;
  const SEL = ['#chapterWarp .content', '.chapter-content .content', '#chapterWarp', '.chapter-content', '#content', '#chaptercontent', '#booktxt', '#booktext', '#BookText', '#BookContent', '#htmlContent', '#novelcontent', '.novelcontent', '#nr1', '#acontent', '#TextContent', '.txtnav', '#txt', '.read-txt', '#cont-body', '#txtcontent', '#read_content', '#readcontent', '#text-content', '.read-content', '.readcontent', '.book-content', '.entry-content', '.chapter-body', '.mw-parser-output', 'article', 'main'];

  function walk(n, out) {
    if (n.nodeType === 3) { out.push(n.data); return; }
    if (n.nodeType !== 1) return;
    const t = n.tagName.toUpperCase();
    if (t === 'MATH' || t === 'MJX-CONTAINER') { out.push(FORMULA); return; }
    if (SKIP.test(t) || n.hidden) return;
    const cls = typeof n.className === 'string' ? n.className : '';
    if (MATH.test(cls)) { out.push(FORMULA); return; }
    if (ADS.test(cls) || /display:\s*none|visibility:\s*hidden/i.test(n.getAttribute('style') || '')) return;
    if (t === 'BR' || t === 'HR') { out.push('\n'); return; }
    const blk = BLOCK.test(t);
    if (blk) out.push('\n');
    for (const c of n.childNodes) walk(c, out);
    if (blk) out.push('\n');
  }
  function lines(el) {
    const out = [];
    walk(el, out);
    let raw = out.join('').split('\n')
      .map(s => s.replace(/\u2063+/g, m => /[\u4e00-\u9fff]/.test(s) ? '（公式）' : ' (formula) ').replace(/\(\s*(（公式）|\(formula\))\s*\)/g, '$1'))
      .map(s => s.replace(/[\u00a0\u3000\t ]+/g, ' ').replace(/[\u200b\ufeff]/g, '').trim())
      .filter(Boolean);
    // 章末的“温馨提示：加入书架…”以及它后面的内容都不读（出现在页面后半部分时）
    const MARK = /[温溫]馨提示|[请請]?[记記]得(?:加入|收藏)[书書]架|避免下次找不到|[（(]?本章完[)）]?$/;
    for (let i = 0; i < raw.length; i++) {
      const at = raw[i].search(MARK);
      if (at < 0 || i < raw.length * 0.5) continue;
      const before = raw[i].slice(0, at).trim();
      raw = raw.slice(0, i);
      if (before.length > 10) raw.push(before);
      break;
    }
    const all = raw
      .filter(s => !NAV.test(s.replace(/[\s|｜<>«»→←]/g, '')) && !(s.length < 80 && (JUNK.test(s) || NOTICE.test(s))) && !(s.length < 60 && /(https?:\/\/|www\.)\S+/i.test(s)) && /[\p{L}\p{N}]/u.test(s))
      // 网站的菜单行，比如“联系我们 | 设置 | 章节报错”
      .filter(s => { const parts = s.split(/\s*[|｜]\s*/); return !(parts.length >= 2 && parts.every(x => x.length <= 8)); });
    // 论文读到参考文献就停
    const end = all.findIndex((s, i) => i > 2 && /^(?:[0-9IVX]+\.?\s*)?(references|bibliography|works cited|参考文献|參考文獻|引用文献)$/i.test(s.trim()));
    return end > 0 ? all.slice(0, end) : all;
  }
  const len = el => (el.textContent || '').replace(/\s/g, '').length;
  // 找正文容器：先认常见网站的写法，再按“段落文字最集中”的规则打分（适合论文、百科、博客、新闻）。
  function pick(d) {
    for (const s of SEL) {
      const e = d.querySelector(s);
      if (e && len(e) > 150) return e;
    }
    const score = new Map();
    const add = (e, v) => { if (e && e !== d.documentElement) score.set(e, (score.get(e) || 0) + v); };
    for (const p of d.querySelectorAll('p,blockquote,li,dd')) {
      const t = len(p);
      if (t < 25) continue;
      const v = 1 + Math.min(3, t / 100) + ((p.textContent || '').match(/[，,。.；;！？!?]/g) || []).length * 0.25;
      add(p.parentElement, v);
      add(p.parentElement && p.parentElement.parentElement, v / 2);
      add(p.parentElement && p.parentElement.parentElement && p.parentElement.parentElement.parentElement, v / 4);
    }
    // 没有 <p> 的老式小说站：文字直接放在 div 里，用换行分段
    for (const e of d.querySelectorAll('div,td,section')) {
      let t = 0;
      for (const c of e.childNodes) if (c.nodeType === 3) t += c.data.trim().length;
      if (t > 60) add(e, t / 60);
    }
    let best = null, top = 0;
    for (const [e, v] of score) {
      const links = [...e.querySelectorAll('a')].reduce((n, a) => n + len(a), 0);
      const real = v * (1 - Math.min(0.9, links / Math.max(1, len(e))));
      if (real > top) { top = real; best = e; }
    }
    return best && len(best) > 60 ? best : d.body;
  }
  function titleOf(d) {
    const h = d.querySelector('h1');
    let t = (h ? h.textContent : '') || (d.title || '').split(/[_|\-–—]/)[0];
    return cleanTitle(t.replace(/\s+/g, ' ').replace(/[（(]\s*\d+\s*\/\s*\d+\s*[）)]\s*$/, '').trim()).slice(0, 80);
  }
  // 标题去掉空格和标点后比较（正文开头常常把标题再写一遍，标点、空格会略有不同）
  const tkey = s => String(s || '').replace(/[\s\p{P}\p{S}]/gu, '');
  // text 以标题开头时，返回去掉标题后剩下的正文（可能为空）；不是以标题开头返回 null
  function afterTitle(text, title) {
    const k = [...tkey(title)];
    if (k.length < 2 || !tkey(text).startsWith(k.join(''))) return null;
    const chars = [...text];
    let i = 0, n = 0;
    for (; i < chars.length && n < k.length; i++) if (tkey(chars[i])) n++;
    let rest = chars.slice(i).join('').replace(/^[\s、，,：:。.．!！\-—–_|｜·•]+/, '');
    if (/^[（(]?\s*\d+\s*\/\s*\d+\s*[)）]?\s*$/.test(rest) || !/[\p{L}\p{N}]/u.test(rest)) rest = '';
    return rest;
  }
  const subBase = u => u.replace(/(_\d+)_\d+\.html$/, '$1.html');
  const subNum = u => Number((u.match(/_\d+_(\d+)\.html$/) || [0, 1])[1]);
  function nav(d, url) {
    let page = null, chap = null;
    for (const a of d.querySelectorAll('a[href]')) {
      let u;
      try { u = new URL(a.getAttribute('href'), url); } catch { continue; }
      if (u.origin !== location.origin || /^javascript:/i.test(u.href)) continue;
      u.hash = '';
      const href = u.href, text = (a.textContent || '').replace(/[\s<>›»→←«‹]/g, '');
      if (href === url) continue;
      if (!page && subBase(href) === subBase(url) && /_\d+_\d+\.html$/.test(href) && subNum(href) > subNum(url)) page = href;
      else if (!page && /^(下一[页頁]|下[页頁]|nextpage)$/i.test(text)) page = href;
      else if (!chap && /^(下一[章回节節]|下章|nextchapter|next)$/i.test(text)) chap = href;
    }
    if (chap && subBase(chap) === subBase(url)) { page = page || chap; chap = null; }
    return { page, chap };
  }
  async function getDoc(u) {
    let r;
    try { r = await fetch(u, { credentials: 'include' }); } catch { throw Error('读取网页失败，请检查网络'); }
    if (!r.ok) throw Error('读取网页失败（' + r.status + '）');
    const buf = await r.arrayBuffer();
    let cs = ((r.headers.get('content-type') || '').match(/charset=["']?([\w-]+)/i) || [])[1];
    if (!cs) cs = (new TextDecoder('ascii').decode(buf.slice(0, 4000)).match(/charset=["']?([\w-]+)/i) || [])[1];
    cs = (cs || 'utf-8').toLowerCase();
    if (/^gb/.test(cs)) cs = 'gb18030';
    let html;
    try { html = new TextDecoder(cs).decode(buf); } catch { html = new TextDecoder().decode(buf); }
    return new DOMParser().parseFromString(html, 'text/html');
  }
  async function chapter(url, d) {
    if (/^tingye-book:/.test(url) && typeof localChapter === 'function') return localChapter(url);
    d = d || await getDoc(url);
    const title = titleOf(d);
    let ps = lines(pick(d));
    let { page, chap } = nav(d, url);
    const seen = new Set([url]);
    while (page && !seen.has(page) && seen.size < 12) {
      const d2 = await getDoc(page);
      const t2 = titleOf(d2);
      if (title && t2 && t2 !== title) { chap = chap || page; break; }
      seen.add(page);
      ps = ps.concat(lines(pick(d2)));
      const n = nav(d2, page);
      page = n.page;
      chap = n.chap || chap;
    }
    const flat = s => s.replace(/\s/g, '');
    // 分页时相邻两页重复的那一段去掉；短句（比如两个人都说“嗯。”）是正文，不去
    ps = ps.filter((p, i) => !i || flat(p).length < 16 || flat(p) !== flat(ps[i - 1]));
    // 只有标题、没有正文的开头段落去掉；标题后面接着正文的段落保留
    while (ps.length && afterTitle(ps[0], title) === '') ps.shift();
    if (!ps.length) throw Error('这一页没有找到正文');
    return { url, title, ps, next: chap };
  }

  // ---------- 分段 ----------
  function clean(s) {
    return s.replace(/【([^】]*)】/g, '，$1，').replace(/https?:\/\/\S+/gi, '')
      .replace(/\s*\[(?:\d+(?:\s*[,，–—-]\s*\d+)*|[a-z]|citation needed|需要[^\]]{0,8})\]/gi, '')
      .replace(/\(\s*(?:\d+(?:\s*[,，–-]\s*\d+)*)\s*\)(?=[\s.,;。，；]|$)/g, '')
      .replace(/[﹏─_=*~#^<>]/g, '').replace(/\.{3,}|…+/g, '……').trim();
  }
  // 分段：尽量整段打包（首段短、之后越来越长），每段记录各自原文段落的位置，方便跟读高亮。
  function sentences(text) {
    const out = [], re = /[。！？!?；;…]+[”’」』）)"']*|\.(?=["')\]]?\s+["'(\[]?[A-Z0-9\u4e00-\u9fff])|\.["')\]]?$/g;
    let last = 0, m;
    while ((m = re.exec(text))) {
      const end = m.index + m[0].length;
      out.push(text.slice(last, end));
      last = end;
    }
    if (last < text.length) out.push(text.slice(last));
    return out.map(x => x.trim()).filter(Boolean);
  }
  function plan(ch) {
    // 电脑合成比云端慢，开头几段切短一点，先出声音
    const out = [], LIM = CFG.engine === 'pc' ? [40, 100, 200, 300] : [80, 200, 400];
    const limit = () => LIM[Math.min(out.length, LIM.length - 1)];
    // 英文一个字母比一个汉字读得快，按“读的时长”估算长度
    const wl = t => { let n = 0; for (const c of t) n += /[\u3000-\u9fff\uff00-\uffef]/.test(c) ? 1 : 0.4; return n; };
    let cur = '', spans = [];
    const push = () => { if (cur) out.push({ t: cur, p: spans.map(x => x.p), spans }); cur = ''; spans = []; };
    const add = (s, p) => {
      const last = spans[spans.length - 1];
      if (last && last.p === p) { cur += s; last.b = cur.length; }
      else { if (cur) cur += '\n'; spans.push({ p, a: cur.length, b: cur.length + s.length }); cur += s; }
    };
    // 标题读一遍；正文开头如果把标题又写了一遍，只跳过重复的标题，后面的正文照读
    const all = ch.ps.map((t, i) => [t, i]);
    for (let i = 0; i < Math.min(2, all.length); i++) {
      const rest = afterTitle(all[i][0], ch.title);
      if (rest !== null) { all[i][0] = rest; break; }
    }
    if (ch.title && /[\p{L}\p{N}]/u.test(ch.title)) all.unshift([ch.title, -1]);
    for (const [raw, p] of all) {
      const text = clean(raw);
      if (!text || !/[\p{L}\p{N}]/u.test(text)) continue;
      if (cur && wl(cur) + 1 + wl(text) <= limit()) { add(text, p); continue; }
      for (let s of sentences(text)) {
        s = s.trim();
        while (wl(s) > limit() && s.length > 30) {
          push();
          let k = s.slice(0, limit()).search(/[，,、：:；;](?=[^，,、：:；;]*$)/);
          if (k < 15) k = s.slice(0, limit()).lastIndexOf(' ');
          if (k < 15) k = limit() - 1;
          add(s.slice(0, k + 1), p); push();
          s = s.slice(k + 1).trim();
        }
        if (!s) continue;
        if (cur && wl(cur) + 1 + wl(s) > limit()) push();
        add(s, p);
      }
    }
    push();
    // 角色声音：认人名，给每段标上引号里是谁在说话
    const paras = all.map(([raw, p]) => [clean(raw), p]).filter(x => x[0]);
    const names = learnNames(paras.filter(x => x[1] >= 0).map(x => x[0]), knownNames(ch));
    ch.names = names;
    ch.scan = markWho(paras, out, names);
    return out;
  }

  // ---------- 共用：对话拆分、发音词典、角色识别（Safari 书签、安卓、iPhone App 都用这一份） ----------
  const OPEN = '“「『', CLOSE = '”」』';
  const letters = t => String(t || '').replace(/[^\p{L}\p{N}]/gu, '').length;
  // 引号里是名词、称呼、强调的词（叫做“天下第一剑”、所谓的“规矩”、写着“禁止入内”），不是有人在说话
  const TERM_BEFORE = /(?:的|是|叫|叫做|称为|称作|名为|名叫|号称|所谓|写着|印着|刻着|标着|这个|那个|这种|那种|一个|一种|两个字|几个字|个字)\s*$/;
  const isTerm = (inside, pre) => !/[。！？!?…，,、～~—；;：:]/.test(inside) && letters(inside) <= 12 && TERM_BEFORE.test(pre);
  // 章节名只有章号（或章号写了两遍）时只留一次：「第二章」「第218章 第218章」→ 章号；有副标题的不动
  const TITLE_RE = /^(第\s*[一二三四五六七八九十百千万零〇两兩\d０-９]+\s*[章回集部节節卷话話])\s*[:：、.．\s]*(.*)$/;
  function cleanTitle(t) {
    t = String(t || '').trim();
    const u = t.match(TITLE_RE);
    if (!u) return t;
    const K = x => x.replace(/[\s:：、.．，,·]/g, '');
    let rest = u[2].trim(), dup = false;
    const again = rest.match(TITLE_RE);
    if (again && K(again[1]) === K(u[1])) { rest = again[2].trim(); dup = true; }
    if (!rest || K(rest) === K(u[1])) return u[1];
    return dup ? u[1] + ' ' + rest : t;
  }
  // 一章的指纹：同一章再打开、重新排版时，人物台词次数不会再加一遍
  function chKey(t) { t = String(t || ''); let h = 5381; for (let i = 0; i < t.length; i++) h = (Math.imul(h, 33) + t.charCodeAt(i)) | 0; return (h >>> 0).toString(36) + '.' + t.length.toString(36); }
  function addCount(cnt, seen, key, count) {
    if (seen.includes(key)) return false;
    seen.push(key);
    if (seen.length > 500) seen.splice(0, seen.length - 500);
    for (const [n, c] of count) cnt[n] = (cnt[n] || 0) + c;
    return true;
  }

  // 旁白和引号里的对话分开。who[k] 是本段第 k 个前引号的说话人，lead 是本段开头还在引号里时的说话人；
  // pick(说话人) 返回声音。没有 who 时，对话都用 dlg。
  function turns(text, narr, dlg, who, pick, lead) {
    if ((!dlg || dlg === narr) && !who) return [{ voice: narr, text }];
    // 这一段如果先遇到后引号，说明是从上一段没说完的对话中间开始的
    let inQ = false;
    for (const c of text) { if (OPEN.includes(c)) break; if (CLOSE.includes(c)) { inQ = true; break; } }
    const out = [];
    let cur = '', before = '', pre = '', k = -1, spk = lead, depth = inQ ? 1 : 0;
    const flush = q => {
      const t = cur;
      cur = '';
      if (!t.trim()) return;
      const last = out[out.length - 1];
      if (!letters(t)) { if (last) last.text += t; else cur = t; return; }
      // 引号里是一个词（比如 所谓的“修炼”）时还是旁白读；是一句话、或者前面是冒号时用对话声音
      const said = !isTerm(t.slice(1, -1), pre) && (letters(t) >= 6 || /[。！？!?…，,、～~—]/.test(t.slice(1)) || !before || /[：:，,。！？!?]/.test(before));
      const voice = q && said ? (who ? pick(spk) : dlg) : narr;
      if (last && last.voice === voice) last.text += t;
      else out.push({ voice, text: t });
    };
    for (const c of text) {
      if (OPEN.includes(c)) {
        // 引号里又套引号时：说话人不变，也不在这里断开
        if (depth === 0) {
          const prev = (cur || (out.length ? out[out.length - 1].text : '')).trim();
          before = prev.slice(-1); pre = prev.slice(-8);
          flush(false);
          if (who) spk = who[k + 1];
        }
        k++; depth++;
        inQ = true; cur += c; continue;
      }
      if (CLOSE.includes(c)) {
        cur += c;
        if (depth > 0) depth--;
        if (depth === 0) { flush(inQ); inQ = false; }
        continue;
      }
      cur += c;
    }
    flush(inQ);
    return out.length ? out : [{ voice: narr, text }];
  }

  // 云端模型会把 [ ]、( )、<…> 里的字当成语气指令，不读出来；送去合成前把这些括号换成逗号停顿。
  // （不用后行断言，旧版 iOS 的 Safari 不支持）
  function sayable(t) {
    return String(t || '')
      .replace(/[[\]{}<>()]/g, ', ').replace(/[［］【】〔〕〖〗｛｝＜＞（）]/g, '，')
      .replace(/[ \t]+,/g, ',').replace(/([，,])(?:[ \t]*[，,])+/g, '$1').replace(/, {2,}/g, ', ')
      .replace(/([、。！!？?；;：:…“‘「『\n])[ \t]*[，,][ \t]*/g, '$1')
      .replace(/[ \t]*[，,][ \t]*([、。.！!？?；;：:…”’」』\n])/g, '$1')
      .replace(/^[\s，,]+|[\s，,]+$/g, '');
  }

  // ---------- 发音词典：合成前把容易读错的词换成同音字（只影响声音，页面上的字不变） ----------
  const DICT0 = [['单于', '蝉于'], ['單于', '蟬于'], ['尉迟', '玉迟'], ['尉遲', '玉遲'], ['万俟', '莫其'], ['萬俟', '莫其'], ['澹台', '谈台'], ['澹臺', '談臺'], ['酆都', '丰都']];
  function dictList(...lists) {
    const m = new Map();
    for (const l of lists) for (const e of l || []) if (e && e[0] && e[1] !== undefined) m.set(String(e[0]), String(e[1]));
    return [...m].filter(e => e[0] !== e[1]).sort((a, b) => b[0].length - a[0].length);
  }
  function applyDict(t, list) {
    if (!list || !list.length) return t;
    // 一次扫过去，长词优先，换上去的字不会再被换
    let out = '';
    for (let i = 0; i < t.length;) {
      const e = list.find(x => t.startsWith(x[0], i));
      if (e) { out += e[1]; i += e[0].length; } else out += t[i++];
    }
    return out;
  }

  // ---------- 角色识别（规则版） ----------
  // 人名：小句开头反复出现的 2–4 个字；说话人：对话前面或紧跟在后面的人名（或“他/她”）。
  const R_SPLIT = /[，。！？；：、“”「」『』‘’（）()…—\s,.!?;:]+/;
  const R_SAY = /[说說道问問答喊叫吼嚷骂罵笑叹歎嘆哼喝]|嘀咕|开口|開口|回答|解释|解釋|补充|補充|提醒|低语|低語|喃喃|嘟囔|呵斥|传音|傳音|出声|出聲|接话|接話|插嘴|附和|点头|點頭|摇头|搖頭/;
  const R_BAD = /[的了着著过過是在就都也还還又很不没沒这這那哪们們我你他她它么麼什怎吗嗎呢吧啊呀把被让讓给給从從向往对對为為而且但如若虽雖然因所此其之已经經要会會能得地个個些每各几幾两兩众眾说說问問看听聽]/;
  const R_START = /^[一二三四五六七八九十百千几幾每各此某只便却卻才已正又再也都就还還但而可不没沒很太最更好刚剛突忽顿頓立马馬似仿显顯当當于於随隨接然所因虽雖如若要会會能该該应應竟居终終总總先后後被把让讓给給对對向往从從在和与與同跟及以将將整全周四原果难難毕畢至甚何况況否今明昨现現外里裡远遠旁身眼心脸臉手头頭声聲空气氣时時片半良许許]/;
  const R_END = /[说說道问問答笑看听聽点點摇搖走站坐转轉回低轻輕冷沉皱皺叹嘆想心眼脸臉手头頭身也都就又还還便却卻才已正把被让讓给給向往对對在从從与與和一微缓緩慢猛急忽突顿頓]$/;
  const R_STOP = new Set('众人 眾人 大家 两人 兩人 二人 三人 对方 對方 自己 有人 那人 此人 这人 這人 其他 其中 所有 然后 然後 随后 隨後 接着 接著 于是 於是 只见 只見 只是 不过 不過 此时 此時 这时 這時 那时 那時 当时 當時 现在 現在 突然 忽然 顿时 頓時 立刻 马上 馬上 似乎 好像 仿佛 彷彿 显然 顯然 当然 當然 一边 一邊 一旁 身后 身後 眼前 心中 心里 心裡 脸上 臉上 声音 聲音 时间 時間 片刻 半晌 良久 许久 許久 全场 全場 四周 周围 周圍 原来 原來 果然 竟然 居然 难道 難道 终于 終於 刚才 剛才 之前 之后 之後 后来 後來 少顷 少頃 下一刻 下一秒 片刻后 片刻後 时候 時候 东西 東西 地方 事情 问题 問題 系统 系統 声音 聲音'.split(' '));
  const nameOk = k => !R_STOP.has(k) && !R_BAD.test(k) && !R_START.test(k) && !R_END.test(k);
  // known：这本书以前认出的人名（跨章节记住）
  function learnNames(ps, known) {
    const cnt = new Map(), say = new Map(), good = new Set(known || []);
    for (const p of ps) for (const cl of p.split(R_SPLIT)) {
      const m = /^[一-鿿]{2,}/.exec(cl);
      if (!m) continue;
      // 带“说/问”的小句，或者有对话的段落里，出现两次就算
      const s = m[0], verb = R_SAY.test(cl) || /[“「『]/.test(p);
      for (let n = 2; n <= Math.min(4, s.length); n++) {
        const k = s.slice(0, n);
        if (!nameOk(k) && !good.has(k)) continue;
        cnt.set(k, (cnt.get(k) || 0) + 1);
        if (verb) say.set(k, (say.get(k) || 0) + 1);
      }
    }
    const cand = [...new Set([...cnt.keys()].filter(k => cnt.get(k) >= 3 || (cnt.get(k) >= 2 && say.get(k))).concat([...good]))];
    const out = [];
    for (const k of cand.sort((a, b) => a.length - b.length)) {
      const c = cnt.get(k) || 0;
      // “李天”后面几乎总跟“阳”时，名字是“李天阳”
      if (!good.has(k) && cand.some(x => x.length === k.length + 1 && x.startsWith(k) && (cnt.get(x) || 0) >= 0.6 * c)) continue;
      // 更短的名字已经认出来了（“夜林”），这个只是“名字+别的字”
      if (!good.has(k) && out.some(x => k.startsWith(x))) continue;
      out.push(k);
    }
    return out;
  }
  const FEMALE = /[雪婷娜丽麗琳娟芳燕霞玲萍梅兰蘭莉莹瑩颖穎媛嫣婉瑶瑤妍雯菲倩晴欣怡悦悅蓉薇璐露茹静靜淑惠秀娥姝姬嫦妮婕姗姍珊琪曼黛凤鳳玥彤涵萱馨蕾洁潔姐妹娘妃后桃杏莲蓮荷菊翠珠环環钗釵鸾鸞丹妙柔蝶甜依伊灵靈儿兒嫂婶嬸姨]$/;
  // ps：本章段落（已整理过的文字）。返回每段里每个前引号的说话人：人名、'?m'/'?f'（只知道是他/她）或 ''（不知道）
  function roleScan(ps, names) {
    const byLen = [...names].sort((a, b) => b.length - a.length);
    // 一段文字里最先出现的人名或“他/她”
    const first = s => {
      let best = '', at = 1e9;
      for (const n of byLen) { const i = s.indexOf(n); if (i >= 0 && i < at) { at = i; best = n; } }
      const j = s.search(/[他她]/);
      if (j >= 0 && j < at) return s[j] === '她' ? '?f' : '?m';
      return best;
    };
    const spk = [], votes = new Map(), count = new Map();
    let prev1 = '', prev2 = '';
    for (const p of ps) {
      const qs = [];
      for (let k = 0; k < p.length; k++) {
        if (OPEN.includes(p[k])) qs.push({ a: k, b: -1, inner: qs.length > 0 && qs[qs.length - 1].b < 0 });
        else if (CLOSE.includes(p[k])) { for (let j = qs.length - 1; j >= 0; j--) if (qs[j].b < 0) { qs[j].b = k; break; } }
      }
      for (const q of qs) if (q.b < 0) q.b = p.length;
      const res = [];
      let last = '', prevEnd = 0, main = '';
      let outside = '', dep = 0;
      for (const ch of p) { if (OPEN.includes(ch)) dep++; else if (CLOSE.includes(ch)) dep = Math.max(0, dep - 1); else if (!dep) outside += ch; }
      const pure = qs.length > 0 && letters(outside) === 0;
      for (let j = 0; j < qs.length; j++) {
        const q = qs[j];
        if (q.inner) { res.push(last); continue; }
        const inside = p.slice(q.a + 1, q.b);
        let pre = p.slice(prevEnd, q.a);
        const cut = Math.max(pre.search(/[。！？!?…；;\n][^。！？!?…；;\n]*$/), -1);
        if (cut >= 0) pre = pre.slice(cut + 1);
        const said = !isTerm(inside, pre) && (letters(inside) >= 6 || /[。！？!?…，,、～~—]/.test(inside) || !pre.trim() || /[：:，,。！？!?]\s*$/.test(pre));
        if (!said) { res.push(''); prevEnd = q.b + 1; continue; }
        let post = p.slice(q.b + 1);
        const stop = post.search(/[。！？!?…；;“「『\n]/);
        if (stop >= 0) post = post.slice(0, stop);
        let who = letters(pre) ? first(pre) : '';
        if (!who && letters(post)) who = first(post);
        if (!who && last) who = last;
        if (!who && pure && prev1 && prev2 && prev1[0] !== '?' && prev2[0] !== '?' && prev1 !== prev2) who = prev2;
        if (who && who[0] !== '?') {
          count.set(who, (count.get(who) || 0) + 1);
          const ctx = (pre + post).replace(who, '');
          const v = votes.get(who) || [0, 0];
          // 只看小句开头的“他/她”（“看着他”里的“他”不算）
          const f = /(^|[，,。！？；：:])\s*她/.test(ctx), m = /(^|[，,。！？；：:])\s*他/.test(ctx);
          if (f && !m) v[1]++; else if (m && !f) v[0]++;
          votes.set(who, v);
        }
        res.push(who);
        last = who;
        if (!main) main = who;
        prevEnd = q.b + 1;
      }
      if (!qs.length) { prev1 = prev2 = ''; } else if (main) { prev2 = prev1; prev1 = main; }
      spk.push(res);
    }
    const gender = {};
    for (const [n] of count) { const v = votes.get(n) || [0, 0]; gender[n] = v[1] > v[0] ? 'f' : v[0] > v[1] ? 'm' : FEMALE.test(n) ? 'f' : 'm'; }
    return { spk, gender, count };
  }

  // 这本书以前认出的人名；各平台在启动时换成自己的读取方法
  let knownNames = () => [];

  // ---------- 说话人 → 声音 ----------
  // R = { on, map:{人名:声音ID}, gender:{人名:'m'|'f'}, voices:[{id,title}], narr, dlg }
  const vSex = t => /英文|English/i.test(t) ? 'x' : /女|少女|御姐|萝莉|蘿莉|姐|妹|娘|妈|媽|阿姨|奶奶|婆/.test(t) ? 'f' : /男|少年|大叔|老人|爷|爺|叔|哥|弟|爸|父|老者|青年/.test(t) ? 'm' : 'n';
  function rolePool(R, sex) {
    const vs = (R.voices || []).filter(v => v.id && v.id !== R.narr);
    const g = vs.filter(v => vSex(v.title || '') === sex);
    return g.length ? g : vs.filter(v => vSex(v.title || '') === 'n');
  }
  function roleVoice(R, who) {
    const dflt = R.dlg || R.narr;
    if (!who) return dflt;
    if (who === '?m') return dflt;
    if (who === '?f') { const f = rolePool(R, 'f'); return f.length ? f[0].id : dflt; }
    const have = R.map[who];
    if (have && (have === R.narr || have === R.dlg || (R.voices || []).some(v => v.id === have))) return have;
    // 新人物：按性别挑用得最少的声音，记下来
    const pool = rolePool(R, (R.gender && R.gender[who]) || 'm');
    if (!pool.length) return dflt;
    const used = new Map();
    for (const k in R.map) used.set(R.map[k], (used.get(R.map[k]) || 0) + 1);
    let best = pool[0];
    for (const v of pool) if ((used.get(v.id) || 0) < (used.get(best.id) || 0)) best = v;
    R.map[who] = best.id;
    R.dirty = true;
    return best.id;
  }
  // 一段要读的文字 → 要合成的片段 [{voice, text}]（已套发音词典、去掉会被当成指令的括号）
  // opt = { narr, dlg, dict, R, who, lead }
  function speakParts(text, opt) {
    const dlg = opt.dlg && opt.dlg !== opt.narr ? opt.dlg : '';
    const useRoles = opt.R && opt.R.on && opt.who;
    const t = useRoles ? turns(text, opt.narr, dlg, opt.who, w => roleVoice(opt.R, w), opt.lead) : dlg ? turns(text, opt.narr, dlg) : [{ voice: opt.narr, text }];
    const out = [];
    for (const x of t) {
      const s = sayable(applyDict(x.text, opt.dict));
      if (!letters(s)) continue;
      const last = out[out.length - 1];
      if (last && last.voice === x.voice) last.text += s;
      else out.push({ voice: x.voice, text: s });
    }
    return out;
  }
  // 给一章的分段标上每个前引号的说话人：c.who（数组）、c.lead（开头还在引号里时的说话人）
  // paras：plan 里用的段落 [文字, 段号]；chunks：plan 的输出（spans 里记着每段文字的位置）
  function markWho(paras, chunks, names) {
    const texts = paras.filter(x => x[1] >= 0).map(x => x[0]);
    const scan = roleScan(texts, names);
    const byP = new Map();
    paras.filter(x => x[1] >= 0).forEach((x, i) => byP.set(x[1], scan.spk[i]));
    const used = new Map(), depth = new Map();
    for (const c of chunks) {
      c.who = []; c.lead = '';
      c.spans.forEach((sp, j) => {
        const list = byP.get(sp.p) || [];
        const s = c.t.slice(sp.a, sp.b);
        const n0 = used.get(sp.p) || 0;
        if (j === 0 && (depth.get(sp.p) || 0) > 0 && n0 > 0) c.lead = list[n0 - 1] || '';
        let n = n0, d = depth.get(sp.p) || 0;
        for (const ch of s) {
          if (OPEN.includes(ch)) { c.who.push(list[n] === undefined ? '' : list[n]); n++; d++; }
          else if (CLOSE.includes(ch)) d = Math.max(0, d - 1);
        }
        used.set(sp.p, n); depth.set(sp.p, d);
      });
    }
    return scan;
  }
  // ---------- “⋯”菜单：锁屏模式（大按钮、防误触）、角色声音、发音词典（平时收着，不占地方） ----------
  // api: toggle() skip(n) info()→{title,pos,left,playing} roles()→{ok,on,people,voices,why}
  //      setRolesOn(b) setRole(name,id) dict()→[[词,读成]] setDict(list) box()→正文容器
  //      可选：offline {label(), start(ask)}；items() 自定义菜单行；pages {名字: ()=>({title, html})}；act(名字, 按钮)
  function makeMore(api) {
    const host = D.createElement('div');
    host.className = 'tingye-host';
    host.style.cssText = 'position:fixed;left:0;top:0;right:0;bottom:0;z-index:2147483647;display:none';
    const root = host.attachShadow({ mode: 'open' });
    root.innerHTML = '<style>' +
      ':host{font:15px/1.45 -apple-system,system-ui,sans-serif;color:#f3f3f5}*{box-sizing:border-box}' +
      'button,select{font:inherit;color:inherit;background:#222731;border:0;border-radius:12px;-webkit-tap-highlight-color:transparent}button:active{opacity:.6}' +
      '.bg{position:absolute;inset:0;background:rgba(5,8,14,.5);-webkit-backdrop-filter:blur(6px);backdrop-filter:blur(6px)}' +
      '.sh{position:absolute;left:0;right:0;bottom:0;max-height:80vh;overflow:auto;background:#171b23;border-radius:22px 22px 0 0;padding:10px 16px calc(18px + env(safe-area-inset-bottom));border-top:1px solid #2b303b;animation:up .22s ease-out}' +
      '.sh:before{content:"";display:block;width:38px;height:5px;border-radius:3px;background:#3a3f4b;margin:0 auto 10px}@keyframes up{from{transform:translateY(28px);opacity:.5}}@media (prefers-reduced-motion:reduce){.sh{animation:none}}' +
      '.pick{position:relative}.pick select{position:absolute;inset:0;width:100%;height:100%;max-width:none;opacity:0;-webkit-appearance:none;appearance:none}.pick .pv{font-weight:400;color:#b1b6c2;max-width:55%;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}.pick i{color:#6f7686;font-style:normal}.sec{color:#989fad;font-size:13px;margin:16px 4px 6px}' +
      '.hd{display:flex;align-items:center;gap:8px;margin-bottom:6px}.hd b{flex:1;font-size:17px}.hd button{background:none;color:#989fad;font-size:22px;padding:0 6px}' +
      '.list{background:#222731;border-radius:14px;overflow:hidden;margin-top:8px}' +
      '.it{display:flex;align-items:center;width:100%;text-align:left;padding:13px 14px;gap:10px;background:none;border-radius:0}.it+.it{border-top:1px solid #2d323d}.it span{flex:1}.it small{color:#989fad}.it i{color:#6f7686;font-style:normal}' +
      '.sw{flex:none;width:44px;height:26px;border-radius:13px;background:#3a3f4b;position:relative;transition:background .2s}.sw:after{content:"";position:absolute;top:3px;left:3px;width:20px;height:20px;border-radius:10px;background:#fff;transition:left .2s}.sw.on{background:#ff9b57}.sw.on:after{left:21px}' +
      '.tip{color:#989fad;font-size:13px;margin:10px 2px 0}.row{display:flex;align-items:center;gap:10px;padding:10px 14px}.row+.row,.row+.it,.it+.row{border-top:1px solid #2d323d}.row span{flex:1}.row small{color:#989fad}' +
      '.row select{padding:7px 8px;max-width:58%;background:#2d323d}.row .del,.row .x2{background:none;color:#989fad;font-size:15px;padding:4px 6px}.add{margin-top:10px;width:100%;padding:11px}' +
      '.gym{position:absolute;inset:0;background:#0d0f14;display:none;flex-direction:column;padding:calc(14px + env(safe-area-inset-top)) 14px calc(18px + env(safe-area-inset-bottom));user-select:none;-webkit-user-select:none;-webkit-touch-callout:none}[data-g="lock"]{touch-action:none}' +
      '.gt{display:flex;justify-content:space-between;gap:10px}.gt button{padding:12px 18px;font-size:17px}' +
      '.gti{text-align:center;font-size:20px;font-weight:650;margin:22px 8px 6px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}.gin{text-align:center;color:#989fad;font-size:16px}' +
      '.gm{flex:1;display:flex;gap:12px;align-items:stretch;margin:20px 0}.gm button{flex:1;font-size:44px;border-radius:22px}.gm .gp{flex:1.5;background:#ff9b57;color:#231908;font-size:64px}' +
      '.gh{text-align:center;color:#989fad;font-size:15px;min-height:22px}.locked .gm button,.locked [data-g="exit"]{opacity:.25}.locked [data-g="lock"]{background:#ff9b57;color:#231908}' +
      '</style><div class="bg"></div><div class="sh"></div>' +
      '<div class="gym"><div class="gt"><button data-g="exit">退出</button><button data-g="lock">锁定</button></div>' +
      '<div class="gti"></div><div class="gin"></div>' +
      '<div class="gm"><button data-g="back" aria-label="后退">«</button><button class="gp" data-g="play">▶</button><button data-g="fwd" aria-label="前进">»</button></div>' +
      '<div class="gh"></div></div>';
    const $ = s => root.querySelector(s);
    const sh = $('.sh'), bg = $('.bg'), gym = $('.gym');
    const esc = s => String(s).replace(/[&<>"']/g, c => '&#' + c.charCodeAt(0) + ';');
    const sw = on => '<i class="sw' + (on ? ' on' : '') + '"></i>';
    let page = '';
    // 放到最后，盖在播放条上面
    const front = () => { if (!host.isConnected || host.nextSibling) D.body.appendChild(host); host.style.display = ''; };
    const head = (t, back) => '<div class="hd">' + (back ? '<button data-m="' + back + '" aria-label="返回">‹</button>' : '') + '<b>' + esc(t) + '</b><button data-m="close" aria-label="关闭">×</button></div>';
    // 菜单行：{m, title, sub, on(开关时给 true/false)}
    function items() {
      if (api.items) return api.items();
      const r = api.roles(), d = api.dict(), out = [{ m: 'gym', title: api.gymName || '锁屏模式', sub: '大按钮，防误触' }];
      out.push({ m: 'roles', title: '角色声音', sub: !r.ok ? '暂时不能用' : r.on ? '开' : '关' });
      out.push({ m: 'dict', title: '发音词典', sub: d.length ? d.length + ' 个词' : '' });
      if (api.offline) out.push({ m: 'off', title: '离线下载', sub: api.offline.label(), id: 'off' });
      return out;
    }
    const rowHtml = x => '<button class="it" data-m="' + x.m + '"' + (x.id ? ' data-id="' + x.id + '"' : '') + '><span>' + esc(x.title) + (x.sub ? '<br><small>' + esc(x.sub) + '</small>' : '') + '</span>' + (x.on === undefined ? '<i>›</i>' : sw(x.on)) + '</button>';
    let curBack;
    function show(p, back) {
      page = p;
      curBack = back;
      front();
      gym.style.display = 'none';
      bg.style.display = sh.style.display = '';
      if (p === 'menu') {
        sh.innerHTML = head(api.title || '更多') + '<div class="list">' + items().map(rowHtml).join('') + '</div>';
      } else if (p === 'roles') {
        const r = api.roles();
        let h = head('角色声音', back === undefined ? 'menu' : back);
        if (!r.ok) h += '<div class="tip">' + esc(r.why) + '</div>';
        else {
          h += '<div class="list"><button class="it" data-m="rtog"><span>按人物换声音</span>' + sw(r.on) + '</button></div>';
          if (r.on) {
            // 同一个声音只列一次；标出哪个是旁白、哪个是对白声音
            const seen = new Set(), list = r.voices.filter(v => !seen.has(v.id) && seen.add(v.id));
            const tag = v => v.id === r.dlg ? ' · 对白' : v.id === r.narr ? ' · 旁白' : '';
            const opts = id => list.map(v => '<option value="' + esc(v.id) + '"' + (v.id === id ? ' selected' : '') + '>' + esc(v.title + tag(v)) + '</option>').join('');
            // 每行只显示「人名  音色 ›」；点一下用系统选单选（不会被别的更新打断）
            const name = id => { const v = list.find(x => x.id === id); return v ? v.title : '默认对白'; };
            h += r.people.length ? '<div class="sec">本书角色</div><div class="list">' + r.people.map(x => '<label class="row pick"><span>' + esc(x.name) + '</span><b class="pv">' + esc(name(x.voice)) + '</b><i>›</i><select data-n="' + esc(x.name) + '" aria-label="' + esc(x.name) + '的声音">' + opts(x.voice) + '</select></label>').join('') + '</div>' +
              '<div class="sec">其他人物</div><div class="list"><div class="row"><span>认不出是谁的对白</span><small>跟随默认对白' + (r.dlg && list.some(v => v.id === r.dlg) ? '（' + esc(name(r.dlg)) + '）' : '') + '</small></div></div>'
              : '<div class="tip">读到有对话的地方后，人物会出现在这里。</div>';
          }
        }
        sh.innerHTML = h;
      } else if (p === 'dict') {
        const d = api.dict();
        sh.innerHTML = head('发音词典', back === undefined ? 'menu' : back) +
          (d.length ? '<div class="list">' + d.map(([a, b], i) => '<div class="row"><span>' + esc(a) + ' → ' + esc(b) + '</span><button class="del" data-del="' + i + '" aria-label="删除">删除</button></div>').join('') + '</div>' : '') +
          '<button class="add" data-m="dadd">＋ 添加</button><div class="tip">也可以在正文里选中读错的字。</div>';
      } else if (api.pages && api.pages[p]) {
        const x = api.pages[p]();
        sh.innerHTML = head(x.title, x.back === undefined ? 'menu' : x.back) + x.html;
      }
    }
    function close() { host.style.display = 'none'; page = ''; release(); }
    // 问一句话（iPhone App 里用 App 自己的弹窗）
    const ask1 = (m, d) => api.prompt ? api.prompt(m, d) : Promise.resolve(prompt(m, d));
    async function ask(word) {
      const d = api.dict();
      const old = (d.find(e => e[0] === word) || [])[1] || '';
      const v = await ask1('「' + word + '」要读成什么？\n用读音相同的字写，比如“单于”写成“蝉于”。清空就删除。', old);
      if (v === null) return;
      const rest = d.filter(e => e[0] !== word);
      if (v.trim()) rest.push([word, v.trim()]);
      api.setDict(rest);
      if (page === 'dict' || page === 'menu') show(page, curBack);
    }
    root.addEventListener('click', ev => {
      const b = ev.target.closest('button');
      if (!b) { if (ev.target === bg) close(); return; }
      const m = b.dataset.m, g = b.dataset.g;
      if (m === 'close') return close();
      if (m === 'menu' || m === 'roles' || m === 'dict' || (api.pages && api.pages[m])) return show(m);
      if (m === 'gym') return openGym();
      if (m === 'rtog') { api.setRolesOn(!api.roles().on); return show('roles', curBack); }
      if (m === 'dadd') { ask1('哪个词读错了？', '').then(w => { w = (w || '').trim(); if (w) ask(w); }); return; }
      if (m === 'off') { close(); api.offline.start(ask1); return; }
      if (b.dataset.del !== undefined) { const d = api.dict(); d.splice(+b.dataset.del, 1); api.setDict(d); return show('dict', curBack); }
      if (g) return gymTap(g);
      if (m && api.act) { const again = api.act(m, b, ask1); if (again !== false && page && page !== 'gym') show(page, curBack); }
    });
    root.addEventListener('change', ev => {
      const s = ev.target.closest('select');
      if (s && s.dataset.n) {
        api.setRole(s.dataset.n, s.value);
        const pv = s.parentNode.querySelector('.pv');
        if (pv && s.selectedOptions[0]) pv.textContent = s.selectedOptions[0].textContent.replace(/ · (旁白|对白)$/, '');
      }
    });

    // ---------- 锁屏模式（大按钮、防误触；以前叫健身模式） ----------
    let locked = false, wl = null, holdT = 0, swallow = false, hx = 0, hy = 0;
    const want = () => { try { if (navigator.wakeLock && gym.style.display !== 'none') navigator.wakeLock.request('screen').then(l => { wl = l; }, () => {}); } catch {} };
    const release = () => { try { if (wl) wl.release(); } catch {} wl = null; };
    D.addEventListener('visibilitychange', () => { if (D.visibilityState === 'visible') want(); });
    function openGym() {
      page = 'gym';
      front();
      bg.style.display = sh.style.display = 'none';
      gym.style.display = 'flex';
      setLock(false);
      want();
      update();
    }
    function setLock(v) {
      locked = v;
      gym.classList.toggle('locked', v);
      $('[data-g="lock"]').textContent = v ? '长按解锁' : '锁定';
      $('.gh').textContent = v ? '按住「长按解锁」1 秒解锁' : '';
    }
    function gymTap(g) {
      // 长按解锁的这一下，松手时还会产生一次点按：吃掉它，不能马上又锁上（按多久都一样）
      if (g === 'lock') { if (swallow) { swallow = false; return; } if (!locked) setLock(true); return; }
      if (locked) return;
      if (g === 'exit') return close();
      if (g === 'play') api.toggle();
      if (g === 'back') api.skip(-1);
      if (g === 'fwd') api.skip(1);
      setTimeout(update, 50);
    }
    const lockBtn = $('[data-g="lock"]');
    // 用 pointer 事件：手指和鼠标一次按下只算一次（touch 和模拟出来的 mouse 不会各算一遍）
    const holdStart = e => {
      swallow = false; hx = e.clientX; hy = e.clientY;
      clearTimeout(holdT);
      if (locked) holdT = setTimeout(() => { setLock(false); swallow = true; }, 1000);
    };
    const holdEnd = () => clearTimeout(holdT);
    lockBtn.addEventListener('pointerdown', holdStart);
    // 手指滑走就不算长按
    lockBtn.addEventListener('pointermove', e => { if (Math.abs(e.clientX - hx) > 24 || Math.abs(e.clientY - hy) > 24) holdEnd(); });
    for (const e of ['pointerup', 'pointercancel', 'pointerleave']) lockBtn.addEventListener(e, holdEnd);
    let sx = 0, sy = 0;
    gym.addEventListener('touchstart', e => { sx = e.touches[0].clientX; sy = e.touches[0].clientY; }, { passive: true });
    gym.addEventListener('touchend', e => {
      if (locked) return;
      const t = e.changedTouches[0], dx = t.clientX - sx, dy = t.clientY - sy;
      if (Math.abs(dx) > 70 && Math.abs(dx) > Math.abs(dy) * 1.5) { api.skip(dx < 0 ? 1 : -1); setTimeout(update, 50); }
    }, { passive: true });
    function update() {
      if (page !== 'gym') return;
      const s = api.info();
      $('.gti').textContent = s.title || '';
      $('.gin').textContent = (s.pos || '') + (s.left ? ' · 本章约剩 ' + s.left + ' 分钟' : '');
      $('.gp').textContent = s.playing ? '❚❚' : '▶';
    }

    // ---------- 选中正文里的字 → 改读音 ----------
    const chipHost = D.createElement('div');
    chipHost.className = 'tingye-host';
    chipHost.style.cssText = 'position:fixed;left:50%;top:calc(10px + env(safe-area-inset-top));transform:translateX(-50%);z-index:2147483647;display:none';
    const chip = D.createElement('button');
    chip.style.cssText = 'font:600 15px -apple-system,system-ui,sans-serif;background:#ff9b57;color:#231908;border:0;border-radius:20px;padding:10px 16px;box-shadow:0 6px 20px rgba(0,0,0,.35)';
    chipHost.appendChild(chip);
    let word = '', hideT = 0;
    D.addEventListener('selectionchange', () => {
      const sel = W.getSelection && W.getSelection();
      const t = sel ? String(sel).replace(/\s+/g, '').trim() : '';
      const box = api.box();
      const inBox = sel && sel.anchorNode && box && box.contains(sel.anchorNode);
      if (t && t.length <= 8 && /[一-鿿]/.test(t) && inBox) {
        clearTimeout(hideT);
        word = t;
        chip.textContent = '改读音：' + t;
        if (!chipHost.isConnected) D.body.appendChild(chipHost);
        chipHost.style.display = '';
      } else if (chipHost.style.display !== 'none') {
        clearTimeout(hideT);
        hideT = setTimeout(() => { chipHost.style.display = 'none'; }, 2500);
      }
    });
    chip.addEventListener('click', () => {
      chipHost.style.display = 'none';
      if (word) ask(word);
    });

    // 只改菜单里“离线下载”那一行的小字，不重画整个面板（重画会关掉正在选的声音列表）
    function refresh() {
      if (page !== 'menu' || !api.offline) return;
      const el = root.querySelector('[data-id="off"] small');
      const t = api.offline.label();
      if (el && el.textContent !== t) el.textContent = t;
    }
    return { page: () => page, open: () => show('menu'), openPage: (p, back) => show(p, back === undefined ? '' : back), update, refresh, close, remove: () => { release(); host.remove(); chipHost.remove(); } };
  }
  // ---------- 安卓 App：朗读交给原生前台服务，这里负责整理正文、排队和跟读 ----------
  const N = W.TyNative, TOKEN = '__TY_TOKEN__';
  const call = (m, ...a) => { try { return N[m](TOKEN, ...a); } catch { return null; } };
  const stat = () => { try { return JSON.parse(N.status()); } catch { return {}; } };
  const RATES = [0.8, 0.9, 1, 1.1, 1.25, 1.5, 1.75, 2];
  const AHEAD = 2;
  const store = (k, v) => { try { if (v === undefined) return JSON.parse(localStorage.getItem('tingye-app-' + k) || 'null'); localStorage.setItem('tingye-app-' + k, JSON.stringify(v)); } catch {} return null; };
  // 本机书籍（TXT/EPUB/DOCX/PDF）在 reader.html 里打开，章节地址写作 tingye-book:书ID/章序号
  const LOCAL = location.protocol === 'file:' && /\/reader\.html$/.test(location.pathname);
  function localChapter(url) {
    const m = /^tingye-book:([0-9a-f]+)\/(\d+)$/.exec(url);
    if (!m) throw Error('本机书籍地址不对');
    const raw = call('chapter', m[1], +m[2]);
    if (!raw) throw Error('这一章读取失败');
    const o = JSON.parse(raw);
    const ps = o.text.split('\n').map(x => x.trim()).filter(x => x && /[\p{L}\p{N}]/u.test(x));
    if (!ps.length) throw Error('这一章没有文字');
    return { url, title: o.title, ps, book: o.book, next: o.idx + 1 < o.count ? 'tingye-book:' + m[1] + '/' + (o.idx + 1) : null };
  }
  const S = { ch: null, chunks: [], box: null, i: 0, queue: [], q: 0, ids: new Map(), playing: false, mine: false, sent: 0, rate: 1 };
  const idOf = it => it.ch.url + '#' + it.i;

  // ---------- 角色声音、发音词典（声音列表和词典存在 App 里，人物表按书存在本机） ----------
  const BOOK = LOCAL ? 'book:' + location.hash.slice(1).split('/')[0] : location.host + location.pathname.replace(/\/[^/]*$/, '');
  const RV = (() => { try { return JSON.parse(call('roleVoices') || '{}'); } catch { return {}; } })();
  const R = Object.assign({ on: true, map: {} }, store('roles:' + BOOK) || {}, { gender: {}, voices: RV.voices || [], narr: RV.narr || '', dlg: RV.dlg || '' });
  const saveRoles = () => { store('roles:' + BOOK, { on: R.on, map: R.map }); R.dirty = false; };
  const userDict = () => { try { return JSON.parse(call('dict') || '[]'); } catch { return []; } };
  let DICT = dictList(DICT0, userDict());
  knownNames = () => (store('names:' + BOOK) || []);
  function learned(ch) {
    if (!ch.names) return;
    Object.assign(R.gender, ch.scan ? ch.scan.gender : {});
    const old = store('names:' + BOOK) || [];
    const all = [...new Set(old.concat(ch.names))].slice(-300);
    if (all.length !== old.length) store('names:' + BOOK, all);
    // 同一章只数一次（再打开、刷新网页不会越数越多）
    const cnt = store('cnt:' + BOOK) || {}, seen = store('seen:' + BOOK) || [];
    if (ch.scan && addCount(cnt, seen, chKey(ch.ps ? ch.ps.join('\n') : ch.title || ''), ch.scan.count)) { store('cnt:' + BOOK, cnt); store('seen:' + BOOK, seen); }
  }
  const partsFor = (ch, c) => speakParts(c.t, { narr: R.narr, dlg: R.dlg, dict: DICT, R: R.voices.length ? R : null, who: c.who, lead: c.lead });
  function partsOf(it) {
    if (!it.parts) { it.parts = partsFor(it.ch, it.ch.plan[it.i]); if (R.dirty) saveRoles(); }
    return it.parts;
  }
  // n / d：分片段时用的旁白、对白声音。App 里换了声音时，排好队的片段也会改用新声音
  const pack = (a, b) => S.queue.slice(a, b).map(it => ({ id: idOf(it), t: it.t, title: it.ch.title, url: it.ch.url, p: partsOf(it), n: R.narr, d: R.dlg }));
  // 设置改了：已经交给 App 的段落换成新的片段（正在读的那段不变）
  function resynth() {
    DICT = dictList(DICT0, userDict());
    const from = S.q + (S.playing ? 1 : 0);
    for (let k = from; k < S.queue.length; k++) S.queue[k].parts = null;
    if (S.sent > from) call('update', JSON.stringify(pack(from, S.sent)));
  }

  function addChapter(ch) {
    ch.plan = ch.plan || plan(ch);
    learned(ch);
    ch.q0 = S.queue.length;
    ch.plan.forEach((c, i) => { const it = { ch, i, t: c.t }; S.ids.set(idOf(it), S.queue.length); S.queue.push(it); });
    return ch;
  }
  function loadNext(ch) {
    if (!ch.next) return null;
    if (!ch.nextP) {
      ch.nextP = chapter(ch.next).then(n => { ch.after = addChapter(n); send(); return n; });
      ch.nextP.catch(() => { ch.nextP = null; });
    }
    return ch.nextP;
  }
  // 正在由本页驱动播放时，把新整理好的段落补给原生队列
  function send() {
    if (!S.mine || S.sent >= S.queue.length) return;
    call('append', JSON.stringify(pack(S.sent)));
    S.sent = S.queue.length;
  }
  async function pump() {
    if (S.pumping) return;
    S.pumping = true;
    try {
      for (;;) {
        const last = S.queue[S.queue.length - 1].ch;
        let ahead = 0;
        for (let c = S.ch; c && c !== last; c = c.after) ahead++;
        if (ahead >= AHEAD || !last.next) break;
        try { await loadNext(last); } catch { break; }
      }
    } finally { S.pumping = false; }
  }
  function save() {
    if (!S.ch) return;
    const pos = store('pos') || {};
    pos[S.ch.url] = { i: S.i, t: Date.now() };
    for (const k of Object.keys(pos).sort((a, b) => pos[b].t - pos[a].t).slice(60)) delete pos[k];
    store('pos', pos);
  }
  function render(ch, live) {
    const box = live ? pick(D) : S.box;
    if (box && box !== D.body) {
      box.replaceChildren(...ch.ps.map((t, i) => { const p = D.createElement('p'); p.textContent = t; p.dataset.ty = i; return p; }));
      S.box = box;
    }
    if (!live) {
      const h = D.querySelector('h1');
      if (h) h.textContent = ch.title;
      const target = /^tingye-book:/.test(ch.url) ? '#' + ch.url.slice(12) : ch.url;
      try { history.replaceState(history.state, '', target); } catch {}
      if (ch.title) D.title = ch.title;
      if (D.visibilityState === 'visible') W.scrollTo(0, 0);
    }
  }
  // 跟读：高亮正在读的那一段，只在它快被播放条挡住时才平滑滚动
  let userAt = 0, autoAt = 0;
  W.addEventListener('scroll', () => { if (Date.now() - autoAt > 1200) userAt = Date.now(); }, { passive: true });
  W.addEventListener('touchstart', e => { if (!host.contains(e.target)) userAt = Date.now(); }, { passive: true });
  function markPara(p, force) {
    if (!S.box) return;
    const el = p >= 0 ? S.box.querySelector('[data-ty="' + p + '"]') : null;
    if (el && el.hasAttribute('data-ty-on') && !force) return;
    for (const e of D.querySelectorAll('[data-ty-on]')) e.removeAttribute('data-ty-on');
    if (!el) return;
    el.setAttribute('data-ty-on', '');
    if (D.visibilityState !== 'visible' || (!force && Date.now() - userAt < 4000)) return;
    const bottom = Math.min(host.getBoundingClientRect().top, W.innerHeight) - 12;
    const r = el.getBoundingClientRect();
    // 正在读的段落一过屏幕约 4 成高度就往上挪，保持在上方三分之一附近
    if (r.top >= bottom * 0.08 && r.top <= bottom * 0.38 && r.bottom <= bottom) return;
    autoAt = Date.now();
    W.scrollTo({ top: W.scrollY + r.top - bottom * (r.height > bottom * 0.6 ? 0.06 : 0.16), behavior: 'smooth' });
  }
  function mark(i) {
    const c = S.chunks[i];
    if (c) markPara(c.spans[0].p >= 0 || c.spans.length < 2 ? c.spans[0].p : c.spans[1].p, true);
  }
  function setPos(q, quietly) {
    const it = S.queue[q];
    if (!it) return;
    S.q = q;
    if (it.ch !== S.ch) {
      S.ch = it.ch; S.chunks = it.ch.plan;
      render(it.ch, false);
      title.textContent = it.ch.title || D.title;
      pump();
    }
    S.i = it.i;
    if (!quietly) mark(S.i);
    ui(); save();
  }

  // ---------- 原生事件 ----------
  W.__tyEvt = e => {
    if (!e) return;
    if (e.t === 'setup') { sync(); return; }
    if (e.t === 'item' || e.t === 'prog') {
      const q = S.ids.get(e.id);
      if (q === undefined) return;
      S.mine = true;
      if (q !== S.q) setPos(q, true);
      if (e.t === 'prog') {
        const c = S.chunks[S.i], pos = (e.f || 0) * c.t.length;
        const sp = c.spans.find(x => pos < x.b + 1) || c.spans[c.spans.length - 1];
        markPara(sp.p >= 0 ? sp.p : (c.spans[1] || sp).p, false);
      } else if (e.t === 'item') mark(S.i);
      return;
    }
    if (e.t === 'state') {
      const mineNow = e.id && S.ids.has(e.id);
      S.playing = !!e.playing && mineNow;
      if (e.rate) S.rate = e.rate;
      if (mineNow) status(e.buf ? '云端合成中…' : '');
      ui();
      return;
    }
    if (e.t === 'need') { pump(); send(); return; }
    if (e.t === 'err') { S.playing = false; status(e.msg + '。点 ▶ 重试'); ui(); return; }
    if (e.t === 'end') { S.playing = false; status(S.queue[S.queue.length - 1].ch.next ? '下一章没读到，点 ▶ 重试' : '已读到最后'); ui(); }
  };
  // 回到 App 时按原生的实际进度同步
  function sync() {
    const st = stat();
    S.rate = st.rate || S.rate;
    setupBtn.style.display = st.ready ? 'none' : 'block';
    if (!st.ready) status('先设置云端声音（只需一次）');
    const q = st.id ? S.ids.get(st.id) : undefined;
    if (q !== undefined) {
      S.mine = true;
      S.playing = !!st.playing;
      if (q !== S.q) setPos(q);
    } else {
      S.playing = false;
      if (st.playing && st.title) status('后台正在朗读：' + st.title + '。点 ▶ 改为朗读本章');
    }
    ui();
  }
  W.__tySync = sync;
  D.addEventListener('visibilitychange', () => { if (D.visibilityState === 'visible') sync(); });

  function start(from) {
    S.mine = true;
    S.sent = S.queue.length;
    S.playing = true;
    status('云端合成中…');
    call('play', JSON.stringify(pack(from, S.queue.length)), 0);
    ui();
    pump();
  }
  function toggle() {
    const st = stat();
    if (!st.ready) { N.setup(); return; }
    if (S.playing) { call('pause'); S.playing = false; ui(); return; }
    const q = st.id ? S.ids.get(st.id) : undefined;
    if (S.mine && q !== undefined && q === S.q) { call('resume'); S.playing = true; status(''); ui(); return; }
    start(S.q);
  }
  function skip(n) {
    if (S.playing && S.mine) { call('skip', n); return; }
    setPos(Math.max(0, Math.min(S.queue.length - 1, S.q + n)));
  }

  // ---------- 界面 ----------
  let more = null;
  const css = D.createElement('style');
  css.textContent = '[data-ty]{transition:background-color .35s ease}[data-ty-on]{background:rgba(255,155,87,.16)!important;border-radius:6px;box-shadow:-6px 0 0 rgba(255,155,87,.75),0 0 0 4px rgba(255,155,87,.16)}';
  D.head.appendChild(css);
  const host = D.createElement('div');
  host.className = 'tingye-host';
  host.style.cssText = 'position:fixed;left:0;right:0;bottom:0;z-index:2147483647';
  const root = host.attachShadow({ mode: 'open' });
  root.innerHTML = '<style>' +
    '.p{margin:0 8px 8px;padding:10px 12px 12px;background:#191d25;color:#f3f3f5;border:1px solid #2b303b;border-radius:16px;font:15px/1.4 system-ui,sans-serif;box-shadow:0 8px 30px rgba(0,0,0,.45)}' +
    '.top{display:flex;align-items:center;gap:8px}.t{flex:1;font-weight:650;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}' +
    '.n{color:#989fad;font-size:13px;font-variant-numeric:tabular-nums}' +
    'button{font:inherit;color:inherit;background:#222731;border:0;border-radius:11px;padding:9px 0;min-width:44px;-webkit-tap-highlight-color:transparent}' +
    'button:active{opacity:.6}.x{background:none;color:#989fad;font-size:20px;padding:0 4px;min-width:32px}' +
    '.row{display:flex;gap:7px;margin-top:9px}.row button{flex:1}.pl{flex:1.4!important;background:#ff9b57;color:#231908;font-weight:700}' +
    '.st{color:#ffa464;font-size:13px;margin-top:6px}.st:empty{display:none}.lk{color:#989fad;font-size:12px;margin-top:5px}' +
    '.mo{background:none;color:#989fad;font-size:20px;padding:0 6px;min-width:34px;letter-spacing:1px}.su{display:none;margin-top:8px;width:100%;color:#231908;background:#ff9b57;font-weight:700}.bar{height:3px;background:#2b303b;border-radius:2px;margin-top:9px;overflow:hidden}.bar i{display:block;height:100%;width:0;background:#ff9b57}' +
    '</style><div class="p"><div class="top"><button class="x" data-a="home" aria-label="首页">⌂</button><span class="t"></span><span class="n"></span><button class="mo" data-a="more" aria-label="更多">⋯</button><button class="x" data-a="hide" aria-label="收起">×</button></div>' +
    '<div class="bar"><i></i></div><div class="st" role="status"></div><div class="lk"></div>' +
    '<div class="row"><button data-a="back" aria-label="上一段">«</button><button class="pl" data-a="play">▶ 播放</button><button data-a="fwd" aria-label="下一段">»</button><button data-a="next">下一章</button><button data-a="rate"></button></div>' +
    '<button class="su" data-a="setup">设置云端声音</button></div>';
  const $ = s => root.querySelector(s);
  const title = $('.t'), st = $('.st'), lk = $('.lk'), playBtn = $('.pl'), rateBtn = $('[data-a="rate"]'), setupBtn = $('.su');
  function status(m) { st.textContent = m || ''; }
  function ui() {
    playBtn.textContent = S.playing ? '❚❚ 暂停' : '▶ 播放';
    rateBtn.textContent = S.rate + '×';
    $('.n').textContent = S.chunks.length ? (S.i + 1) + '/' + S.chunks.length : '';
    $('.bar i').style.width = S.chunks.length ? (100 * (S.i + 1) / S.chunks.length) + '%' : '0';
    $('[data-a="next"]').disabled = !(S.ch && S.ch.next);
    lk.textContent = S.playing ? '可以锁屏或切到别的应用，会继续朗读' : '';
    if (more) more.update();
  }
  root.addEventListener('click', ev => {
    const b = ev.target.closest('button');
    if (!b) return;
    const a = b.dataset.a;
    if (a === 'home') return N.home();
    if (a === 'hide') { host.style.display = 'none'; pill.style.display = 'block'; return; }
    if (a === 'setup') return N.setup();
    if (a === 'play') return toggle();
    if (a === 'more') return more.open();
    if (a === 'back') return skip(-1);
    if (a === 'fwd') return skip(1);
    if (a === 'rate') {
      S.rate = RATES[(RATES.indexOf(S.rate) + 1) % RATES.length];
      call('rate', S.rate);
      return ui();
    }
    if (a === 'next') {
      const ch = S.ch;
      if (!ch || !ch.next) return;
      status('正在读取下一章…');
      Promise.resolve(ch.after || loadNext(ch)).then(() => { const q = ch.q0 + ch.plan.length; setPos(q); start(q); status(''); },
        e => status('下一章没读到：' + (e.message || e)));
    }
  });
  // ---------- “⋯”：锁屏模式（大按钮、防误触）、角色声音、发音词典、离线下载 ----------
  const offState = () => { try { return JSON.parse(call('offlineState') || '{}'); } catch { return {}; } };
  function bookName() {
    if (S.ch && S.ch.book) return S.ch.book;
    const parts = (D.title || '').split(/[_|\-–—]/).map(x => x.trim()).filter(x => x.length >= 2 && x.length <= 30 && x !== (S.ch && S.ch.title) && !/第.{1,9}[章节節回]/.test(x));
    return parts[0] || location.host;
  }
  let offTimer = 0;
  function watchOffline() {
    clearInterval(offTimer);
    offTimer = setInterval(() => {
      const s = offState();
      if (more) more.refresh();
      if (s.running) return;
      clearInterval(offTimer);
      status(s.err ? '离线下载没完成：' + s.err : '离线下载完成：' + s.title + (LOCAL ? '，没网也能听这几章' : '，在首页「本机书籍」里，没网也能听'));
    }, 2000);
  }
  const offline = {
    label: () => {
      const s = offState();
      if (s.running) return '正在下载：' + s.done + ' / ' + s.total + ' 段';
      return LOCAL ? '把这本书后面几章的声音提前存好，没网也能听' : '把本章和后面几章存进「本机书籍」，没网也能听';
    },
    async start(ask) {
      if (offState().running) { status('正在下载，进度在「⋯ → 离线下载」里'); return; }
      if (!stat().ready) { N.setup(); return; }
      const n = Math.min(50, parseInt(await ask('从本章开始，下载几章？（最多 50）', '10'), 10) || 0);
      if (!(n > 0) || !S.ch) return;
      status('正在整理要下载的章节…');
      const list = [S.ch];
      try {
        while (list.length < n && list[list.length - 1].next) {
          const c = await chapter(list[list.length - 1].next);
          c.plan = plan(c);
          list.push(c);
        }
      } catch (e) { if (list.length < 2) { status('读取后面的章节失败：' + (e.message || e)); return; } }
      // 读本机书的后面几章会改“上次读到”，改回本章
      if (LOCAL) { const m = /^tingye-book:([0-9a-f]+)\/(\d+)$/.exec(S.ch.url); if (m) call('chapter', m[1], +m[2]); }
      const items = [];
      for (const c of list) for (const k of c.plan) items.push({ t: k.t, p: partsFor(c, k) });
      if (R.dirty) saveRoles();
      const title = bookName() + (LOCAL ? '' : '（离线）');
      const job = LOCAL ? { title, book: /^tingye-book:([0-9a-f]+)/.exec(S.ch.url)[1], items, n: R.narr, d: R.dlg } : { title, chapters: list.map(c => ({ name: c.title, text: c.ps.join('\n') })), items, n: R.narr, d: R.dlg };
      const ok = call('download', JSON.stringify(job));
      status(ok ? '开始下载 ' + list.length + ' 章（' + items.length + ' 段），请先别关听页' : '已经在下载了');
      if (ok) watchOffline();
    },
  };
  function rolesInfo() {
    if (!R.voices.length) return { ok: false, why: '先在首页设置云端声音。' };
    const cnt = store('cnt:' + BOOK) || {};
    const people = Object.keys(cnt).filter(n => cnt[n] > 0).sort((a, b) => cnt[b] - cnt[a]).slice(0, 30)
      .map(n => ({ name: n, count: cnt[n], voice: roleVoice(R, n) }));
    if (R.dirty) saveRoles();
    return { ok: true, on: R.on, people, voices: R.voices, narr: R.narr, dlg: R.dlg };
  }
  more = makeMore({
    toggle,
    skip,
    info: () => {
      const left = S.chunks.slice(S.i).reduce((n, c) => n + c.t.length, 0) / (4.4 * S.rate) / 60;
      return { title: S.ch ? S.ch.title : '', pos: S.chunks.length ? (S.i + 1) + '/' + S.chunks.length : '', left: S.chunks.length ? Math.max(1, Math.ceil(left)) : 0, playing: S.playing };
    },
    roles: rolesInfo,
    setRolesOn: v => { R.on = v; saveRoles(); resynth(); },
    setRole: (n, id) => { R.map[n] = id; saveRoles(); resynth(); },
    dict: () => userDict(),
    setDict: l => { call('setDict', JSON.stringify(l)); resynth(); },
    box: () => S.box,
    offline,
  });
  if (offState().running) watchOffline();

  // 收起后留一个小按钮，点一下再展开
  const pill = D.createElement('div');
  pill.className = 'tingye-host';
  pill.textContent = '听';
  pill.style.cssText = 'display:none;position:fixed;right:14px;bottom:18px;z-index:2147483647;width:48px;height:48px;border-radius:24px;background:#ff9b57;color:#231908;font:700 20px/48px system-ui;text-align:center;box-shadow:0 6px 20px rgba(0,0,0,.35)';
  pill.onclick = () => { pill.style.display = 'none'; host.style.display = ''; };

  const box0 = LOCAL ? null : pick(D);
  const linkLen = LOCAL ? 0 : box0 === D.body ? Infinity : [...box0.querySelectorAll('a')].reduce((n, a) => n + len(a), 0);
  if (!LOCAL && (box0 === D.body || linkLen > len(box0) * 0.4)) {
    // 不是章节页（目录、首页等）：只留一个回首页的小按钮
    pill.textContent = '⌂';
    pill.style.display = 'block';
    pill.onclick = () => N.home();
    D.body.appendChild(pill);
    W.__tingye = { S };
    return;
  }
  D.body.appendChild(host);
  D.body.appendChild(pill);
  D.body.style.paddingBottom = '45vh';
  W.__tingye = { show() { host.style.display = ''; pill.style.display = 'none'; }, S };
  ui();

  status('正在整理本章…');
  const here = LOCAL ? 'tingye-book:' + location.hash.slice(1) : location.href.replace(/#.*$/, '');
  if (LOCAL) S.box = D.getElementById('content');
  chapter(here, LOCAL ? null : D).then(ch => {
    addChapter(ch);
    S.ch = ch; S.chunks = ch.plan;
    render(ch, !LOCAL);
    title.textContent = ch.title || D.title;
    const saved = (store('pos') || {})[here];
    const at = saved && saved.i > 0 && saved.i < S.chunks.length ? saved.i : 0;
    setPos(at);
    status(at ? '已回到上次听到的位置，点 ▶ 继续' : '点 ▶ 开始朗读');
    sync();
  }, e => status(String(e.message || e)));
})();

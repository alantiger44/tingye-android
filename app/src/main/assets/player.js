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
    return t.replace(/\s+/g, ' ').replace(/[（(]\s*\d+\s*\/\s*\d+\s*[）)]\s*$/, '').trim().slice(0, 80);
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
    return out;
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
  const pack = (a, b) => S.queue.slice(a, b).map(it => ({ id: idOf(it), t: it.t, title: it.ch.title, url: it.ch.url }));

  function addChapter(ch) {
    ch.plan = ch.plan || plan(ch);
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
    '.su{display:none;margin-top:8px;width:100%;color:#231908;background:#ff9b57;font-weight:700}.bar{height:3px;background:#2b303b;border-radius:2px;margin-top:9px;overflow:hidden}.bar i{display:block;height:100%;width:0;background:#ff9b57}' +
    '</style><div class="p"><div class="top"><button class="x" data-a="home" aria-label="首页">⌂</button><span class="t"></span><span class="n"></span><button class="x" data-a="hide" aria-label="收起">×</button></div>' +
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
  }
  root.addEventListener('click', ev => {
    const b = ev.target.closest('button');
    if (!b) return;
    const a = b.dataset.a;
    if (a === 'home') return N.home();
    if (a === 'hide') { host.style.display = 'none'; pill.style.display = 'block'; return; }
    if (a === 'setup') return N.setup();
    if (a === 'play') return toggle();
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

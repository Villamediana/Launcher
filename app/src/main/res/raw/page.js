// What the assistant's scripts have at hand inside a page. The launcher puts the
// script where SCRIPT is, sends the whole thing to the page and polls for the end
// (see PageDriver.kt). Nothing is left behind but one table on the window, under a
// symbol: the numbers given to elements, and the answers waiting to be collected.
(function (id, touchable) {
  const KEY = Symbol.for('launcher.page');
  const first = !window[KEY];
  const S = window[KEY] || (window[KEY] = {
    refs: new Map(), numbers: new WeakMap(), next: 1, runs: {},
    /** When this page began to leave for another, and what it is still asking its server for. */
    leaving: 0, asking: new Set(), since: Date.now(),
    peek(id) {
      const r = this.runs[id];
      if (!r) return null;
      const want = r.want; r.want = null;
      if (r.done) delete this.runs[id];
      return { done: r.done, value: r.value, error: r.error, want };
    },
    halt(id) { const r = this.runs[id]; if (r) r.halted = true; },
    did(id, n) { const r = this.runs[id]; if (r && r.waiting && r.waiting.n === n) r.waiting.resolve(); },
  });
  const run = S.runs[id] = { done: false, want: null, waiting: null, count: 0, halted: false };
  /** The person pressed stop: what is half done goes no further. */
  const go = () => { if (run.halted) throw new Error('stopped'); };

  // A tap that sends a form returns at once and the answer comes seconds later. To know
  // that something is on its way, the page's own requests are counted, not touched.
  if (first) {
    addEventListener('beforeunload', () => { S.leaving = Date.now(); });
    const ask = () => { const t = { at: Date.now() }; S.asking.add(t); return () => S.asking.delete(t); };
    const fetch0 = window.fetch;
    if (fetch0) window.fetch = function (...a) { const done = ask(); const p = fetch0.apply(this, a); p.then(done, done); return p; };
    const send0 = XMLHttpRequest.prototype.send;
    XMLHttpRequest.prototype.send = function (...a) { this.addEventListener('loadend', ask(), { once: true }); return send0.apply(this, a); };
  }

  // ------------------------------------------------------------- basics --
  const sleep = (ms) => new Promise((ok) => setTimeout(ok, ms));
  const norm = (s) => String(s ?? '').normalize('NFD').replace(/\p{M}+/gu, '').toLowerCase().replace(/\s+/g, ' ').trim();
  const cut = (s, n) => (s.length > n ? s.slice(0, n - 1) + '…' : s);
  const one = (s) => String(s ?? '').replace(/\s+/g, ' ').trim();

  /** The documents that can be reached: the page, and frames of the same site. */
  function docs() {
    const out = [document];
    for (let i = 0; i < out.length && i < 20; i++) {
      for (const f of out[i].querySelectorAll('iframe, frame')) {
        try { if (f.contentDocument && f.contentDocument.body && seen(f)) out.push(f.contentDocument); } catch (e) { /* another site's */ }
      }
    }
    return out;
  }

  function seen(el) {
    if (!el.isConnected) return false;
    if (el.checkVisibility ? !el.checkVisibility({ checkVisibilityCSS: true, visibilityProperty: true }) : !el.getClientRects().length) return false;
    const r = el.getBoundingClientRect();
    return r.width > 0 && r.height > 0 || el.getClientRects().length > 0;
  }

  /** Where an element is in the page's own viewport, frames included. */
  function box(el) {
    let r = el.getBoundingClientRect();
    let x = r.left, y = r.top;
    for (let w = el.ownerDocument.defaultView; w && w !== window && w.frameElement; w = w.parent) {
      const f = w.frameElement.getBoundingClientRect();
      x += f.left + w.frameElement.clientLeft; y += f.top + w.frameElement.clientTop;
    }
    return { x, y, w: r.width, h: r.height };
  }

  /** Every element, open shadow roots included. */
  function* all(root) {
    const walker = (root.ownerDocument || root).createTreeWalker(root, NodeFilter.SHOW_ELEMENT);
    for (let n = walker.nextNode(); n; n = walker.nextNode()) {
      yield n;
      if (n.shadowRoot) yield* all(n.shadowRoot);
    }
  }

  // -------------------------------------------------------------- names --
  const ROLES = /^(button|link|checkbox|radio|switch|tab|menuitem|menuitemcheckbox|menuitemradio|option|combobox|textbox|searchbox|slider|spinbutton|treeitem|gridcell)$/;

  function kind(el) {
    const tag = el.localName;
    const role = el.getAttribute('role');
    if (tag === 'input') {
      const t = (el.type || 'text').toLowerCase();
      if (t === 'hidden') return null;
      if (t === 'checkbox' || t === 'radio') return t;
      if (t === 'submit' || t === 'button' || t === 'image' || t === 'reset') return 'button';
      if (t === 'file') return 'file';
      return t === 'text' ? 'field' : t + ' field';
    }
    if (tag === 'textarea') return 'field';
    if (tag === 'select') return 'select';
    if (el.isContentEditable && !(el.parentElement && el.parentElement.isContentEditable)) return 'field';
    if (role && ROLES.test(role) && !(role === 'gridcell' && !el.hasAttribute('tabindex'))) return role === 'textbox' || role === 'searchbox' ? 'field' : role;
    if (tag === 'a' && el.hasAttribute('href')) return 'link';
    if (tag === 'button' || tag === 'summary') return 'button';
    if (el.hasAttribute('onclick')) return 'item';
    return null;
  }

  const byId = (el, ids) => ids.split(/\s+/).map((i) => { const e = (el.getRootNode().getElementById || document.getElementById).call(el.getRootNode().getElementById ? el.getRootNode() : document, i); return e ? e.textContent : ''; }).join(' ');

  /** What a person would call it. */
  function name(el) {
    const tag = el.localName;
    let n = one(el.getAttribute('aria-label'));
    if (!n && el.getAttribute('aria-labelledby')) n = one(byId(el, el.getAttribute('aria-labelledby')));
    if (!n && el.labels && el.labels.length) n = one([...el.labels].map((l) => l.innerText).join(' '));
    if (!n && /^(input|textarea|select)$/.test(tag)) {
      if (/^(submit|button|reset)$/.test(el.type)) n = one(el.value);
      n = n || one(el.getAttribute('placeholder')) || one(el.getAttribute('alt')) || one(el.title) || one(el.name);
      return n;
    }
    if (!n && el.isContentEditable) return one(el.getAttribute('placeholder') || el.getAttribute('data-placeholder') || el.title) || 'text';
    if (!n) n = one(el.innerText);
    if (!n) { const img = el.querySelector('img[alt], svg title, [aria-label]'); if (img) n = one(img.getAttribute('alt') || img.getAttribute('aria-label') || img.textContent); }
    if (!n && tag === 'a') { try { n = decodeURIComponent(new URL(el.href).pathname.split('/').filter(Boolean).pop() || ''); } catch (e) { /* no address */ } }
    return n || one(el.title);
  }

  function number(el) {
    let n = S.numbers.get(el);
    if (!n) { n = S.next++; S.numbers.set(el, n); S.refs.set(n, new WeakRef(el)); }
    return n;
  }

  function token(el, k) {
    const bits = [number(el), k, JSON.stringify(cut(name(el), 90))];
    if (/field$/.test(k) || k === 'combobox') {
      const v = k === 'password field' ? (el.value ? '•••' : '') : one(el.value ?? (el.isContentEditable ? el.innerText : ''));
      if (v) bits.push('= ' + JSON.stringify(cut(v, 120)));
    }
    if (k === 'select') {
      bits.push('= ' + JSON.stringify(one(el.selectedOptions[0] && el.selectedOptions[0].text)));
      if (el.options.length <= 12) bits.push('of ' + [...el.options].map((o) => one(o.text)).join(' | '));
      else bits.push('of ' + el.options.length + ' options');
    }
    if (k === 'checkbox' || k === 'radio') bits.push(el.checked ?? el.getAttribute('aria-checked') === 'true' ? 'on' : 'off');
    else if (el.getAttribute('aria-checked') === 'true' || el.getAttribute('aria-pressed') === 'true' || el.getAttribute('aria-selected') === 'true') bits.push('on');
    if (el.getAttribute('aria-expanded') === 'true') bits.push('open');
    if (el.disabled || el.getAttribute('aria-disabled') === 'true') bits.push('disabled');
    return '[' + bits.join(' ') + ']';
  }

  // ------------------------------------------------------------ outline --
  const SKIP = /^(script|style|noscript|template|head|meta|link|svg|canvas|video|audio|object)$/;

  /** Really on the screen: not see-through, not parked outside it. The box itself may be empty and its child the one drawn. */
  function shown(el, deep = 2) {
    if (el.checkVisibility && !el.checkVisibility({ checkOpacity: true, opacityProperty: true, checkVisibilityCSS: true, visibilityProperty: true })) return false;
    const r = el.getBoundingClientRect();
    if (r.width > 1 && r.height > 1 && r.bottom > 0 && r.right > 0 && r.top < innerHeight && r.left < innerWidth) return true;
    return deep > 0 && [...el.children].some((c) => shown(c, deep - 1));
  }

  /** The box in front of everything (a dialog, a sheet), when there is one. */
  function front() {
    let best = null;
    for (const d of document.querySelectorAll('dialog[open], [aria-modal="true"], [role="dialog"], [role="alertdialog"]')) {
      if (shown(d) && !(best && best.contains(d) && !d.matches('[aria-modal="true"], dialog[open]'))) best = d;
    }
    return best;
  }

  /** The same, when it locks the page behind it. A cookie banner calls itself a dialog too, and locks nothing. */
  function lock() {
    const f = front();
    return f && (f.matches('[aria-modal="true"]') || f.matches('dialog:modal')) ? f : null;
  }

  function outline(root, budget, except) {
    const lines = [];
    let line = '', y = 0, nodes = 0;
    const flush = () => { const t = line.replace(/\s+/g, ' ').replace(/( \|)+ *$/, '').trim(); if (t && t !== '-' && t !== '#') lines.push({ t, y }); line = ''; };
    const walk = (node, pointer) => {
      for (let c = node.firstChild; c; c = c.nextSibling) {
        if (c.nodeType === 3) { if (c.data.trim()) line += c.data; else if (line) line += ' '; continue; }
        if (c.nodeType !== 1 || nodes > 9000 || c === except) continue;
        nodes++;
        const tag = c.localName;
        if (SKIP.test(tag) || c.getAttribute('aria-hidden') === 'true' && !c.querySelector('a, button, input')) continue;
        if (tag === 'br') { flush(); continue; }
        // The words of a label are already the name of its field.
        if (tag === 'label' && c.control && seen(c.control)) {
          for (const inner of c.querySelectorAll('a[href], button, input, select, textarea')) { const ik = kind(inner); if (ik && seen(inner)) line += ' ' + token(inner, ik) + ' '; }
          continue;
        }
        if (tag === 'iframe' || tag === 'frame') {
          if (!seen(c)) continue;
          let d = null; try { d = c.contentDocument; } catch (e) { /* another site's */ }
          flush(); y = c.getBoundingClientRect().top;
          if (d && d.body) { walk(d.body, false); flush(); }
          else { const r = c.getBoundingClientRect(); if (r.width > 40 && r.height > 30) { line = `(a frame of another site at ${Math.round(r.left)},${Math.round(r.top)} ${Math.round(r.width)}x${Math.round(r.height)}: look at it and tap by position)`; flush(); } }
          continue;
        }
        const css = getComputedStyle(c);
        if (css.display === 'none') continue;
        if (css.visibility === 'hidden' || css.visibility === 'collapse') { if (c.childElementCount) walk(c, pointer); continue; }
        const block = !/^(inline|contents|ruby)/.test(css.display) && tag !== 'td' && tag !== 'th' && css.display !== 'table-cell';
        if (block) { flush(); y = c.getBoundingClientRect().top; }
        let k = kind(c);
        // A thing the page made clickable without saying so.
        const points = css.cursor === 'pointer';
        if (!k && points && !pointer && c.innerText && c.innerText.length < 120 && !c.querySelector('a, button, input, select, textarea, [role]')) k = 'item';
        if (k && seen(c)) {
          line += ' ' + token(c, k) + ' ';
          if (c.childElementCount && /^(item|gridcell|treeitem|option|tab|link)$/.test(k) && c.querySelector('button, input, select, [role="button"]')) for (const inner of c.querySelectorAll('button, input, select, [role="button"]')) { const ik = kind(inner); if (ik && seen(inner)) line += token(inner, ik) + ' '; }
        } else if (tag === 'img') {
          const alt = one(c.getAttribute('alt')); if (alt && seen(c)) line += ` (picture: ${cut(alt, 80)}) `;
        } else {
          if (/^h[1-6]$/.test(tag) || c.getAttribute('role') === 'heading') line += '# ';
          else if (tag === 'li') line += '- ';
          walk(c.shadowRoot || c, pointer || points);
        }
        if (tag === 'td' || tag === 'th' || css.display === 'table-cell') line += ' | ';
        if (block) flush();
      }
    };
    walk(root, false);
    flush();
    // The same words twice in a row say nothing new.
    const kept = lines.filter((l, i) => i === 0 || l.t !== lines[i - 1].t);
    let size = 0; for (const l of kept) size += l.t.length + 1;
    if (size <= budget) return { lines: kept.map((l) => l.t), above: 0, below: 0 };
    // Too long: what is on the screen, and on from there.
    let from = kept.findIndex((l) => l.y >= -40); if (from < 0) from = 0;
    let to = from, used = 0;
    while (to < kept.length && used + kept[to].t.length + 1 <= budget) used += kept[to++].t.length + 1;
    while (from > 0 && used + kept[from - 1].t.length + 1 <= budget) used += kept[--from].t.length + 1;
    return { lines: kept.slice(from, to).map((l) => l.t), above: from, below: kept.length - to };
  }

  function page(budget) {
    const f = front();
    const body = document.body || document.documentElement;
    const modal = lock();
    let o = outline(f || body, f && !modal ? budget / 3 : budget);
    // A banner that calls itself a dialog does not lock the page: both are told.
    if (f && !modal) {
      const rest = outline(body, budget * 2 / 3, f);
      o = { lines: [...o.lines, '(behind it:)', ...rest.lines], above: rest.above, below: rest.below + o.below };
    }
    const e = document.scrollingElement || document.documentElement;
    return {
      url: location.href, title: document.title, dialog: !!modal, lines: o.lines, above: o.above, below: o.below,
      at: Math.round(e.scrollTop), height: e.scrollHeight, view: innerHeight, zoom: window.visualViewport ? visualViewport.scale : 1,
      left: window.visualViewport ? visualViewport.offsetLeft : 0, top: window.visualViewport ? visualViewport.offsetTop : 0, loading: document.readyState === 'loading',
    };
  }

  // ---------------------------------------------------------- what to do --
  const EDIT = 'input:not([type=hidden]):not([type=checkbox]):not([type=radio]):not([type=button]):not([type=submit]):not([type=reset]):not([type=image]), textarea, select, [contenteditable=""], [contenteditable="true"], [role="textbox"], [role="searchbox"], [role="combobox"]';

  /** By number, by selector, or by what is written on it. Null when there is no such thing. */
  function find(what, only) {
    if (what && what.nodeType === 1) return what;
    const numbered = (n) => { const el = S.refs.get(n)?.deref(); return el && el.isConnected ? el : null; };
    if (typeof what === 'number') return numbered(what);
    const text = String(what);
    if (/^[#.\[]|[>\[]|^[a-z]+[.#]/.test(text)) {
      for (const d of docs()) { try { const el = [...d.querySelectorAll(text)].find(seen) || d.querySelector(text); if (el) return el; } catch (e) { break; } }
    }
    const q = norm(text);
    if (!q) return null;
    const f = lock();
    let best = null, top = 0;
    for (const d of docs()) for (const el of all(d.body || d.documentElement)) {
      if (SKIP.test(el.localName)) continue;
      const k = kind(el);
      if (only === 'edit' && !el.matches(EDIT)) continue;
      if (only === 'option' && !el.matches('[role="option"], [role="menuitem"], [role="menuitemradio"], [role="treeitem"], [role="listbox"] *, [role="menu"] *')) continue;
      const leaf = !k && el.childElementCount === 0;
      if (!k && !leaf) continue;
      const n = norm(k ? name(el) : el.textContent);
      if (!n || !n.includes(q)) continue;
      let score = n === q ? 100 : n.startsWith(q) ? 70 : new RegExp('(^|\\W)' + q.replace(/[.*+?^${}()|[\]\\]/g, '\\$&') + '($|\\W)').test(n) ? 55 : 35;
      score -= Math.min(25, (n.length - q.length) / 6);
      if (k) score += 30;
      if (f && f.contains(el)) score += 40;
      if (el.disabled || el.getAttribute('aria-disabled') === 'true') score -= 20;
      if (score > top && seen(el)) { top = score; best = el; }
    }
    return best || (/^\d+$/.test(text) ? numbered(+text) : null);
  }

  function need(what, only) {
    const el = find(what, only);
    if (el) return el;
    throw new Error(typeof what === 'number' ? `there is no [${what}] on this page any more` : `nothing on this page is called ${JSON.stringify(String(what))}`);
  }

  /** The same, giving a page that is still drawing itself a moment to have it. */
  async function meet(what, only, ms = 4000) {
    const until = Date.now() + ms;
    for (;;) {
      go();
      const el = find(what, only);
      if (el) return el;
      if (typeof what === 'number' || Date.now() > until) return need(what, only);
      await sleep(120);
    }
  }

  /** A button often wakes up a moment after the last field is filled. */
  async function ready(el, ms = 3000) {
    const control = el.closest('button, input, select, textarea, fieldset, [aria-disabled]') || el;
    const off = () => control.disabled || control.getAttribute('aria-disabled') === 'true';
    for (const until = Date.now() + ms; off() && Date.now() < until;) { go(); await sleep(100); }
    if (off()) throw new Error(`${JSON.stringify(cut(name(control), 60))} is disabled`);
  }

  /** Hands: asked of the launcher, which touches the glass and types for real. */
  function hand(want, ms = 1500) {
    if (!touchable) throw new Error('there is no finger on this page right now: do it through the page itself');
    return new Promise((resolve) => {
      const n = ++run.count;
      run.waiting = { n, resolve };
      run.want = { n, ...want };
      setTimeout(resolve, ms);
    });
  }

  /** From the page's own units, which every script and every picture uses, to the glass: a page may be zoomed. */
  function glass([x, y]) {
    const v = window.visualViewport;
    return v ? [(x - v.offsetLeft) * v.scale, (y - v.offsetTop) * v.scale] : [x, y];
  }
  const touch = (x, y, ms = 55) => hand({ path: [glass([x, y])], ms }, ms + 1500);

  async function tap(what, y) {
    go();
    if (typeof what === 'number' && typeof y === 'number') {
      // A point is a point on the picture: anything can be there, a map, a drawing, another site's frame.
      if (touchable) await touch(what, y);
      else { const el = document.elementFromPoint(what, y); if (!el) throw new Error('nothing there'); press(el); }
      await sleep(60);
      return;
    }
    // The words may be in a child of the control: a tap on them reaches it all the same.
    const el = await meet(what);
    await ready(el);
    if (el.localName === 'select') throw new Error('that is a list: use pick(it, "option")');
    el.scrollIntoView({ block: 'center', inline: 'nearest', behavior: 'instant' });
    await sleep(50);
    const p = touchable ? bare(el) : null;
    if (p) {
      let landed = false;
      const view = el.ownerDocument.defaultView;
      const mark = () => { landed = true; };
      for (const e of ['pointerdown', 'touchstart', 'click']) view.addEventListener(e, mark, { capture: true, once: true, passive: true });
      await touch(p.x, p.y);
      for (let i = 0; i < 12 && !landed; i++) await sleep(40);
      for (const e of ['pointerdown', 'touchstart', 'click']) view.removeEventListener(e, mark, { capture: true });
      if (landed) { await sleep(80); return; }
    }
    press(el);
    await sleep(60);
  }

  /**
   * A point of the element with nothing over it, or null. Not simply its middle:
   * a link that wraps to a second line has its middle on somebody else's words.
   */
  function bare(el) {
    const own = el.getBoundingClientRect(), at = box(el);
    const rects = [...el.getClientRects()].filter((r) => r.width > 1 && r.height > 1).sort((a, b) => b.width * b.height - a.width * a.height).slice(0, 4);
    const root = el.getRootNode().elementFromPoint ? el.getRootNode() : el.ownerDocument;
    const V = el.ownerDocument.defaultView;
    for (const r of rects) for (const [fx, fy] of [[0.5, 0.5], [0.15, 0.5], [0.85, 0.5], [0.5, 0.2]]) {
      const x = r.left + r.width * fx, y = r.top + Math.min(r.height * fy, 200);
      if (x < 0 || y < 0 || x >= V.innerWidth || y >= V.innerHeight) continue;
      const hit = root.elementFromPoint(x, y);
      if (!hit || !(hit === el || el.contains(hit) || el.labels && [...el.labels].some((l) => l.contains(hit)))) continue;
      const g = { x: x - own.left + at.x, y: y - own.top + at.y };
      if (g.x >= 0 && g.y >= 0 && g.x < innerWidth && g.y < innerHeight) return g;
    }
    return null;
  }

  /** The same without a finger, for a page nobody is looking at. */
  function press(el) {
    const b = el.getBoundingClientRect(), W = el.ownerDocument.defaultView;
    const at = { bubbles: true, cancelable: true, composed: true, view: W, clientX: b.left + b.width / 2, clientY: b.top + b.height / 2, button: 0 };
    el.dispatchEvent(new W.PointerEvent('pointerdown', { ...at, pointerId: 1, isPrimary: true, pointerType: 'touch', buttons: 1 }));
    el.dispatchEvent(new W.MouseEvent('mousedown', { ...at, buttons: 1 }));
    if (el.focus) el.focus({ preventScroll: true });
    el.dispatchEvent(new W.PointerEvent('pointerup', { ...at, pointerId: 1, isPrimary: true, pointerType: 'touch' }));
    el.dispatchEvent(new W.MouseEvent('mouseup', at));
    if (el.click) el.click(); else el.dispatchEvent(new W.MouseEvent('click', at));
  }

  function setValue(el, value) {
    const W = el.ownerDocument.defaultView;
    const proto = el.localName === 'textarea' ? W.HTMLTextAreaElement : el.localName === 'select' ? W.HTMLSelectElement : W.HTMLInputElement;
    // Past the page framework's own copy of the setter, or it never notices.
    Object.getOwnPropertyDescriptor(proto.prototype, 'value').set.call(el, value);
    el.dispatchEvent(new W.Event('input', { bubbles: true, composed: true }));
    el.dispatchEvent(new W.Event('change', { bubbles: true, composed: true }));
  }

  /** Where on the glass: a point [x, y], or the middle of something. */
  async function spot(what) {
    if (Array.isArray(what)) return what;
    const el = await meet(what);
    el.scrollIntoView({ block: 'center', inline: 'nearest', behavior: 'instant' });
    await sleep(50);
    const b = box(el);
    return [b.x + b.w / 2, b.y + b.h / 2];
  }

  /** Presses and holds, as for a long-press menu. */
  async function hold(what, ms = 700) { go(); const [x, y] = await spot(what); await touch(x, y, ms); await sleep(150); }

  /** Drags from one place to another: a slider, a card, a map, a signature. Points [x, y] or things; more points make a path. */
  async function drag(...stops) {
    go();
    const path = [];
    for (const p of stops) path.push(await spot(p));
    await hand({ path: path.map(glass), ms: 200 + 250 * path.length }, 4000 + 400 * path.length);
    await sleep(150);
  }

  /** A key, alone or with others: "Enter", "Escape", "Tab", "ArrowDown", "Backspace", "ctrl+a". Goes to whatever has the focus. */
  async function key(name) { go(); await hand({ key: String(name) }); await sleep(80); }

  /** Types into whatever has the focus, letter by letter, wherever that is. */
  async function keys(text) { go(); await hand({ text: String(text) }, 1500 + 40 * String(text).length); await sleep(80); }

  /** Writes in a field, replacing what is there. { enter: true } sends it; { add: true } keeps what was there. */
  async function type(what, text, { enter = false, add = false } = {}) {
    go();
    let el = await meet(what);
    if (typeof what === 'string') el = find(what, 'edit') || el;
    if (!el.matches(EDIT)) el = el.control || el.querySelector(EDIT) || (el.closest('label, form, div') || el).querySelector(EDIT) || el;
    if (el.localName === 'select') return pick(el, text);
    if (!el.matches(EDIT) && !el.isContentEditable) throw new Error(`${JSON.stringify(cut(name(el), 60))} is not a field`);
    await ready(el);
    if (el.readOnly) throw new Error(`${JSON.stringify(cut(name(el), 60))} cannot be written in`);
    text = String(text);
    const D = el.ownerDocument, W = D.defaultView;
    el.scrollIntoView({ block: 'center', inline: 'nearest', behavior: 'instant' });
    el.focus({ preventScroll: true });
    if (el.isContentEditable) {
      const sel = W.getSelection(); sel.selectAllChildren(el);
      if (add) sel.collapseToEnd();
      text.split('\n').forEach((l, i) => { if (i) D.execCommand('insertParagraph'); if (l) D.execCommand('insertText', false, l); else if (!i && !add) D.execCommand('delete'); });
      if (norm(text) && !norm(el.innerText).includes(norm(text).slice(0, 40))) { el.textContent = (add ? el.textContent : '') + text; el.dispatchEvent(new W.InputEvent('input', { bubbles: true, composed: true, inputType: 'insertText', data: text })); }
    } else {
      const want = add ? el.value + text : text;
      const typed = !/^(date|time|datetime-local|month|week|number|range|color)$/.test(el.type || '');
      if (typed) {
        try { if (add) el.setSelectionRange(el.value.length, el.value.length); else el.select(); } catch (e) { /* some fields have no selection */ }
        if (text) D.execCommand('insertText', false, text); else D.execCommand('delete');
      }
      // A masked field ("(11) 9…") writes its own version of it: that is not a miss.
      if (el.value !== want && (!el.value || el.value.replace(/\W/g, '') !== want.replace(/\W/g, ''))) setValue(el, want);
      else el.dispatchEvent(new W.Event('change', { bubbles: true, composed: true }));
    }
    await sleep(40);
    if (enter) {
      const k = { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true, cancelable: true, composed: true };
      const go = el.dispatchEvent(new W.KeyboardEvent('keydown', k));
      el.dispatchEvent(new W.KeyboardEvent('keypress', k));
      if (go && el.form && el.localName !== 'textarea') el.form.requestSubmit ? el.form.requestSubmit() : el.form.submit();
      el.dispatchEvent(new W.KeyboardEvent('keyup', k));
    }
    return el.isContentEditable ? one(el.innerText) : el.type === 'password' ? '•••' : el.value;
  }

  /** Chooses in a list. */
  async function pick(what, option) {
    go();
    const el = await meet(what);
    if (el.localName !== 'select') {
      // The list may be drawn anywhere on the page, and what is chosen now is written on the control itself.
      await tap(el);
      const until = Date.now() + 4000;
      let o = null;
      while (!(o = find(option, 'option')) && Date.now() < until) { go(); await sleep(120); }
      return tap(o || option);
    }
    const q = norm(option);
    const o = [...el.options].find((o) => norm(o.text) === q || o.value === String(option)) || [...el.options].find((o) => norm(o.text).includes(q));
    if (!o) throw new Error(`no ${JSON.stringify(String(option))} in that list: ${[...el.options].map((o) => one(o.text)).slice(0, 40).join(' | ')}`);
    setValue(el, o.value);
    if (el.selectedOptions[0] !== o) { o.selected = true; el.dispatchEvent(new Event('change', { bubbles: true })); }
    return one(o.text);
  }

  /** Time, words that appear, a selector, or a condition. */
  async function wait(what, ms = 10000) {
    if (typeof what === 'number') return sleep(Math.min(what, 20000));
    const until = Date.now() + ms;
    for (;;) {
      go();
      const v = typeof what === 'function' ? await what() : find(what) || norm((lock() || document.body).innerText).includes(norm(what));
      if (v) return v === true ? undefined : v;
      if (Date.now() > until) throw new Error(`waited ${Math.round(ms / 1000)} s and ${typeof what === 'function' ? 'it did not happen' : JSON.stringify(what) + ' did not appear'}`);
      await sleep(120);
    }
  }

  /** "down", "up", "end", "top", or to something. */
  async function scroll(to = 'down') {
    go();
    if (to !== 'down' && to !== 'up' && to !== 'end' && to !== 'top') { (await meet(to)).scrollIntoView({ block: 'center', behavior: 'instant' }); return sleep(150); }
    // The page itself, or the pane that scrolls inside it.
    let e = document.scrollingElement || document.documentElement;
    if (e.scrollHeight <= innerHeight + 4) {
      let el = document.elementFromPoint(innerWidth / 2, innerHeight / 2);
      while (el && !(el.scrollHeight > el.clientHeight + 4 && /auto|scroll/.test(getComputedStyle(el).overflowY))) el = el.parentElement;
      if (el) e = el;
    }
    const h = Math.min(e.clientHeight, innerHeight) * 0.85;
    e.scrollTo({ top: to === 'top' ? 0 : to === 'end' ? e.scrollHeight : e.scrollTop + (to === 'up' ? -h : h), behavior: 'instant' });
    await sleep(250);
  }

  /** The page again as it was shown, whole. */
  const show = () => page(20000).lines.join('\n');

  /** All the words of the page, or of one part of it. */
  const read = (what) => (what === undefined ? lock() || document.body : need(what)).innerText.replace(/[ \t]+/g, ' ').replace(/\n\s*\n+/g, '\n').trim();

  /** Until the page has stopped moving: loaded, answered by its server, and nothing changed for a moment. */
  async function settle(quiet = 300, most = 6000) {
    const until = Date.now() + most;
    // On its way to another page: this one ends under us, and the next is the one to read.
    while (S.leaving && Date.now() - S.leaving < 12000) await sleep(50);
    S.leaving = 0;
    // Just opened and nothing on it: not the page yet. Many sites first send an empty one that checks who is
    // coming and then opens itself again; whatever was asked of it in between would be lost.
    const bare = () => !document.body || !/\S/.test(document.body.innerText) && ![...document.body.querySelectorAll('img, svg, canvas, video, iframe, input, button')].some(seen);
    while (bare() && Date.now() - S.since < 9000) await sleep(80);
    // A request asked just now is part of what was done; one that hangs for ever (a chat, a feed) is not.
    const waiting = () => [...S.asking].some((t) => Date.now() - t.at < 3000);
    while (document.readyState === 'loading' && Date.now() < until) await sleep(50);
    let last = Date.now();
    const o = new MutationObserver(() => { last = Date.now(); });
    o.observe(document, { childList: true, subtree: true, characterData: true, attributes: true, attributeFilter: ['class', 'hidden', 'disabled', 'aria-busy', 'open'] });
    while ((Date.now() - last < quiet || waiting()) && Date.now() < until) await sleep(50);
    o.disconnect();
  }

  // ------------------------------------------------------------- the run --
  function pack(v) {
    if (v === undefined || v === null) return null;
    if (v.nodeType === 1) return token(v, kind(v) || v.localName) + ' ' + cut(one(v.innerText), 300);
    if (typeof v === 'string') return v;
    if (v instanceof NodeList || v instanceof HTMLCollection || Array.isArray(v) && v.some((e) => e && e.nodeType === 1)) return [...v].map(pack).join('\n');
    try { return JSON.stringify(v, (k, e) => (e && e.nodeType === 1 ? pack(e) : e)); } catch (e) { return String(v); }
  }

  (async () => {
    /*SCRIPT*/
  })().then(
    (v) => { run.value = pack(v); run.done = true; },
    (e) => { run.error = String((e && e.message) || e); run.done = true; },
  );
  return 'started';
})("__ID__", __TOUCH__)

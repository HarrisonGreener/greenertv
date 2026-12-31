/* Aurora remote navigation for websites.
   Added to every page opened from Aurora's Home screen, so the remote works like it does in Netflix:
   the arrows jump between posters, links and buttons, a highlight shows where you are, OK opens it.
   While a video is playing: Left/Right skip 10 seconds, OK plays or pauses. */
(function auroraNavInit() {
  if (!document.body) { document.addEventListener('DOMContentLoaded', auroraNavInit); return; }
  if (window.__auroraNav) return;
  window.__auroraNav = true;
  var inFrame = window.top !== window;
  if (inFrame && (window.innerWidth < 400 || window.innerHeight < 220)) return;

  var SEL = 'a[href],button,input,select,textarea,video,iframe,summary,[role="button"],[role="link"],[role="tab"],[role="menuitem"],[onclick],[tabindex]:not([tabindex="-1"])';
  var current = null;
  var box = document.createElement('div');
  box.style.cssText = 'position:fixed;z-index:2147483647;pointer-events:none;border:4px solid #8fe3a0;border-radius:10px;' +
    'box-shadow:0 0 0 3px rgba(0,0,0,.55),0 0 24px rgba(143,227,160,.6);transition:all .14s ease;display:none';
  (document.body || document.documentElement).appendChild(box);

  function visible(el) {
    var r = el.getBoundingClientRect();
    if (r.width < 14 || r.height < 14) return false;
    if (r.bottom < -window.innerHeight * 3 || r.top > window.innerHeight * 4) return false;   // far away: skip for speed
    var s = getComputedStyle(el);
    if (s.visibility === 'hidden' || s.display === 'none' || parseFloat(s.opacity) < 0.1) return false;
    return true;
  }
  /* Many sites make "buttons" from plain boxes that only react to a mouse (server lists, episode
     pickers, play overlays). The page marks those with a pointer cursor, so treat anything with
     one as pressable too. Checked at most every 1.2 s, and only near the screen, to stay quick. */
  var POINTY = 'div,span,li,img,svg,i,label,p,h2,h3,h4,td,figure,picture';
  var pointerCache = [], pointerAt = 0;
  function pointerEls() {
    var now = Date.now();
    if (now - pointerAt < 1200) return pointerCache;
    pointerAt = now; pointerCache = [];
    var all = document.querySelectorAll(POINTY), n = Math.min(all.length, 4000);
    for (var i = 0; i < n; i++) {
      var el = all[i], r = el.getBoundingClientRect();
      if (r.width < 14 || r.height < 14 || r.bottom < -window.innerHeight || r.top > window.innerHeight * 2.5) continue;
      if (r.width > window.innerWidth * 0.9 && r.height > window.innerHeight * 0.6) continue;   // page-sized wrappers
      if (getComputedStyle(el).cursor !== 'pointer') continue;
      var par = el.parentElement;
      if (par && getComputedStyle(par).cursor === 'pointer') continue;                          // keep only the outermost
      pointerCache.push(el);
    }
    return pointerCache;
  }
  function candidates() {
    var all = Array.prototype.slice.call(document.querySelectorAll(SEL)).concat(pointerEls()), out = [], seen = [];
    for (var i = 0; i < all.length; i++) {
      var el = all[i];
      if (seen.indexOf(el) >= 0 || !visible(el)) continue;
      seen.push(el);
      // Prefer the outer link over things inside it (a poster image inside its link).
      var p = el.parentElement, inner = false;
      while (p) { if (p !== document.body && p.matches && p.matches('a[href],button,[role="button"]') && visible(p)) { inner = true; break; } p = p.parentElement; }
      if (!inner) out.push(el);
    }
    return out;
  }
  new MutationObserver(function () { pointerAt = 0; }).observe(document.documentElement, { childList: true, subtree: true });
  function center(r) { return { x: r.left + r.width / 2, y: r.top + r.height / 2 }; }

  function pick(dir) {
    var list = candidates();
    if (!list.length) return null;
    if (!current || !document.contains(current) || !visible(current)) {
      // Start with the first thing near the top of the screen.
      var best = null, bs = 1e12;
      list.forEach(function (el) { var r = el.getBoundingClientRect(); if (r.bottom < 0) return; var s = r.top * 3 + r.left; if (s < bs) { bs = s; best = el; } });
      return best || list[0];
    }
    var cr = current.getBoundingClientRect(), c = center(cr), best2 = null, score = 1e12;
    list.forEach(function (el) {
      if (el === current || current.contains(el) || el.contains(current)) return;
      var r = el.getBoundingClientRect(), p = center(r), dx = p.x - c.x, dy = p.y - c.y, along, across, overlap;
      if (dir === 'left')  { if (r.right > cr.left + 4) return; along = cr.left - r.right; across = dy; overlap = Math.min(r.bottom, cr.bottom) - Math.max(r.top, cr.top); }
      if (dir === 'right') { if (r.left < cr.right - 4) return; along = r.left - cr.right; across = dy; overlap = Math.min(r.bottom, cr.bottom) - Math.max(r.top, cr.top); }
      if (dir === 'up')    { if (r.bottom > cr.top + 4) return; along = cr.top - r.bottom; across = dx; overlap = Math.min(r.right, cr.right) - Math.max(r.left, cr.left); }
      if (dir === 'down')  { if (r.top < cr.bottom - 4) return; along = r.top - cr.bottom; across = dx; overlap = Math.min(r.right, cr.right) - Math.max(r.left, cr.left); }
      // Things in the same row/column win; then the nearest.
      var s = Math.max(0, along) + Math.abs(across) * (overlap > 0 ? 0.3 : 2.5);
      if (s < score) { score = s; best2 = el; }
    });
    return best2;
  }

  /* The box that scrolls around an element: a menu, a side list, or the page itself. */
  function scrollable(p) {
    if (!p || p === document.body || p === document.documentElement) return false;
    if (p.scrollHeight <= p.clientHeight + 20) return false;
    var o = getComputedStyle(p).overflowY;
    return o === 'auto' || o === 'scroll' || o === 'overlay';
  }
  function scroller(el) {
    var p = el && el.parentElement;
    while (p) { if (scrollable(p)) return p; p = p.parentElement; }
    return document.scrollingElement || document.documentElement;
  }
  /* Scroll the list you're in; if the page itself doesn't scroll, the biggest scrolling box on screen. */
  function scrollStep(dy) {
    var base = (current && document.contains(current)) ? current : document.elementFromPoint(window.innerWidth / 2, window.innerHeight / 2);
    var s = scroller(base), root = document.scrollingElement || document.documentElement;
    if (s === root && root.scrollHeight <= window.innerHeight + 20) {
      var all = document.querySelectorAll('div,main,section,ul,ol,nav,aside'), best = null, ba = 0;
      for (var i = 0; i < all.length && i < 3000; i++) {
        var el = all[i]; if (!scrollable(el)) continue;
        var r = el.getBoundingClientRect(), a = Math.max(0, r.width) * Math.max(0, Math.min(r.bottom, window.innerHeight) - Math.max(r.top, 0));
        if (a > ba) { ba = a; best = el; }
      }
      if (best) s = best;
    }
    if (s === root) window.scrollBy({ top: dy, behavior: 'smooth' }); else s.scrollBy({ top: dy, behavior: 'smooth' });
    setTimeout(function () { pointerAt = 0; }, 350);       // new things scrolled into view
  }
  window.__auroraScroll = scrollStep;

  function show(el) {
    current = el;
    var r = el.getBoundingClientRect();
    // Keep it on screen, like a TV row scrolling.
    var sc = scroller(el), clipped = false;
    if (sc && sc !== document.scrollingElement) { var sr = sc.getBoundingClientRect(); clipped = r.top < sr.top + 8 || r.bottom > sr.bottom - 8; }
    if (clipped || r.top < window.innerHeight * 0.12 || r.bottom > window.innerHeight * 0.88) {
      try { el.scrollIntoView({ block: 'center', inline: 'nearest', behavior: 'smooth' }); }
      catch (e) { window.scrollBy({ top: r.top - window.innerHeight * 0.35, behavior: 'smooth' }); }
    }
    // Scroll sideways rows (carousels) to bring the item in.
    var p = el.parentElement;
    while (p && p !== document.body) {
      if (p.scrollWidth > p.clientWidth + 20) { var pr = p.getBoundingClientRect(); if (r.left < pr.left || r.right > pr.right) p.scrollBy({ left: r.left - pr.left - pr.width * 0.3, behavior: 'smooth' }); break; }
      p = p.parentElement;
    }
    setTimeout(place, 220); place();
    // Text boxes only take focus when you press OK on them (which opens Aurora's keyboard).
    if (!isTextBox(el)) { try { el.focus({ preventScroll: true }); } catch (e) {} }
    else if (document.activeElement && document.activeElement !== document.body) { try { document.activeElement.blur(); } catch (e) {} }
    // Act as if a mouse is over it, so hover-only menus and play buttons appear.
    try {
      var c = center(el.getBoundingClientRect());
      ['pointerover', 'mouseover', 'mouseenter', 'mousemove'].forEach(function (t) {
        el.dispatchEvent(new MouseEvent(t, { bubbles: t !== 'mouseenter', clientX: c.x, clientY: c.y, view: window }));
      });
    } catch (e) {}
  }
  function place() {
    if (!current || !document.contains(current)) { box.style.display = 'none'; return; }
    var r = current.getBoundingClientRect();
    box.style.display = 'block';
    box.style.left = (r.left - 5) + 'px'; box.style.top = (r.top - 5) + 'px';
    box.style.width = (r.width + 10) + 'px'; box.style.height = (r.height + 10) + 'px';
  }
  window.addEventListener('scroll', place, true);
  window.addEventListener('resize', place);

  function playingVideo() {
    var vids = document.querySelectorAll('video');
    for (var i = 0; i < vids.length; i++) {
      var v = vids[i], r = v.getBoundingClientRect();
      if (r.width > window.innerWidth * 0.55 && (!v.paused || document.fullscreenElement)) return v;
    }
    return null;
  }

  function activate(el) {
    var tag = el.tagName;
    if (isTextBox(el)) { openKb(el); return; }
    if (tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT') { el.focus(); el.click(); return; }
    if (tag === 'VIDEO') { if (el.paused) el.play(); else el.pause(); return; }
    // A video player embedded from another site: Aurora can't reach inside it, so press its
    // middle to start it, then hand the remote to the player (it understands keyboard keys).
    var frame = tag === 'IFRAME' ? el : (el.querySelector && el.querySelector('iframe'));
    if (frame && frame.getBoundingClientRect().width > window.innerWidth * 0.3) { enterPlayer(frame); return; }
    // A real tap at the centre works for sites that ignore click(). Inside a player frame the screen position
    // isn't known (the frame can't see where it sits on the page), so press the button directly there.
    var r = el.getBoundingClientRect(), c = center(r);
    if (window.AuroraSite && !inFrame) window.AuroraSite.tap(c.x, c.y, window.innerWidth);
    else press(el, c);
  }

  /* ---------- watching vs controls (Netflix style) ----------
     While a video plays and nothing is highlighted: Left/Right skip 10 s, OK pauses or plays, Up/Down bring up
     the player's own controls with the highlight on its bar. The highlight then moves between the player's real
     buttons and menus, and hides again after a few seconds without a press. */
  var navActive = false, idleT = null;
  function tellNative(on) { if (window.AuroraSite && window.AuroraSite.innerControls) window.AuroraSite.innerControls(on); }
  function wake() {                                              // keep the player's own controls showing
    var tgt = playingVideo() || document.querySelector('video') || document.body, r = tgt.getBoundingClientRect();
    ['pointermove', 'mousemove', 'mouseover'].forEach(function (t) {
      try { tgt.dispatchEvent(new MouseEvent(t, { bubbles: true, clientX: r.left + r.width / 2, clientY: r.bottom - 40, view: window })); } catch (e) {}
    });
  }
  function controlsOff() { navActive = false; current = null; box.style.display = 'none'; clearTimeout(idleT); tellNative(false); }
  function idle() { clearTimeout(idleT); idleT = setTimeout(function () { if (playingVideo()) controlsOff(); }, 4000); }
  function controlsOn() {
    navActive = true; wake(); tellNative(true);
    setTimeout(function () {
      var vh = window.innerHeight, best = null, bs = 1e12;
      candidates().forEach(function (el) {
        var r = el.getBoundingClientRect(); if (r.bottom < 0 || r.top > vh || el.tagName === 'VIDEO') return;
        var s = (vh - r.bottom) * 3 + r.left; if (r.top < vh * 0.55) s += 1e6;   // the control bar along the bottom first
        if (s < bs) { bs = s; best = el; }
      });
      if (best) show(best); idle();
    }, 180);
  }
  function stop(e) { e.preventDefault(); e.stopPropagation(); }

  function press(el, c) {
    var o = { bubbles: true, cancelable: true, clientX: c.x, clientY: c.y, view: window, button: 0 };
    try {
      el.dispatchEvent(new PointerEvent('pointerdown', o)); el.dispatchEvent(new MouseEvent('mousedown', o));
      el.dispatchEvent(new PointerEvent('pointerup', o)); el.dispatchEvent(new MouseEvent('mouseup', o));
    } catch (e) {}
    el.click();
    setTimeout(function () { pointerAt = 0; }, 250);        // a menu may have opened: look again
  }

  document.addEventListener('keydown', function (e) {
    if (!e.isTrusted) return;                                // our own Enter after typing, not the remote
    var k = e.keyCode;
    var dir = { 37: 'left', 38: 'up', 39: 'right', 40: 'down' }[k];
    var v = playingVideo();
    var bp = (dir === 'down' || k === 13) && !navActive ? bigPlayer() : null;
    // A player from another site that is running Aurora's navigation inside it: hand the remote over.
    if (bp && bp.tagName === 'IFRAME' && bp.__auroraInner) { enterPlayer(bp, true); stop(e); return; }
    if (v && !navActive) {
      if (k === 37) { v.currentTime = Math.max(0, v.currentTime - 10); wake(); stop(e); return; }
      if (k === 39) { v.currentTime = Math.min(v.duration || 1e9, v.currentTime + 10); wake(); stop(e); return; }
      if (k === 13) { if (v.paused) v.play(); else v.pause(); wake(); stop(e); return; }
      if (dir === 'up' || dir === 'down') { controlsOn(); stop(e); return; }
    }
    // A big video in this page that isn't playing: OK plays it, Down brings up its controls.
    if (bp && bp.tagName === 'VIDEO') {
      if (k === 13) { bp.play(); wake(); stop(e); return; }
      controlsOn(); stop(e); return;
    }
    // A player Aurora can't reach inside: read its buttons off the screen instead (the native side).
    if (bp && window.AuroraSite && window.AuroraSite.controls) {
      var br = bp.getBoundingClientRect();
      window.AuroraSite.controls(Math.max(0, br.left), Math.max(0, br.top), Math.min(br.width, window.innerWidth), Math.min(br.height, window.innerHeight), window.innerWidth);
      stop(e); return;
    }
    if (navActive) idle();
    if (dir) {
      var next = pick(dir);
      if (next) show(next);
      else if (dir === 'down' || dir === 'up') scrollStep(dir === 'down' ? 400 : -400);
      stop(e);
    } else if (k === 13 && current && document.contains(current)) {
      activate(current); stop(e);
    }
  }, true);

  /* ---------- talking between the page and the players inside it ---------- */
  function post(win, msg) { try { win.postMessage({ aurora: msg }, '*'); } catch (e) {} }
  function childFrames() { return Array.prototype.slice.call(document.querySelectorAll('iframe')); }
  window.addEventListener('message', function (e) {
    var m = e.data && e.data.aurora; if (!m) return;
    if (m === 'ready') {                                   // a player below runs Aurora's navigation itself
      childFrames().forEach(function (f) { if (f.contentWindow === e.source) f.__auroraInner = true; });
      if (inFrame) post(window.parent, 'ready');
      return;
    }
    if (e.source !== window.parent) return;                // instructions only come from the page above
    if (m === 'controls') {
      var bf = bigPlayer();
      if (bf && bf.tagName === 'IFRAME' && bf.__auroraInner) { try { bf.focus(); } catch (x) {} post(bf.contentWindow, 'controls'); return; }
      try { window.focus(); } catch (x) {}
      controlsOn();
    } else if (m === 'hide' || m === 'leave') {
      controlsOff();
      childFrames().forEach(function (f) { post(f.contentWindow, m); });
    }
  });
  // A frame with a video in it tells the pages above (and Aurora) that the remote can work inside it.
  if (inFrame) {
    var tries = 0, ann = setInterval(function () {
      var has = !!document.querySelector('video');
      if (has || ++tries > 60) {
        clearInterval(ann);
        if (has) { post(window.parent, 'ready'); if (window.AuroraSite && window.AuroraSite.frameNav) window.AuroraSite.frameNav(); }
      }
    }, 500);
  }
  // Pages that load more as you go: keep the highlight in the right place.
  setInterval(place, 600);

  /* ---------- player mode: embedded video players ----------
     The remote's keys go straight into the player, mapped by the native side:
     OK = play/pause (Space), Left/Right = skip, Up = full screen (F), Back = leave the player. */
  var playerFrame = null;
  function enterPlayer(frame, inner) {
    playerFrame = frame;
    if (inner || frame.__auroraInner) {
      try { frame.focus(); } catch (e) {}
      post(frame.contentWindow, 'controls');
      current = null; box.style.display = 'none';
      if (window.AuroraSite && window.AuroraSite.player) window.AuroraSite.player(true);
      return;
    }
    var r = frame.getBoundingClientRect();
    if (r.top < 0 || r.bottom > window.innerHeight) window.scrollBy({ top: r.top - (window.innerHeight - r.height) / 2 });
    r = frame.getBoundingClientRect();
    var c = center(r);
    if (window.AuroraSite) window.AuroraSite.tap(c.x, c.y, window.innerWidth);
    setTimeout(function () { try { frame.focus(); } catch (e) {} }, 150);
    current = frame; place();
    box.style.borderColor = '#ffffff';
    sendRect();
    if (window.AuroraSite && window.AuroraSite.player) window.AuroraSite.player(true);
  }
  // The video or embedded player covering most of the screen, if there is one.
  function bigPlayer() {
    var vw = window.innerWidth, vh = window.innerHeight, best = null, ba = 0;
    var els = document.querySelectorAll('video, iframe');
    for (var i = 0; i < els.length; i++) {
      var r = els[i].getBoundingClientRect();
      var w = Math.max(0, Math.min(r.right, vw) - Math.max(r.left, 0)), h = Math.max(0, Math.min(r.bottom, vh) - Math.max(r.top, 0));
      if (w * h > ba) { ba = w * h; best = els[i]; }
    }
    return ba > vw * vh * 0.45 ? best : null;
  }
  // Where the player sits on screen, so the native side can put the pointer on its control bar.
  function sendRect() {
    if (!playerFrame || !window.AuroraSite || !window.AuroraSite.playerRect) return;
    var r = playerFrame.getBoundingClientRect();
    window.AuroraSite.playerRect(r.left, r.top, r.width, r.height, window.innerWidth);
  }
  function leavePlayer() {
    if (!playerFrame) return false;
    post(playerFrame.contentWindow, 'leave');
    playerFrame = null;
    box.style.borderColor = '#8fe3a0';
    try { document.activeElement && document.activeElement.blur(); window.focus(); } catch (e) {}
    if (window.AuroraSite && window.AuroraSite.player) window.AuroraSite.player(false);
    return true;
  }
  window.__auroraPlayer = { leave: leavePlayer, rect: sendRect, hide: function () { if (playerFrame) post(playerFrame.contentWindow, 'hide'); } };

  /* ---------- Aurora's keyboard, for text boxes on websites ----------
     The same layout as Aurora's own keyboard: an a–z then 0–9 grid (6 across), Space / Delete /
     Clear along the top, #+= for symbols, Done. Left/Right wrap. Rewind = Delete, Fast-forward =
     Space, Play = Done (the native side forwards those). Fire TV's own keyboard is switched off
     on website screens, so this is the one that appears. Lives in a shadow root so the site's
     styles can't touch it. */
  var TEXT_TYPES = /^(text|search|email|url|tel|password|number|)$/i;
  function isTextBox(el) {
    if (!el || !el.tagName) return false;
    if (el.tagName === 'TEXTAREA') return !el.readOnly && !el.disabled;
    if (el.isContentEditable) return true;
    return el.tagName === 'INPUT' && TEXT_TYPES.test(el.getAttribute('type') || '') && !el.readOnly && !el.disabled;
  }
  var GRID = 'abcdefghijklmnopqrstuvwxyz1234567890'.split('');
  var SYMS = ['.', '-', '_', '@', '/', ':', '&', "'", '!', '?', ',', '+', '#', '(', ')', '=', '%', '*', '~', '$', '"', ';', '<', '>'];
  var LBL = { SPACE: 'Space', DEL: '\u232b Delete', CLEAR: 'Clear', SYM: '#+=', ABC: 'abc', DONE: 'Done', SHIFT: '\u21e7 Aa' };
  var kb = null;   // { el, value, layout, caps, idx, host, root }

  function kbRows() {
    var rows = [[{ k: 'SPACE', c: 'act wide' }, { k: 'DEL', c: 'act wide' }, { k: 'CLEAR', c: 'act' }]];
    var keys = kb.layout === 'abc' ? GRID : SYMS;
    for (var i = 0; i < keys.length; i += 6) rows.push(keys.slice(i, i + 6).map(function (k) { return { k: k }; }));
    rows.push([{ k: 'SHIFT', c: 'act' }, { k: kb.layout === 'abc' ? 'SYM' : 'ABC', c: 'act' }, { k: 'DONE', c: 'go wide' }]);
    return rows;
  }
  function esc(s) { return String(s).replace(/[&<>"]/g, function (c) { return { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]; }); }
  function kbRender() {
    var h = '<style>' +
      ':host{all:initial}' +
      '.wrap{position:fixed;inset:0;z-index:2147483647;background:rgba(8,9,11,.72);font-family:Roboto,"Amazon Ember",Arial,sans-serif;color:#e9eaee}' +
      '.panel{position:absolute;left:0;right:0;bottom:0;padding:3.5vh 6vw 5vh;background:#111215;border-top:1px solid #2a2d36;display:grid;grid-template-columns:40vw 1fr;gap:4vw;align-items:center}' +
      '.keys{display:flex;flex-direction:column;gap:1vh}.row{display:flex;gap:.6vw}' +
      '.key{flex:1;height:6.2vh;border-radius:10px;background:#24272f;display:flex;align-items:center;justify-content:center;font-size:1.7vw;font-weight:500;transition:transform .12s}' +
      '.key.act{font-size:1.05vw;font-weight:600;color:#c9cbd2}.key.wide{flex:2.2}' +
      '.key.go{background:#8fe3a0;color:#0b1a12;font-weight:700;font-size:1.15vw}' +
      '.key.on{background:#fff;color:#111;transform:scale(1.08)}.key.go.on{background:#c9f5d2}' +
      '.caps .key:not(.act):not(.go){text-transform:uppercase}' +
      '.label{font-size:1.1vw;color:#9a9aa0}' +
      '.field{margin-top:1.6vh;padding:1.8vh 0;border-bottom:3px solid #3a3d47;font-size:3vw;font-weight:600;white-space:nowrap;overflow:hidden;direction:rtl;text-align:left}' +
      '.field span{direction:ltr;unicode-bidi:plaintext}.ph{color:#8a8c93;font-weight:400}' +
      '.caret{color:#8fe3a0;font-weight:300;animation:b 1s steps(1) infinite}@keyframes b{50%{opacity:0}}' +
      '.hint{margin-top:3vh;font-size:1vw;color:#9a9ca4;line-height:2}.hint b{padding:.2vh .5vw;margin-right:.4vw;border-radius:6px;background:#24272f;color:#e9eaee}' +
      '</style><div class="wrap"><div class="panel"><div class="keys' + (kb.caps ? ' caps' : '') + '">';
    kbRows().forEach(function (row, r) {
      h += '<div class="row">' + row.map(function (o) {
        return '<div class="key ' + (o.c || '') + '" data-r="' + r + '" data-k="' + esc(o.k) + '">' + esc(LBL[o.k] || o.k) + '</div>';
      }).join('') + '</div>';
    });
    var shown = kb.secret ? kb.value.replace(/./g, '\u2022') : kb.value;
    h += '</div><div><div class="label">' + esc(kb.label) + '</div><div class="field"><span>' +
      (kb.value ? esc(shown) + '<span class="caret">|</span>' : '<span class="ph">Start typing</span>') + '</span></div>' +
      '<div class="hint"><b>Rewind</b>Delete &nbsp; <b>Fast-forward</b>Space &nbsp; <b>Play</b>Done &nbsp; <b>Back</b>Close</div></div></div></div>';
    kb.root.innerHTML = h;
    kbFocus(kb.idx);
  }
  function kbKeys() { return Array.prototype.slice.call(kb.root.querySelectorAll('.key')); }
  function kbFocus(i) { var l = kbKeys(); kb.idx = Math.max(0, Math.min(i, l.length - 1)); l.forEach(function (el, k) { el.classList.toggle('on', k === kb.idx); }); }
  function kbMove(dir) {
    var l = kbKeys(), cur = l[kb.idx], r = +cur.dataset.r, row = l.filter(function (e) { return +e.dataset.r === r; }), i = row.indexOf(cur);
    if (dir === 'left' || dir === 'right') return kbFocus(l.indexOf(row[(i + (dir === 'left' ? -1 : 1) + row.length) % row.length]));
    var n = +l[l.length - 1].dataset.r + 1, nr = (r + (dir === 'up' ? -1 : 1) + n) % n, cb = cur.getBoundingClientRect(), cx = cb.left + cb.width / 2, best = null, bd = 1e9;
    l.forEach(function (e) { if (+e.dataset.r !== nr) return; var b = e.getBoundingClientRect(), d = Math.abs(b.left + b.width / 2 - cx); if (d < bd) { bd = d; best = e; } });
    if (best) kbFocus(l.indexOf(best));
  }
  // Put text into the site's box in a way React/Vue sites notice, so live search updates as you type.
  function writeValue(el, v) {
    if (el.isContentEditable) { el.textContent = v; }
    else {
      var proto = el.tagName === 'TEXTAREA' ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
      var setter = Object.getOwnPropertyDescriptor(proto, 'value').set;
      setter.call(el, v);
    }
    el.dispatchEvent(new Event('input', { bubbles: true }));
  }
  function enterKey(el, type) {
    var ev = new KeyboardEvent(type, { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true, cancelable: true });
    return el.dispatchEvent(ev);
  }
  function kbPress(k) {
    if (!kb) return;
    var v = kb.value;
    if (k === 'DEL') v = v.slice(0, -1);
    else if (k === 'SPACE') v += ' ';
    else if (k === 'CLEAR') v = '';
    else if (k === 'SHIFT') { kb.caps = !kb.caps; kb.manualCaps = true; return kbRender(); }
    else if (k === 'SYM' || k === 'ABC') { kb.layout = k === 'SYM' ? 'sym' : 'abc'; kbRender(); var l = kbKeys(); for (var j = 0; j < l.length; j++) if (l[j].dataset.k === (k === 'SYM' ? 'ABC' : 'SYM')) kbFocus(j); return; }
    else if (k === 'DONE') return kbDone();
    else if (v.length < 500) { v += kb.caps ? k.toUpperCase() : k; kb.caps = false; kb.manualCaps = false; }   // Shift is for one letter
    kb.value = v;
    writeValue(kb.el, v);
    kbRender();
  }
  function kbDone() {
    var el = kb.el;
    writeValue(el, kb.value);
    el.dispatchEvent(new Event('change', { bubbles: true }));
    kbClose();
    // Press Enter on the box; if the site doesn't handle it, submit its form (a search, a sign-in).
    var go = enterKey(el, 'keydown');
    enterKey(el, 'keypress');
    enterKey(el, 'keyup');
    if (go && el.form && el.tagName !== 'TEXTAREA') {
      try { if (el.form.requestSubmit) el.form.requestSubmit(); else el.form.submit(); } catch (e) {}
    }
  }
  function kbClose() {
    if (!kb) return;
    try { kb.host.remove(); } catch (e) {}
    kb = null;
    if (window.AuroraSite && window.AuroraSite.keyboard) window.AuroraSite.keyboard(false);
  }
  function openKb(el) {
    if (kb) return;
    var host = document.createElement('div');
    (document.body || document.documentElement).appendChild(host);
    var root = host.attachShadow ? host.attachShadow({ mode: 'open' }) : host;
    var label = el.getAttribute('aria-label') || el.getAttribute('placeholder') || el.getAttribute('name') || 'Type here';
    var val = el.isContentEditable ? el.textContent : (el.value || '');
    var t = (el.getAttribute('type') || '').toLowerCase();
    kb = { el: el, value: val, layout: 'abc', idx: 3, host: host, root: root, label: label, secret: t === 'password',
           caps: false, manualCaps: false };
    // Don't give the box focus (focus is what summons Fire TV's keyboard); if it already has it, take it away.
    if (document.activeElement === el) { try { el.blur(); } catch (e) {} }
    current = el; place();
    if (window.AuroraSite && window.AuroraSite.keyboard) window.AuroraSite.keyboard(true);
    kbRender();
  }
  /* From Aurora's Search: find the site's search box, type the words and submit. If the box is
     hidden behind a search icon, press the icon first and look again. Returns true if found. */
  function findSearchBox() {
    var sel = 'input[type="search"],input[name="q"],input[name="s"],input[name="query"],input[name="keyword"],input[name*="search" i],' +
              'input[placeholder*="search" i],input[aria-label*="search" i],input[id*="search" i],input[class*="search" i]';
    var all = document.querySelectorAll(sel);
    for (var i = 0; i < all.length; i++) if (isTextBox(all[i]) && all[i].getBoundingClientRect().width > 0) return all[i];
    return all.length && isTextBox(all[0]) ? all[0] : null;
  }
  function typeInto(el, q) {
    writeValue(el, q);
    el.dispatchEvent(new Event('change', { bubbles: true }));
    var go = enterKey(el, 'keydown'); enterKey(el, 'keypress'); enterKey(el, 'keyup');
    if (go && el.form) { try { if (el.form.requestSubmit) el.form.requestSubmit(); else el.form.submit(); } catch (e) {} }
  }
  window.__auroraFind = function (q) {
    var el = findSearchBox();
    if (el) { typeInto(el, q); return true; }
    var icon = document.querySelector('[class*="search" i] button,button[class*="search" i],a[class*="search" i],[aria-label*="search" i],[class*="search-icon" i],[class*="search" i] svg');
    if (!icon) return false;
    try { (icon.closest('button,a,[role="button"]') || icon).click(); } catch (e) {}
    setTimeout(function () { var el2 = findSearchBox(); if (el2) typeInto(el2, q); }, 500);
    return true;
  };

  // Called by the native side for the remote's media keys and Back while the keyboard is open.
  window.__auroraKb = { key: kbPress, close: kbClose, open: function () { return !!kb; },
    info: function () { return kb ? JSON.stringify({ label: String(kb.label).slice(0, 60), value: kb.secret ? '' : String(kb.value).slice(0, 500), secret: !!kb.secret }) : ''; } };
  // The phone remote (SiteActivity.phone). Scrolling moves whatever is under the pointer, or else the page.
  window.__auroraPhone = {
    scroll: function (d, x, y) {
      var el = document.elementFromPoint(Math.min(x, window.innerWidth - 2), Math.min(y, window.innerHeight - 2));
      for (; el && el !== document.body && el !== document.documentElement; el = el.parentElement) {
        if (el.scrollHeight > el.clientHeight + 4 && /auto|scroll/.test(getComputedStyle(el).overflowY)) { var was = el.scrollTop; el.scrollTop += d; if (el.scrollTop !== was) return; }
      }
      window.scrollBy({ top: d, left: 0, behavior: 'instant' });
    },
    text: function (v) { if (!kb) return; kb.value = String(v).slice(0, 500); writeValue(kb.el, kb.value); kbRender(); },
    enter: function () { if (kb) kbDone(); },
    kb: function () { if (!kb) { var el = findSearchBox(); if (el) openKb(el); } },
    zoom: function (d) { var r = document.documentElement, z = Math.max(1, Math.min(2.5, (parseFloat(r.style.zoom) || 1) + d * .25)); r.style.zoom = z === 1 ? '' : z; }
  };

  window.addEventListener('keydown', function (e) {
    if (!kb || !e.isTrusted) return;
    var k = e.keyCode, dir = { 37: 'left', 38: 'up', 39: 'right', 40: 'down' }[k];
    if (dir) kbMove(dir);
    else if (k === 13 || k === 23) { var el = kbKeys()[kb.idx]; if (el) kbPress(el.dataset.k); }
    else if (k === 8) kbPress('DEL');
    else if (k === 27) kbClose();
    else if (e.key && e.key.length === 1) kbPress(e.key === ' ' ? 'SPACE' : e.key);
    else return;
    e.preventDefault(); e.stopImmediatePropagation();
  }, true);

  // A text box chosen another way (the pointer, or a site's own "search" button) opens it too.
  var lastUser = 0;
  ['keydown', 'pointerdown', 'mousedown', 'touchstart'].forEach(function (t) { window.addEventListener(t, function () { lastUser = Date.now(); }, true); });
  document.addEventListener('focusin', function (e) {
    if (!kb && isTextBox(e.target) && Date.now() - lastUser < 1500) openKb(e.target);
  }, true);
})();

'use strict';
/* Make it yours: the phone's Customise tab. The phone sends one change at a time, it shows on Home straight away and is
   kept on this Fire TV like any other choice. The TV answers with how everything stands now. */
const Y_KEPT = ['layout', 'back', 'backWas', 'accent', 'bg', 'bgStyle', 'focus', 'widgets', 'wStyle', 'wSide', 'size', 'easy', 'h24', 'order', 'hidden', 'extra', 'sites', 'offSites'];
let yUndo = [], yKey = '', yAt = 0;
const ySnap = () => { const o = {}; Y_KEPT.forEach(k => { o[k] = P[k] === undefined ? null : P[k]; }); return JSON.stringify(o); };

/* Any colour at all, kept light enough to read on the dark background, with a background to match. */
function ownColour(hex){
  const [r, g, b] = [1, 3, 5].map(i => parseInt(hex.slice(i, i + 2), 16) / 255), hi = Math.max(r, g, b), lo = Math.min(r, g, b), d = hi - lo, l = (hi + lo) / 2;
  const s = d ? d / (1 - Math.abs(2 * l - 1)) : 0, h = !d ? 0 : hi === r ? ((g - b) / d + 6) % 6 : hi === g ? (b - r) / d + 2 : (r - g) / d + 4;
  const make = (s, l) => '#' + [0, 8, 4].map(n => { const k = (n + h * 2) % 12; return Math.round(255 * (l - s * Math.min(l, 1 - l) * Math.max(-1, Math.min(k - 3, 9 - k, 1)))).toString(16).padStart(2, '0'); }).join('');
  let a = clamp(l, .6, .97), c = make(s, a);
  const light = x => { const v = [1, 3, 5].map(i => { const q = parseInt(x.slice(i, i + 2), 16) / 255; return q <= .03928 ? q / 12.92 : Math.pow((q + .055) / 1.055, 2.4); }); return .2126 * v[0] + .7152 * v[1] + .0722 * v[2]; };
  while (light(c) < .28 && a < .97) c = make(s, a += .02);       // blue and purple look darker than they measure
  return { accent:c, bg:make(Math.min(s, .3), .062), bgStyle:'plain' };
}
const yOff = () => CORE.filter(c => P.hidden.indexOf(c.id) >= 0 && findCore(c)).map(c => ({ k:c.id, n:c.name }))
  .concat((P.offSites || []).map(s => ({ k:'site:' + s.id, n:s.name })))
  .concat((() => { const on = new Set(homeItems().filter(x => x.app).map(x => x.app.pkg)), core = new Set(CORE.map(findCore).filter(Boolean).map(a => a.pkg)); return installed.filter(a => !on.has(a.pkg) && !core.has(a.pkg)).map(a => ({ k:a.pkg, n:a.label })).sort((a, b) => a.n.localeCompare(b.n)); })());

function yoursNow(){
  const pics = { photo:daily && daily.photo && daily.photo.i || '' };
  if (back && back.kind !== 'mine' && /^https:/.test(back.src)) pics[back.kind] = back.src.replace(/([?&]w(?:idth)?=)1920/, '$1320');
  return { layout:P.layout, layouts:LAYOUTS, slots:SLOTS[P.layout], names:slotNames(P.layout), wstyle:P.wStyle || 'open', wstyles:WSTYLES, wside:canSide() ? sideNow() : '', wsides:WSIDES, back:P.back, backs:BACKS.concat([['mine', 'Your photos']]).map(b => [b[0], b[1], b[0] === 'mine' ? alb.list[0] || '' : pics[b[0]] || '']),
    accent:P.accent, bg:P.bg, looks:LOOKS.map(l => [l[0], l[1].accent]), widgets:(P.widgets && P.widgets.length === 3 ? P.widgets : ['football', 'news', 'weather']), all:WIDGETS,
    size:P.size || 'm', sizes:SIZES.map(s => [s[0], s[1]]), easy:!!P.easy, h24:!!P.h24, apps:homeItems().filter(i => !i.special).map(i => ({ k:i.key, n:itemName(i) })), off:yOff().slice(0, 80), undo:yUndo.length };
}
function tellYours(){ const s = JSON.stringify({ look:yoursNow() }); if (NATIVE) { if (NATIVE.phoneLook) NATIVE.phoneLook(s); } else window.PREVIEW_LOOK = s; }

const yDo = {
  layout(v){ if (SLOTS.hasOwnProperty(v)) P.layout = v; },
  wstyle(v){ if (WSTYLES.some(s => s[0] === v)) P.wStyle = v; },
  wside(v){ if (WSIDES.some(s => s[0] === v)) P.wSide = v; },
  back(v){ if (v === 'mine') { if (alb.list.length) albumHome(true); } else if (BACKS.some(b => b[0] === v)) P.back = v; },
  colour(v){
    const l = LOOKS.find(x => x[0] === v), was = P.focus; if (!l && !/^#[0-9a-f]{6}$/i.test(v)) return;
    Object.assign(P, l ? l[1] : ownColour(v));
    if (was !== 'lift') P.focus = l && l === LOOKS[0] ? 'greener' : 'ring';       // the moving highlight is green, so other colours use the ring
  },
  widgets(v){ const w = Array.isArray(v) ? v.filter((k, i) => WIDGETS.some(x => x[0] === k) && v.indexOf(k) === i) : []; if (w.length === 3) P.widgets = w; },
  size(v){ if (SIZES.some(s => s[0] === v)) P.size = v; },
  easy(v){ P.easy = !!v; },
  h24(v){ P.h24 = !!v; },
  order(v){ if (!Array.isArray(v)) return; const all = homeItems().filter(i => !i.special).map(i => i.key), o = v.filter((k, i) => all.indexOf(k) >= 0 && v.indexOf(k) === i); P.order = o.concat(all.filter(k => o.indexOf(k) < 0)); },
  hide(k){
    const it = homeItems().find(i => i.key === k && !i.special); if (!it) return;
    if (it.site) { P.sites = P.sites.filter(s => s !== it.site); P.offSites = (P.offSites || []).concat([it.site]); }
    else if (it.core) P.hidden = P.hidden.concat([k]); else P.extra = P.extra.filter(p => p !== k);
  },
  show(k){
    if (!yOff().some(o => o.k === k)) return;
    const order = homeItems().filter(i => !i.special).map(i => i.key).concat([k]), s = (P.offSites || []).find(x => 'site:' + x.id === k);
    if (s) { P.offSites = P.offSites.filter(x => x !== s); P.sites = P.sites.concat([s]); } else if (P.hidden.indexOf(k) >= 0) P.hidden = P.hidden.filter(h => h !== k); else P.extra = P.extra.concat([k]);
    P.order = order;
  },
  undo(){ if (yUndo.length) Object.assign(P, JSON.parse(yUndo.pop())); }
};
window.auroraYours = (k, v) => {
  lastInput = Date.now(); if (gOn) stopGallery(true);
  try { v = JSON.parse(v); } catch (e) { return; }
  if (layer !== 'home' || $('home').classList.contains('scrolled')) auroraHome();      // so there's something to see
  if (k !== 'now') {
    if (!yDo.hasOwnProperty(k)) return;
    const was = ySnap(), back0 = P.back; yDo[k](v); const same = was === ySnap();
    if (!same && k !== 'undo') { if (k !== yKey || k === 'hide' || k === 'show' || Date.now() - yAt > 1200) yUndo = yUndo.concat([was]).slice(-30); yKey = k; yAt = Date.now(); }      // one step for one slide of the finger
    if (k === 'undo') yKey = '';
    if (!same) {
      save(); wIdx = 0; applyTheme(); renderHome(); if (P.back !== back0) { back = null; photoSrc = ''; } loadBack(); renderFront(); renderLive(); refreshInfo(); if (k === 'h24' || k === 'undo') loadWeather(); goTop();
    }
  }
  tellYours();
};

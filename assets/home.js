'use strict';
/* Greener TV's Home: the opening screen (photo of the day, widgets, app dock), the sections you reach by scrolling down
   (Films & TV, Live TV, Apps, Radio), the pop-up menu on the three-lines button, the Football page and Customise.
   Everything here uses helpers from index.html ($, esc, P, save, ...), so it only runs once that has loaded. */

/* ---------- choices ---------- */
const LAYOUTS = [['strip', 'Row'], ['side', 'Column'], ['feature', 'One big, two small'], ['cinema', 'Corner'], ['blocks', 'Photo frame'], ['dock', 'Clean dock']];
const SLOTS = { strip:3, side:3, feature:3, cinema:1, blocks:2, dock:0 };
const WSTYLES = [['open', 'Open'], ['panel', 'Panel'], ['cards', 'Cards']];      // how widgets sit on the picture
const WSIDES = [['right', 'Right'], ['left', 'Left']];
const canSide = () => ['side', 'feature', 'cinema', 'blocks'].indexOf(P.layout) >= 0, sideNow = () => P.wSide === 'left' ? 'left' : 'right';
const slotNames = l => ({ strip:['Left', 'Middle', 'Right'], side:['Top', 'Middle', 'Bottom'], feature:['Big', 'Top small', 'Bottom small'], blocks:['Top', 'Bottom'], cinema:[''] })[l] || [];
/* Where pressing a direction goes from one widget; -1 when there's nothing that way. */
function nextWidget(i, dir){
  const n = wantWidgets().length, v = dir === 'up' || dir === 'down', d = dir === 'up' || dir === 'left' ? -1 : 1, ok = x => x >= 0 && x < n ? x : -1;
  if (P.layout === 'feature') { const out = sideNow(), back = out === 'left' ? 'right' : 'left'; return v ? (i && i + d >= 1 ? ok(i + d) : -1) : i ? (dir === back ? 0 : -1) : dir === out ? 1 : -1; }      // the small two sit on the chosen side
  return (P.layout === 'side' || P.layout === 'blocks') === v ? ok(i + d) : -1;
}
const WIDGETS = [['football', 'Football'], ['news', 'BBC News'], ['sussex', 'Sussex news'], ['word', 'Word of the day'], ['dyk', 'Did you know'],
  ['otd', 'On this day'], ['moon', 'Sun and moon'], ['weather', 'Weather'], ['now', 'On TV now'], ['radio', 'Radio']];
const LOOKS = [
  ['Greener',  { bg:'#0c0e0d', accent:'#7ddc9a', bgStyle:'plain' }],
  ['Black',    { bg:'#000000', accent:'#f4f5f8', bgStyle:'plain' }],
  ['Midnight', { bg:'#0a1020', accent:'#9cc4ff', bgStyle:'plain' }],
  ['Ember',    { bg:'#14100d', accent:'#ffb86b', bgStyle:'plain' }],
  ['Dusk',     { bg:'#130f18', accent:'#c9a8ff', bgStyle:'glow' }],
  ['Sea',      { bg:'#08141a', accent:'#6fe0d8', bgStyle:'glow' }]
];
const BACKS = [['photo', 'Photo of the day'], ['nasa', 'NASA'], ['art', 'Artwork'], ['plain', 'Colour']];
const HIGHLIGHTS = [['greener', 'Moving greens'], ['ring', 'Ring'], ['lift', 'Lift only']];
const wantWidgets = () => (P.widgets && P.widgets.length === 3 ? P.widgets : ['football', 'news', 'weather']).slice(0, SLOTS[P.layout] == null ? 3 : SLOTS[P.layout]);
/* Moving from an older version: start on the new design once, and turn retired looks into the nearest current one. */
function migrateLook(){
  const ph = (P.widgets || []).indexOf('photo');            // the photo is Home's background now, not a widget
  if (ph >= 0) { P.widgets[ph] = ['word', 'otd', 'dyk', 'moon'].find(k => P.widgets.indexOf(k) < 0); save(); }
  if (!P.wxWidget) {                                       // once per TV: weather joins football and news as a widget
    P.wxWidget = true;
    if (P.widgets && P.widgets.length === 3 && P.widgets.indexOf('weather') < 0) { const i = P.widgets.findIndex(k => ['football', 'news', 'sussex'].indexOf(k) < 0); P.widgets.splice(i < 0 ? 2 : i, 1); P.widgets.push('weather'); }
    save();
  }
  if (P.design === 5) return;
  P.design = 5; Object.assign(P, LOOKS[0][1]); P.focus = 'greener'; P.layout = 'strip'; P.tileShape = P.tileShape || 'round'; save();
}

/* The Greener TV tile (your own websites, see the end of this file) sits in the app row from the start. Taking it off Home keeps it off. */
function seedFolder(){
  if (P.seeded) return placeFolder();
  P.seeded = true;
  const f = P.sites.find(isFolder); if (f && f.kids) P.mySites = f.kids.concat(P.mySites || []);   // sites kept in the old folder
  if (!P.sites.some(isFolder)) {
    const s = { id:'greenertv', name:'Greener TV', logo:'greenertv', url:'' };
    P.sites = P.sites.concat([s]);
    const keys = homeItems().filter(i => !i.special && i.key !== 'site:greenertv').map(i => i.key); keys.push('site:greenertv'); P.order = keys;
  }
  placeFolder();
}
/* Ambiance gets a tile at the end of the app row, once per TV. Taking it off Home keeps it off. */
function placeAmbiance(){
  if (P.ambTile) return;
  P.ambTile = true;
  if (!P.sites.some(isAmb)) {
    const keys = homeItems().filter(i => !i.special).map(i => i.key);
    P.sites = P.sites.concat([{ id:'ambiance', name:'Ambiance', url:'' }]); P.order = keys.concat(['site:ambiance']);
  }
  save();
}
/* Once per TV: Greener TV goes to the right-hand end of the apps you see without scrolling. Moving it afterwards sticks. */
function placeFolder(){
  if (P.gtvSpot) return;
  P.gtvSpot = true;
  const f = P.sites.find(isFolder), key = f && 'site:' + f.id;    // an older version may have given it another id
  if (f) { const keys = homeItems().filter(i => !i.special && i.key !== key).map(i => i.key); keys.splice(P.easy ? 5 : 7, 0, key); P.order = keys; }
  save();
}

/* ---------- football ----------
   Fixtures, results and the table from ESPN's public feed. It's unofficial, so everything copes with it being away:
   the last good copy stays on screen. */
const ESPN = 'https://site.api.espn.com/apis/';
const crest = id => 'https://a.espncdn.com/i/teamlogos/soccer/500-dark/' + id + '.png';
const team = () => P.team || { id:'331', name:'Brighton' };
let fb = null, fbBusy = false, fbLive = null;
try { fb = JSON.parse(localStorage.getItem('greener.football')); if (fb && fb.team !== team().id) fb = null; } catch (e) {}
const getJson = async (u, ms) => { const c = new AbortController(), t = setTimeout(() => c.abort(), ms || 12000); try { const r = await fetch(u, { signal:c.signal }); if (!r.ok) throw new Error(r.status); return await r.json(); } finally { clearTimeout(t); } };
function fbMatch(e, id){
  const c = e.competitions[0], me = c.competitors.find(x => x.team.id === id), op = c.competitors.find(x => x.team.id !== id);
  if (!me || !op) return null;
  const sc = x => x.score == null ? null : +(typeof x.score === 'object' ? x.score.value : x.score), st = (c.status || e.status || {}).type || {};
  return { id:e.id, at:+new Date(e.date), home:me.homeAway === 'home', op:op.team.shortDisplayName, oid:op.team.id, a:sc(me), b:sc(op), state:st.state || '',
    comp:(e.league && (e.league.abbreviation || e.league.name) || '').replace(/^English /, ''), slug:(e.league || {}).slug || 'eng.1' };
}
async function loadFootball(force){
  const id = team().id;
  if (fbBusy || (!force && fb && Date.now() - fb.t < 30 * 60e3)) return;
  fbBusy = true;
  try {
    const base = ESPN + 'site/v2/sports/soccer/all/teams/' + id + '/schedule';
    const [f, r, t] = await Promise.all([getJson(base + '?fixture=true'), getJson(base), getJson(ESPN + 'v2/sports/soccer/eng.1/standings')]);
    const old = fb && fb.next.find(m => m.at < Date.now() && Date.now() - m.at < 3 * 3600e3);
    const next = (f.events || []).map(e => fbMatch(e, id)).filter(m => m && m.state !== 'post').sort((a, b) => a.at - b.at).slice(0, 8);
    const past = (r.events || []).map(e => fbMatch(e, id)).filter(m => m && m.a != null && m.b != null && (m.state === 'post' || !m.state)).sort((a, b) => b.at - a.at).slice(0, 8);
    if (old && !next.some(m => m.id === old.id) && !past.some(m => m.id === old.id)) next.unshift(old);   // the feed drops a match while it's being played
    const v = (e, k) => (e.stats.find(s => s.name === k) || {}).displayValue || '';
    const table = t.children[0].standings.entries.map(e => ({ r:+v(e, 'rank'), id:e.team.id, n:e.team.shortDisplayName, p:v(e, 'gamesPlayed'), gd:v(e, 'pointDifferential'), pts:v(e, 'points') })).sort((a, b) => a.r - b.r);
    if (id !== team().id) return;                       // the team was changed meanwhile
    fb = { t:Date.now(), team:id, next, past, table };
    try { localStorage.setItem('greener.football', JSON.stringify(fb)); } catch (e) {}
    paintInfoWidgets();
  } catch (e) { if (fb) fb.t = Date.now() - 25 * 60e3; }  // try again in five minutes
  finally { fbBusy = false; if (id !== team().id) loadFootball(true); }
}
const fbNext = () => fb && fb.next.find(m => Date.now() - m.at < 3 * 3600e3 && !(fbLive && fbLive.id === m.id && fbLive.state === 'post' && Date.now() - m.at > 2.5 * 3600e3)) || null;
/* While a match is on, its score is read once a minute, and only when Greener TV is on screen. */
async function pollMatch(){
  const m = fbNext(); if (!m || Date.now() < m.at - 5 * 60e3) { fbLive = null; return; }
  try {
    const d = new Date(m.at), day = '' + d.getFullYear() + two(d.getMonth() + 1) + two(d.getDate());
    const j = await getJson(ESPN + 'site/v2/sports/soccer/' + m.slug + '/scoreboard?dates=' + day), e = (j.events || []).find(x => x.id === m.id); if (!e) return;
    const x = fbMatch(e, team().id), st = e.competitions[0].status, was = fbLive && fbLive.state;
    if (!x) return;
    fbLive = { id:m.id, a:x.a, b:x.b, state:st.type.state, clock:st.type.name === 'STATUS_HALFTIME' ? 'Half-time' : st.type.state === 'post' ? 'Full time' : st.displayClock };
    paintInfoWidgets(); if (layer === 'sport') { paintSport(); loadStats(); } if (fbLive.state === 'post' && was === 'in') loadFootball(true);
  } catch (e) {}
}
const dayWord = at => { const d = new Date(at), n = new Date(), diff = Math.round((new Date(d).setHours(0, 0, 0, 0) - new Date(n).setHours(0, 0, 0, 0)) / 864e5);
  return diff === 0 ? 'Today' : diff === 1 ? 'Tomorrow' : diff === -1 ? 'Yesterday' : DAYS[d.getDay()] + ' ' + d.getDate() + ' ' + MONTHS[d.getMonth()]; };
const matchWhen = m => dayWord(m.at) + ', ' + fmtTime(new Date(m.at));
const versus = m => m.home ? team().name + ' v ' + m.op : m.op + ' v ' + team().name;
const ord = n => n + (n % 100 > 10 && n % 100 < 14 ? 'th' : ['th', 'st', 'nd', 'rd'][n % 10] || 'th');
const crests = m => { const a = '<img src="' + crest(team().id) + '" alt="">', b = '<img src="' + crest(m.oid) + '" alt="">'; return '<span class="crests">' + (m.home ? a + b : b + a) + '</span>'; };
const scoreLine = m => { const l = fbLive && fbLive.id === m.id && fbLive.state !== 'pre' ? fbLive : null; return l && l.a != null ? { s:m.home ? l.a + '\u2013' + l.b : l.b + '\u2013' + l.a, c:l.clock } : null; };
const fbForm = () => '<span class="form">' + fb.past.slice(0, 5).reverse().map(m => { const r = m.a > m.b ? 'W' : m.a < m.b ? 'L' : 'D'; return '<i class="' + r + '">' + r + '</i>'; }).join('') + '</span>';

/* ---------- news, photo and facts ----------
   BBC headlines come through the app (their feed can't be read by a web page); the daily photo and facts are Wikipedia's. */
let news = {}, newsAt = 0, newsI = 0, daily = null, dailyBusy = false, dailyTry = 0, factI = 0;
window.auroraFeed = (which, text) => {
  try {
    const x = new DOMParser().parseFromString(text, 'text/xml'), items = Array.from(x.getElementsByTagName('item')).slice(0, 8).map(n => {
      const g = t => { const e = n.getElementsByTagName(t)[0]; return e ? e.textContent.trim() : ''; }, th = n.getElementsByTagName('media:thumbnail')[0];
      return { t:g('title'), d:g('description'), at:+new Date(g('pubDate')) || 0, i:th ? th.getAttribute('url').replace(/\/standard\/\d+\//, '/standard/800/') : '' }; }).filter(n => n.t);
    if (items.length) { news[which] = items; paintInfoWidgets(); }
  } catch (e) {}
};
function loadNews(force){
  const need = wantWidgets().filter(w => w === 'news' || w === 'sussex'); if (!need.length) return;
  if (!force && Date.now() - newsAt < 15 * 60e3 && need.every(w => news[w])) return;
  newsAt = Date.now();
  if (NATIVE && NATIVE.newsFeed) need.forEach(w => NATIVE.newsFeed(w));
  else if (!NATIVE) need.forEach(w => { if (!news[w]) news[w] = [{ t:'Headlines appear here on your Fire TV', d:'A browser preview can\u2019t read the BBC\u2019s feed.', i:'' }]; });
}
async function loadDaily(){
  const d = new Date(), key = d.toDateString(); const wantOtd = wantWidgets().indexOf('otd') >= 0;
  if (dailyBusy || (daily && daily.key === key && !(daily.noOtd && wantOtd))) return;
  try { const c = JSON.parse(localStorage.getItem('greener.daily')); if (c && c.key === key && !(c.noOtd && wantOtd)) { daily = c; paintPhoto(); paintInfoWidgets(); return; } if (c && c.photo && !daily) { daily = c; paintPhoto(); } } catch (e) {}      // yesterday's photo until today's is here
  if (daily && Date.now() - dailyTry < 5 * 60e3 && dailyTry) return;      // today's isn't out or the internet is down: yesterday's stays up meanwhile
  dailyBusy = true; dailyTry = Date.now();
  const W = 'https://en.wikipedia.org/api/rest_v1/feed/', md = two(d.getMonth() + 1) + '/' + two(d.getDate()), out = { key, dyk:[], otd:[] };
  // Nice things to know, not grim ones: leave out wars, disasters and politics.
  const grim = /kill|death|dead|\bdie[sd]?\b|crash|\bwar\b|bomb|attack|execut|massacre|murder|assassin|shoot|shot|disaster|battle|explo[ds]|\bfire|hang|govern|protest|rebel|conflict|police|military|troops|elect|\bcoup|rape|abuse|suicide|terror|storm|cyclone|hurricane|treaty|parliament|president|minister|sentenc|prison|arrest|genocide|\bsieges?\b|inva[ds]|surrender|nazi|\bs[ia]nks?\b|derail|muslim|religio|coloni|independence|slave|porn/i;
  const tidy = s => s.replace(/ \([^)]*pictured[^)]*\)/g, '').replace(/\s+/g, ' ').trim();
  await Promise.all([
    getJson(W + 'featured/' + d.getFullYear() + '/' + md).then(j => {
      const im = j.image; if (im && im.thumbnail && im.description) out.photo = { i:im.thumbnail.source, t:tidy(im.description.text).split(/\. (?=[A-Z])/)[0].replace(/\.$/, '') };
      out.dyk = (j.dyk || []).map(x => tidy(x.text)).filter(x => x.length < 135 && !grim.test(x)).map(x => { x = x.replace(/^(\.\.\.|\u2026) ?that /, '').replace(/\?$/, ''); return x.charAt(0).toUpperCase() + x.slice(1) + '.'; });
    }).catch(() => {}),
    wantWidgets().indexOf('otd') < 0 ? (out.noOtd = true) : getJson(W + 'onthisday/all/' + md).then(j => {
      // From all of history: inventions, space, music, film, sport and odd firsts, then famous birthdays, taking turns.
      const fun = /\b(first|invent\w*|discover\w*|patent\w*|premi\w*|films?|movie|music\w*|albums?|songs?|band|concert|opera|television|broadcast\w*|space\w*|moon|orbit\w*|astronaut|telescope|planet|comet|world cup|olympic\w*|football\w*|cricket|wins?|champion\w*|published|novel|books?|games?|computer|internet|railway|subway|bridge|tower|balloon|dinosaur|species|chocolate|toy|zoo|circus|opens?|opened|launch\w*|debut\w*|unveil\w*|recipe|world record)\b/ig;
      const seen = new Set(), art = e => { const p = (e.pages || []).find(x => x.thumbnail && !/\.svg|flag|logo|map/i.test(x.thumbnail.source)); return p ? p.thumbnail.source : ''; };
      const ev = (j.selected || []).concat(j.events || []).filter(e => e.text.length < 190 && !grim.test(e.text) && !seen.has(e.year + e.text.slice(0, 12)) && seen.add(e.year + e.text.slice(0, 12)))
        .map(e => ({ y:e.year, t:tidy(e.text), i:art(e), n:new Set((e.text.match(fun) || []).map(x => x.toLowerCase())).size })).filter(e => e.n).sort((x, y) => y.n - x.n || !!y.i - !!x.i).slice(0, 10);
      const born = (j.births || []).filter(e => /singer|musician|composer|actor|actress|comedian|director|footballer|cricketer|tennis|golfer|racing|boxer|basketball|astronaut|inventor|author|painter|novelist|guitarist|drummer/i.test(e.text) && !grim.test(e.text) && art(e))
        .map(e => ({ y:e.year, t:tidy(e.text).replace(/^([^,]+), (.+)$/, '$1, $2, was born'), i:art(e), n:((e.pages[0] || {}).extract || '').length })).sort((x, y) => y.n - x.n).slice(0, 8);
      for (let k = 0; k < 10; k++) { if (ev[k]) out.otd.push(ev[k]); if (born[k]) out.otd.push(born[k]); }
    }).catch(() => {})
  ]);
  dailyBusy = false;
  if (!out.photo || (wantOtd && !out.otd.length)) {      // something is missing: show what there is, and ask again in a few minutes
    if (!daily && (out.photo || out.dyk.length || out.otd.length)) { out.key = ''; daily = out; paintInfoWidgets(); }
    paintPhoto(); return;
  }
  daily = out; dailyTry = 0;
  try { localStorage.setItem('greener.daily', JSON.stringify(out)); } catch (e) {}
  paintPhoto(); paintInfoWidgets();
}
/* Word of the day, from Wiktionary. */
let word = null, wordBusy = false;
async function loadWord(){
  const d = new Date(), key = d.toDateString(); if (wordBusy || (word && word.key === key)) return;
  try { const c = JSON.parse(localStorage.getItem('greener.word')); if (c && c.key === key) { word = c; paintInfoWidgets(); return; } } catch (e) {}
  wordBusy = true;
  try {
    const page = 'Wiktionary:Word_of_the_day/' + d.getFullYear() + '/' + d.toLocaleDateString('en-GB', { month:'long' }) + '_' + d.getDate();
    const j = await getJson('https://en.wiktionary.org/w/api.php?action=parse&format=json&formatversion=2&origin=*&prop=text&page=' + encodeURIComponent(page));
    const x = new DOMParser().parseFromString(j.parse.text, 'text/html'), name = x.getElementById('WOTD-rss-title'), desc = x.getElementById('WOTD-rss-description');
    x.querySelectorAll('style, sup, .label-brac, .label-content, .ib-brac, .ib-content').forEach(e => e.remove());
    const all = Array.from(desc.querySelectorAll('li')).map(e => e.textContent.replace(/\s+/g, ' ').trim()).filter(Boolean), kind = name.closest('td').querySelector('i');
    const names = { n:'noun', v:'verb', adj:'adjective', adv:'adverb', phr:'phrase', intj:'interjection', prep:'preposition', 'proper n':'name', prov:'proverb' }, k = kind ? kind.textContent.trim() : '';
    if (name && all.length) { word = { key, w:name.textContent.trim(), k:names[k] || k, m:all }; localStorage.setItem('greener.word', JSON.stringify(word)); paintInfoWidgets(); }
  } catch (e) {} finally { wordBusy = false; }
}
/* All the light background work in one place: only while Home is on screen. */
function refreshInfo(force){
  if (document.hidden) return;
  const w = wantWidgets();
  loadFootball(force); loadNews(force); pollMatch();
  loadToday();
}
/* The photo, facts and word belong to a date: the first check after midnight fetches the new day's. */
function loadToday(){
  const w = wantWidgets();
  if (w.indexOf('word') >= 0) loadWord();
  loadDaily(); loadBack();
}
setInterval(() => { if (document.hidden) return; if (layer === 'home' || layer === 'sport') refreshInfo(); else loadToday(); }, 60e3);
setInterval(() => { if (!document.hidden && layer === 'home' && hZone !== 'wid' && !$('home').classList.contains('scrolled')) { newsI++; paintInfoWidgets(); } }, 15e3);

/* ---------- widgets ---------- */
const pic = (i, half) => i ? '<div class="wart" style="background-image:url(\'' + esc(i).replace(/'/g, '%27') + '\')"></div><div class="wsh' + (half ? ' lite' : '') + '"></div>' : '';
const none = (h, t) => '<div class="wh">' + h + '</div><div class="wd">' + t + '</div>';
const MOONS = ['New moon', 'Waxing crescent', 'First quarter', 'Waxing gibbous', 'Full moon', 'Waning gibbous', 'Last quarter', 'Waning crescent'];
const WFACE = {
  football(){
    const m = fbNext(), me = fb && fb.table.find(x => x.id === team().id);
    if (!m) return none(esc(team().name), fb ? 'No matches scheduled yet' : 'Getting the fixtures');
    const s = scoreLine(m);
    return '<div class="wrow">' + crests(m) + (s ? '<span class="wr"><b class="big">' + s.s + '</b><span class="acc">' + esc(s.c) + '</span></span>' : me ? '<span class="wr rank"><b class="big">' + ord(me.r) + '</b><span class="wd">' + me.pts + ' points</span></span>' : '') + '</div>' +
      '<div><div class="wt">' + esc(versus(m)) + '</div><div class="wd">' + (s ? esc(m.comp) : esc(matchWhen(m))) + '</div></div>';
  },
  news:() => newsFace('news', 'BBC News'), sussex:() => newsFace('sussex', 'Sussex news'),
  word:() => word ? '<div class="wh">Word of the day</div><div><div class="wt wword">' + esc(word.w) + '</div><div class="wd wmean">' + esc(word.m[0]) + '</div></div>' : none('Word of the day', 'A new word every day'),
  dyk:() => daily && daily.dyk.length ? '<div class="wh">Did you know</div><div class="wn five">' + esc(daily.dyk[factI % daily.dyk.length]) + '</div>' : none('Did you know', 'A new fact every day'),
  otd(){ const o = daily && daily.otd.length && daily.otd[factI % daily.otd.length]; return o ? pic(o.i) + '<div><b class="big">' + o.y + '</b><div class="wd">On this day</div></div><div class="wn">' + esc(o.t) + '</div>' : none('On this day', 'Nothing for today'); },
  moon(){
    const p = (((Date.now() / 864e5 - 10962.76) % 29.530588) + 29.530588) % 29.530588;
    return '<div><div class="wh">Tonight\u2019s moon</div><div class="wt">' + MOONS[Math.round(p / 29.530588 * 8) % 8] + '</div></div>' + (weather && weather.up ? '<div class="wrow"><span><span class="wd">Sunrise</span><br><b>' + weather.up + '</b></span><span class="wr"><span class="wd">Sunset</span><b>' + weather.dn + '</b></span></div>' : '');
  },
  weather:() => weather ? '<div class="wrow"><span class="wxi">' + WX[weather.icon] + '</span><span class="wr"><b class="big">' + weather.temp + '\u00b0</b><span class="wd">' + esc(weather.city) + '</span></span></div>' +
    '<div><div class="wt">' + esc(weather.text) + '</div><div class="wd wxh">' + (weather.hrs || []).slice(0, 3).map(h => '<span>' + h[0] + ' <b>' + h[1] + '\u00b0</b></span>').join('') + '</div></div>' : none('Weather', 'Getting the forecast'),
  now(){
    const rows = ['BBC One', 'ITV1', 'Channel 4', '5'].map(n => [n, guide && onNow({ name:n })]).filter(x => x[1]);
    return '<div class="wh acc">On TV now</div>' + (rows.length ? '<div class="now">' + rows.map(x => '<b>' + x[0] + '</b><span>' + esc(x[1].title) + '</span>').join('') + '</div>' : '<div class="wd">Press OK for the TV guide</div>');
  },
  radio(){ const s = rdNow || P.radioLast; return '<div class="wh">Radio</div><div><div class="wt">' + esc(s ? s.n : 'Pick a station') + '</div><div class="wd">' + (rdNow ? (rdState === 'playing' ? 'Playing, press OK to stop' : 'Tuning in') : s ? 'Press OK to listen' : 'Press OK to choose') + '</div></div>'; }
};
function newsFace(k, h){ const l = news[k]; if (!l) return none(h, 'Getting the headlines'); const n = l[newsI % Math.min(5, l.length)]; return pic(n.i) + '<div class="wh">' + h + '</div><div class="wn">' + esc(n.t) + '</div>'; }
function openWidget(k){
  if (k === 'football') return openSport();
  if (k === 'news' || k === 'sussex') return newsPage(k, newsI % Math.min(5, (news[k] || [1]).length));
  if (k === 'word') return word && showInfo({ kick:'Word of the day', title:word.w, meta:word.k ? '<span>' + esc(word.k) + '</span>' : '', overHtml:word.m.slice(0, 3).map(esc).join('<br><br>'), btns:[{ label:'Close', run:() => closeInfo() }] });
  if (k === 'dyk' || k === 'otd') { factI++; return paintInfoWidgets(); }
  if (k === 'now') return openTvg();
  if (k === 'weather' || k === 'moon') { openSettings(); return pushPage(weatherPage()); }
  if (k === 'radio') { if (rdNow) radioOff(); else if (P.radioLast) radioPlay(P.radioLast); else return goSection('radio'); paintInfoWidgets(); }
}
function newsPage(k, i, keep){
  const l = news[k]; if (!l || !l[i]) return;
  const n = l[i], mins = n.at ? Math.round((Date.now() - n.at) / 60e3) : 0;
  showInfo({ kick:k === 'news' ? 'BBC News' : 'BBC News, Sussex', title:n.t, over:n.d, bg:n.i, meta:n.at ? '<span>' + (mins < 60 ? Math.max(1, mins) + ' min ago' : mins < 1440 ? Math.round(mins / 60) + ' hr ago' : dayWord(n.at)) + '</span>' : '',
    btns:[{ label:'Next story', run:() => newsPage(k, (i + 1) % l.length, true) }, { label:'Close', run:() => closeInfo() }] }, keep);
}

/* ---------- the opening screen ---------- */
let wIdx = 0, dIdx = 0, faItems = [];
const YT_MONO = '<svg class="yt" viewBox="0 0 30 21"><path fill="currentColor" fill-rule="evenodd" d="M5 0h20a5 5 0 0 1 5 5v11a5 5 0 0 1-5 5H5a5 5 0 0 1-5-5V5a5 5 0 0 1 5-5zm7 6v9l8-4.5z"/></svg>';
const dockItems = () => hItems;
const dockFace = it => it.site && SITE_LOGOS[it.site.logo] ? '<img class="raw" src="' + SITE_LOGOS[it.site.logo].src + '" alt="' + esc(it.site.name) + '">' : it.site && favOf(it.site) ? '<img class="favi" src="' + esc(favOf(it.site)) + '" alt=""><b>' + esc(it.site.name) + '</b>' : it.special ? '<b>' + it.name + '</b>' : it.core && it.core.id === 'twitch' ? '<b>Twitch</b>' : it.core && it.core.id === 'youtube' ? '<b>' + YT_MONO + 'YouTube</b>' : it.core && it.core.logo ? '<img src="' + it.core.logo + '" alt="' + esc(it.core.name) + '">' : '<b>' + esc(itemName(it)) + '</b>';
/* Home's background, chosen in Customise: Wikipedia's photo of the day, a NASA picture, a painting (from the idle screen's
   list, in its chosen style) or a gradient in your colours. NASA and paintings change once a day. */
let back = null, backBusy = false, backTry = 0, backTried = '', backFails = 0, backT = 0;
let backKept = {}; try { const o = JSON.parse(localStorage.getItem('greener.back')) || {}; backKept = o.key ? { [o.kind]:o } : o; } catch (e) {}      // the last good NASA picture and the last painting, each kept
const backWait = () => Math.min(5 * 60e3, 2000 * Math.pow(2, backFails));      // no luck (just woken, no Wi-Fi yet): again in seconds, then less often
function backAgain(){ backFails = 0; backTry = 0; loadBack(); }
window.addEventListener('online', backAgain);
const backKey = () => new Date().toDateString() + '|' + P.back + (P.back === 'art' ? '|' + P.artStyle : '');
const loadPic = u => new Promise(res => { const i = new Image(), t = setTimeout(() => res(null), 20000); i.onload = () => { clearTimeout(t); res(i); }; i.onerror = () => { clearTimeout(t); res(null); }; i.src = u; });
async function nasaPics(){
  const r = await Promise.race([fetch('https://www.nasa.gov/feeds/iotd-feed/'), new Promise((x, no) => setTimeout(no, 15000))]); if (!r.ok) return [];
  const x = new DOMParser().parseFromString(await r.text(), 'text/xml'), g = (n, t) => { const e = n.getElementsByTagName(t)[0]; return e ? e.textContent : ''; };
  // Views of space and Earth, not crews, events and machinery.
  const yes = /nebula|galax|star|cluster|supernova|cosmic|milky way|aurora|planet|\bmoon\b|lunar|mars|martian|jupiter|saturn|venus|comet|eclipse|earth|sahara|desert|ocean|\bsea\b|lake|island|mountain|volcano|glacier|river|city lights|landscape|dunes|sunrise|sunset|dawn/i;
  const no = /crew|astronaut|cosmonaut|visit|celebrat|christmas|festiv|stage|gala|inspect|\btests?\b|engine|pilot|aircraft|booster|rocket|launch|spacesuit|heat shield|encapsulat|sunshade|embassy|building|selfie|cells|rover|probe|spacex|dragon|install|concept|illustrat|annotat|cyclone|hurricane|typhoon|wildfire|flood|replica|first images/i;
  return Array.from(x.getElementsByTagName('item')).map(n => { const e = n.getElementsByTagName('enclosure')[0]; return { t:g(n, 'title') + ' ' + g(n, 'description'), n:g(n, 'title'), u:e ? e.getAttribute('url') : '', at:+new Date(g(n, 'pubDate').slice(0, 16)) || 0 }; })
    .filter(p => /^https:\/\/www\.nasa\.gov\//.test(p.u) && yes.test(p.t) && !no.test(p.t) && !/illus|label|annot/i.test(p.u));
}
async function loadBack(){
  tellAlbum(); if (P.back === 'mine') return albumBack();      // your own photos (album.js)
  if (P.back !== 'nasa' && P.back !== 'art') return;
  const key = backKey(); if (back && back.key === key) return;
  const c = backKept[P.back]; if (c && c.src) { back = c; paintPhoto(); if (c.key === key) return; }      // the last one until today's is here
  if (backBusy) return;
  if (backTried !== key) backFails = 0; else if (Date.now() - backTry < backWait()) return;
  backBusy = true; backTried = key; let got = false;
  try {
    const kind = P.back, now = new Date(), day = Math.floor(Date.UTC(now.getFullYear(), now.getMonth(), now.getDate()) / 864e5); let list = [];
    if (kind === 'nasa') {
      const all = await nasaPics(), fresh = all.length && Date.now() - all[0].at < 2 * 864e5 ? [all[0]] : [];      // a new one first, otherwise a different recent one each day
      list = fresh.concat(all.map((x, i) => all[(day + i) % all.length])).map(p => p.u + '?w=1920');
    } else {
      if (!window.ART_LIST) prepareArt();
      for (let i = 0; i < 40 && !window.ART_LIST; i++) await new Promise(r => setTimeout(r, 200));
      const all = artPoolFor(P.artStyle); list = all.map((x, i) => all[(day * 37 + i) % all.length].s);
    }
    for (const u of list.slice(0, 8)) {
      if (backKey() !== key) break;
      const i = await loadPic(u);
      if (i && i.naturalWidth >= 1000 && i.naturalWidth >= i.naturalHeight * 1.15) { if (backKey() === key) { got = true; back = backKept[kind] = { key, kind, src:u }; try { localStorage.setItem('greener.back', JSON.stringify(backKept)); } catch (e) {} paintPhoto(); } break; }      // wide enough to fill a TV
    }
  } catch (e) {} finally { backBusy = false; }
  backTry = Date.now(); if (got) backFails = 0; else if (backKey() === key) { backFails++; clearTimeout(backT); backT = setTimeout(loadBack, backWait() + 50); }
  if (backKey() !== key) loadBack();                 // changed while this one was loading
}
/* Without today's picture (first start, no internet) the photo of the day stands in, then a film's picture. */
let photoSrc = '', photoFlip = 0;
/* White text has to stay readable on any picture. A tiny copy shows how bright it is behind the logo and the clock;
   only those corners are darkened, and only by as much as they need (a contrast of about 4.5 to 1). */
function shadeCorners(l, r){
  const f = $('front').style; f.setProperty('--dl', l.toFixed(2)); f.setProperty('--dr', r.toFixed(2));
  document.querySelector('.topbar').classList.toggle('lift', l > 0 || r > 0);
  if (layer === 'custom') paintCustom();
}
async function measureBack(src){
  const i = new Image(), unsure = () => { if (photoSrc === src) shadeCorners(.3, .35); }; i.crossOrigin = 'anonymous'; i.onerror = unsure;      // can't be measured: a gentle shade, to be safe
  i.onload = () => {
    if (photoSrc !== src) return;
    try {
      const W = 96, H = 54, c = document.createElement('canvas'), k = Math.max(W / i.naturalWidth, H / i.naturalHeight), w = i.naturalWidth * k, h = i.naturalHeight * k; c.width = W; c.height = H;
      const x = c.getContext('2d'); x.drawImage(i, (W - w) / 2, (H - h) * .4, w, h);      // placed just as Home places it
      const need = (x0, y0, x1, y1) => {
        const d = x.getImageData(x0 * W | 0, y0 * H | 0, (x1 - x0) * W | 0, (y1 - y0) * H | 0).data, v = []; for (let n = 0; n < d.length; n += 4) v.push((.2126 * d[n] + .7152 * d[n + 1] + .0722 * d[n + 2]) / 255);
        v.sort((a, b) => a - b); const lit = v[v.length * .85 | 0] * (1 - .62 * Math.max(0, 1 - y1 / .26)); return lit > .45 ? Math.min(.75, 1 - .45 / lit) : 0;
      };
      shadeCorners(need(.04, .04, .16, .12), need(.78, .04, .97, .2));
    } catch (e) { unsure(); }
  };
  const file = /Special:FilePath\/([^?]+)/.exec(src);      // paintings: Commons' links can't be read directly, so ask it for the small copy's own address
  if (file) {
    try { const j = await getJson('https://commons.wikimedia.org/w/api.php?action=query&format=json&formatversion=2&origin=*&redirects=1&prop=imageinfo&iiprop=url&iiurlwidth=330&titles=File:' + file[1]); i.src = j.query.pages[0].imageinfo[0].thumburl; } catch (e) { unsure(); }
    return;
  }
  i.src = src.replace(/\/\d+px-/, '/330px-').replace(/([?&]w(?:idth)?=)1920/, '$1320').replace('/t/p/w1280', '/t/p/w300');
}
function showBack(css){
  photoFlip = 1 - photoFlip; const a = $(photoFlip ? 'heroA' : 'heroB'), b = $(photoFlip ? 'heroB' : 'heroA');
  a.style.backgroundImage = css; a.classList.add('on'); b.classList.remove('on');
  if (layer === 'custom') paintCustom();
}
function paintPhoto(){
  const plain = P.back === 'plain', own = !plain && back && back.kind === P.back ? back : null, p = !own && daily && daily.photo, r = !plain && !own && !p && dailyTry && !dailyBusy ? recs.posters.find(x => x.backdrop) : null, h = new Date().getHours(), any = plain || own || p || r;
  $('front').classList.toggle('noart', !any); $('front').classList.toggle('grad', plain);
  $('fTitle').innerHTML = any ? '' : '<div class="ft">Good ' + (h < 12 ? 'morning' : h < 18 ? 'afternoon' : 'evening') + '</div>';
  if (plain) {
    const c = P.accent || '#7ddc9a', css = 'linear-gradient(205deg,' + c + '70,' + c + '2e 42%,transparent 78%),linear-gradient(' + P.bg + ',' + P.bg + ')';
    if (photoSrc !== css) { photoSrc = css; shadeCorners(0, 0); showBack(css); }
    return;
  }
  const src = own ? own.src : p ? p.i : r ? 'https://image.tmdb.org/t/p/w1280' + r.backdrop : ''; if (!src || src === photoSrc) return;
  photoSrc = src; measureBack(src);
  const img = new Image(), big = p ? src.replace(/\/\d+px-/, '/1920px-') : src;
  img.onload = () => { if (photoSrc === src) showBack("url('" + img.src.replace(/'/g, '%27') + "')"); };
  img.onerror = () => { if (photoSrc !== src) return; if (img.src !== src && big !== src && !img._small) { img._small = true; img.src = src; } else { photoSrc = ''; setTimeout(paintPhoto, 5000); } };      // a small original has no 1920 version
  img.src = big;
}
const wiClass = h => 'wi' + (h.indexOf('class="wart"') >= 0 ? ' haspic' : '');
function renderFront(){
  const f = $('front'), w = wantWidgets();
  if (!SLOTS.hasOwnProperty(P.layout)) P.layout = 'strip';
  f.className = 'front fr-' + P.layout + ' ws-' + (WSTYLES.some(s => s[0] === P.wStyle) ? P.wStyle : 'open') + ' sd-' + sideNow() + (arOn ? ' appon' : ''); arKey = ''; tick();
  paintPhoto();
  $('fWid').innerHTML = w.map((k, i) => { const h = (WFACE[k] || WFACE.football)(); return '<div class="wg wg-' + k + (P.layout === 'side' || P.layout === 'feature' && i ? ' cmp' : '') + '"><div class="' + wiClass(h) + '">' + h + '</div></div>'; }).join('');
  $('fDockRow').innerHTML = dockItems().map(it => '<div class="dk">' + dockFace(it) + '</div>').join('');
  paintFront();
}
function paintInfoWidgets(){
  if (!$('fWid')) return;
  wantWidgets().forEach((k, i) => { const e = $('fWid').children[i]; if (!e) return; const html = (WFACE[k] || WFACE.football)(), box = e.firstChild; if (box._h !== html) { box.className = wiClass(html); box.innerHTML = html; box._h = html; } });
  if (layer === 'sport') paintSport();
  paintFoot();
}
function paintFront(){
  $('fWid').classList.toggle('sel', hZone === 'wid');
  Array.from($('fWid').children).forEach((e, i) => e.classList.toggle('focus', hZone === 'wid' && i === wIdx));
  const d = $('fDockRow').children;
  dIdx = clamp(dIdx, 0, Math.max(0, d.length - 1));
  for (let i = 0; i < d.length; i++) d[i].classList.toggle('focus', hZone === 'dock' && i === dIdx);
  if (d[0]) { const step = d[1] ? d[1].offsetLeft - d[0].offsetLeft : d[0].offsetWidth, n = Math.round($('fDock').clientWidth / step); $('fDockRow').style.transform = 'translateX(' + (-Math.max(0, Math.min(dIdx - n + 2, d.length - n)) * step) + 'px)'; }
}
/* Films & TV: suggestions, then every streaming app on this Fire TV (not only the ones on Home). */
const VIDEO_APP = /itv|plex|discovery|\btnt|hbo|\bmax\b|paramount|pluto|tubi|crunchyroll|mubi|hayu|rakuten|\bsky\b|kodi|jellyfin|emby|\bvlc|shudder|britbox|film|movie|cinema|^u$|uktv|stv|s4c|roku|freevee|dazn|viaplay/i;
function renderFilmApps(){
  const seen = new Set(); faItems = [];
  CORE.forEach(c => { if (['spotify', 'luna', 'twitch'].indexOf(c.id) >= 0) return; const a = findCore(c); if (a) { seen.add(a.pkg); faItems.push({ key:c.id, core:c, app:a }); } });
  installed.forEach(a => { if (!seen.has(a.pkg) && VIDEO_APP.test(a.label) && !CORE.some(c => findCore(c) === a)) faItems.push({ key:a.pkg, app:a }); });
  (P.sites || []).filter(s => !isAmb(s)).forEach(s => faItems.push({ key:'site:' + s.id, site:s }));
  $('fmApps').innerHTML = faItems.map(it => '<div class="dk">' + dockFace(it) + '</div>').join('');
}
function openItem(it){
  if (!it) return;
  if (it.special) return it.special === 'all' ? openAll() : it.special === 'search' ? startSearch() : openSettings();
  if (it.core && it.core.id === 'youtube' && P.ytWeb !== false) return openSite(YT_SITE);
  if (it.site) return isFolder(it.site) ? openGtv() : isAmb(it.site) ? openAmb() : openSite(it.site);
  launch(it.app);
}

/* ---------- Continue watching ----------
   What you've started, kept on this TV only. The Android side (Watching) says what played, how far in and, when the
   app shares it, the title. Apps that keep the title to themselves (Netflix) are matched to what you opened from here.
   It also passes on the rows of titles some apps offer a TV's home screen. */
let watch = [], cont = [], cwI = 0, cwP = 0, rows = {}, cwKey = '';
try { watch = JSON.parse(localStorage.getItem('greener.watch')) || []; } catch (e) {}
const wLoad = k => { try { return JSON.parse(localStorage.getItem(k)); } catch (e) { return null; } };
const same = (a, b) => String(a || '').toLowerCase().replace(/[^a-z0-9]/g, '') === String(b || '').toLowerCase().replace(/[^a-z0-9]/g, '');
const appBy = pkg => faItems.find(i => i.app && i.app.pkg === pkg);
const wPic = r => r.img || (r.backdrop ? 'https://image.tmdb.org/t/p/w500' + r.backdrop : '');
const wDone = e => e.pos && e.dur && e.pos / e.dur > .94;
function noteOpen(r, pkg){
  const o = { pkg, at:Date.now(), r:{ t:r.t, id:r.id, prov:r.prov, provName:r.provName, title:r.title, year:r.year, rating:r.rating, overview:r.overview || r.text, backdrop:r.backdrop, poster:r.poster, img:r.img, key:r.key, dur:r.dur } };
  try { localStorage.setItem('greener.open', JSON.stringify(o)); } catch (e) {}
}
/* Back on Home: turn what has played since last time into the list. */
function mergeWatch(){
  if (P.recs === false) return;
  let log = []; try { log = NATIVE && NATIVE.watchLog ? JSON.parse(NATIVE.watchLog()) : []; } catch (e) {}
  const open = wLoad('greener.open'), seen = wLoad('greener.watchAt') || 0, now = Date.now(); let last = seen;
  const put = e => { watch = watch.filter(x => !(x.pkg === e.pkg && (e.title ? same(x.title, e.title) || (!x.title && x.start === e.start) : !x.title))); if (!wDone(e)) watch.unshift(e); };
  log.filter(x => x.at > seen && appBy(x.pkg)).sort((a, b) => a.at - b.at).forEach(x => {
    last = Math.max(last, x.at);
    if (x.played < 120e3 || live.some(c => same(c.name, x.title))) return;                    // a quick look, or live TV
    const e = { pkg:x.pkg, start:x.start, at:x.at, pos:x.pos || 0, dur:x.dur || 0, title:x.title || '', sub:x.sub || '', img:x.art || '' };
    const mine = open && open.pkg === x.pkg && (open.rec ? open.rec === x.start : x.start - open.at > -2000 && x.start - open.at < 5 * 60e3);
    if (mine && (!e.title || same(e.title, open.r.title))) { open.rec = x.start; Object.assign(e, open.r, { img:open.r.img || e.img, dur:e.dur || open.r.dur || 0 }); }
    else if (e.title) { const r = (rows[x.pkg] || []).find(y => same(y.title, e.title)) || recs.all.find(y => same(y.title, e.title)); if (r) Object.assign(e, { t:r.t, id:r.id, prov:r.prov, provName:r.provName, overview:r.overview || r.text, backdrop:r.backdrop, img:e.img || r.img, key:r.key }); }
    else { const old = watch.find(y => y.pkg === x.pkg && y.start === x.start && y.title); if (old) Object.assign(e, old, { at:e.at, pos:e.pos || old.pos }); }
    if (e.dur && e.pos > e.dur) e.dur = 0;
    put(e);
  });
  // An app that shares nothing at all: if you opened a title from here and stayed a while, you were watching it.
  if (open && !open.rec && !open.used && now - open.at > 10 * 60e3 && !log.some(x => x.pkg === open.pkg && x.at > open.at)) { open.used = true; if (appBy(open.pkg)) put(Object.assign({ pkg:open.pkg, start:open.at, at:now, pos:0 }, open.r, { dur:0 })); }
  watch = watch.filter(e => now - e.at < 60 * 864e5).slice(0, 30);
  try { localStorage.setItem('greener.watch', JSON.stringify(watch)); localStorage.setItem('greener.watchAt', last); if (open) localStorage.setItem('greener.open', JSON.stringify(open)); } catch (e) {}
  if (NATIVE && NATIVE.appRows) NATIVE.appRows(faItems.filter(i => i.app).map(i => i.app.pkg).join(','));
  watch.filter(e => e.title && !e.looked && filmsReady() && (!wPic(e) || (e.t === 'movie' && e.id && !e.dur))).slice(0, 3).forEach(fillWatch);
  renderWatch();
}
/* A picture and a length for the ones that came without. */
async function fillWatch(e){
  e.looked = true;
  try {
    if (e.t === 'movie' && e.id) { const d = await filmGet('movie/' + e.id + '?language=en-GB'); if (d.runtime) e.dur = d.runtime * 60e3; e.backdrop = e.backdrop || d.backdrop_path; }
    else { const j = await filmGet('search/multi?query=' + encodeURIComponent(e.title)), r = (j.results || []).find(x => same(x.title || x.name, e.title) && x.backdrop_path); if (r) { e.backdrop = r.backdrop_path; e.overview = e.overview || r.overview; e.t = r.media_type; e.id = r.id; } }
    localStorage.setItem('greener.watch', JSON.stringify(watch));
  } catch (x) {}
  renderWatch();
}
window.auroraRows = o => {
  Object.keys(o || {}).forEach(p => o[p].forEach(r => { r.pkg = p; r.img = (r.img || '').replace(/^(https:\/\/ichef\.bbci\.co\.uk\/[^/]+\/)1920x1080/, '$1640x360'); if (r.max > 300) r.dur = r.max * 1000; }));
  rows = o || {}; renderWatch();
};
/* Titles the app itself says you're part-way through, then ours, newest first. */
function renderWatch(){
  const own = []; Object.keys(rows).forEach(p => rows[p].forEach(r => { if (r.p > 0 && r.max && r.p / r.max < .95 || /continu|resume/i.test(r.group)) own.push(Object.assign({}, r, { pos:r.p, dur:r.max, pc:r.max <= 300 })); }));
  cont = watch.filter(e => appBy(e.pkg)).concat(own.filter(r => !watch.some(e => e.pkg === r.pkg && same(e.title, r.title)))).sort((a, b) => b.at - a.at).slice(0, 12);
  const html = cont.map(e => wCard(e, true)).join('');
  if (html !== cwKey) $('cwRow').innerHTML = cwKey = html;
  warmRows();
  $('filmsBox').classList.toggle('hascw', cont.length > 0); arKey = '';
  if (layer === 'home') focusHome();
}
const wName = e => { const a = appBy(e.pkg); return a ? itemName(a) : e.provName || ''; };
const wLeft = e => { const m = Math.round((e.dur - e.pos) / 60e3); return e.pc ? '' : e.dur && e.pos ? hrMin(Math.max(1, m)) + ' left' : e.pos ? hrMin(Math.max(1, Math.round(e.pos / 60e3))) + ' in' : ''; };
function wCard(e, named){
  if ('web' in e) return '<div class="cw web' + (e.web ? '' : ' plus') + '">' + (e.web && favOf(e.web) ? '<img class="favi" src="' + esc(favOf(e.web)) + '" alt="">' : '') + '<div class="btx"><b>' + (e.web ? esc(e.web.name) : 'Add a website') + '</b>' + (e.web ? '<span>' + esc(headOf(e.web)) + '</span>' : '') + '</div></div>';
  const i = wPic(e), titled = e.img && /netflix|itv/i.test(e.pkg), sub = e.start || named, bar = e.pos && e.dur ? '<u><i style="width:' + clamp(Math.round(e.pos / e.dur * 100), 3, 100) + '%"></i></u>' : '';
  return '<div class="cw">' + (i ? '<div class="cwi" style="background-image:url(\'' + esc(i).replace(/'/g, '%27') + '\')"></div>' : '') + (titled && !sub ? '' : '<div class="bsh"></div>') + '<div class="btx">' + (titled ? '' : '<b>' + esc(e.title || 'Carry on in ' + wName(e)) + '</b>') +      // Netflix's and ITVX's pictures have the title on them already
    (sub ? '<span>' + esc([named && wName(e), wLeft(e)].filter(Boolean).join(' \u00b7 ') || 'Carry on watching') + '</span>' : '') + bar + '</div></div>';
}
function openWatch(e){
  if (!e) return;
  if ('web' in e) return e.web ? openMine(e.web) : addSiteTo(heads()[0], () => { arKey = ''; renderHome(); focusHome(); });
  const a = appBy(e.pkg); if (!a) return openRec(e);
  if (e.key && NATIVE && (rows[e.pkg] || []).some(r => r.key === e.key && same(r.title, e.title))) {
    noteOpen(e, e.pkg);
    return showOpening(a, itemName(a), 'Opening \u201c' + e.title + '\u201d', () => { if (!NATIVE.openRow(e.key, e.pkg) && !NATIVE.launch(e.pkg)) hideOpening(); });
  }
  if (e.title && a.core) return openRec(Object.assign({}, e, { prov:a.core.id, provName:a.core.name }));
  if (e.title) noteOpen(e, e.pkg);
  openItem(a);
}
function watchInfo(e){
  if (!e) return;
  if ('web' in e) { if (!e.web) return openWatch(e); openSettings(); stack = [sitePage(e.web)]; sIdx = 0; return renderSettings(); }
  if (!e.start && !e.key && e.id) return openInfo(e);
  const go = { label:'Open in ' + wName(e), run:() => { closeInfo(); openWatch(e); } }, close = { label:'Close', run:() => closeInfo() };
  const drop = { label:'Remove', run:() => { watch = watch.filter(x => x !== e); try { localStorage.setItem('greener.watch', JSON.stringify(watch)); } catch (x) {} closeInfo(); renderWatch(); } };
  showInfo({ kick:wName(e), title:e.title || 'Carry on in ' + wName(e), over:e.overview || e.text || e.sub || '', bg:wPic(e), meta:wLeft(e) ? '<span>' + esc(wLeft(e)) + '</span>' : '', btns:e.start ? [go, drop, close] : [go, close] });
}
function clearWatch(){ watch = []; ['greener.watch', 'greener.open'].forEach(k => localStorage.removeItem(k)); try { localStorage.setItem('greener.watchAt', Date.now()); } catch (e) {} if (NATIVE && NATIVE.watchClear) NATIVE.watchClear(); renderWatch(); }

/* Land on an app in Home's row and its own titles take the widgets' place: what you were watching there, then its picks. */
let arKey = '', arItems = [], arI = 0, arP = 0, arOn = false, arT = 0;
function appTitles(it){
  if (it && isFolder(it.site)) return mySites().slice().sort((a, b) => (b.used || 0) - (a.used || 0)).slice(0, 11).map(k => ({ web:k })).concat({ web:null });      // Greener TV: your websites, last opened first
  if (!it || !it.app || P.recs === false || (it.core && it.core.id === 'youtube' && P.ytWeb !== false)) return [];
  const pkg = it.app.pkg, mine = watch.filter(e => e.pkg === pkg).concat(cont.filter(e => e.pkg === pkg && !e.start));
  const picks = (rows[pkg] || []).length ? rows[pkg] : recs.all.filter(r => it.core && r.prov === it.core.id && r.backdrop).map(r => Object.assign({ pkg }, r));
  return mine.concat(picks.filter(r => !mine.some(e => same(e.title, r.title)))).slice(0, 12);
}
/* Fetch the pictures you'd see first on each app before you get there, two at a time once Home has settled. Held on to,
   so they are there the moment you land; the ones further along a row follow when that row opens. */
const warm = new Map(); let warmT = 0, warmRun = 0;
function warmPic(u){
  if (!u || warm.has(u)) return Promise.resolve();
  return new Promise(res => { const i = new Image(), t = setTimeout(res, 8000); warm.set(u, i); i.onload = () => { clearTimeout(t); res(); }; i.onerror = () => { clearTimeout(t); warm.delete(u); res(); }; i.src = u; });
}
function warmRows(){
  clearTimeout(warmT); const my = ++warmRun;
  warmT = setTimeout(async () => {
    const want = []; dockItems().forEach(it => appTitles(it).slice(0, 5).forEach(e => { const u = 'web' in e ? '' : wPic(e); if (u && want.indexOf(u) < 0) want.push(u); }));
    Array.from(warm.keys()).forEach(u => { if (want.indexOf(u) < 0) warm.delete(u); });
    const left = want.slice(), go = async () => { while (left.length && my === warmRun) { if (document.hidden) return; await warmPic(left.shift()); } };
    await Promise.all([go(), go()]);
  }, 1200);      // coming back to Home starts it again
}
function paintAppRow(){
  const it = !startTop && (hZone === 'dock' || hZone === 'aprow') ? dockItems()[dIdx] : null, k = !it ? '' : it.app ? it.app.pkg : isFolder(it.site) ? 'gtv' : '', set = on => { arOn = on; $('front').classList.toggle('appon', on); };
  if (!k) { clearTimeout(arT); arKey = ''; if (arOn) set(false); return; }
  const show = () => {
    arItems = appTitles(it); arI = hZone === 'aprow' ? clamp(arI, 0, Math.max(0, arItems.length - 1)) : 0; arP = 0;
    if (arItems.length) $('fAppRow').innerHTML = arItems.map(e => wCard(e, false)).join('');
    else if (hZone === 'aprow') hZone = 'dock';
    set(arItems.length > 0); mark();
  };
  const mark = () => { const c = $('fAppRow').children; for (let i = 0; i < c.length; i++) c[i].classList.toggle('focus', hZone === 'aprow' && i === arI); if (arOn) arP = byWhole($('fAppRow'), $('fApp'), arI, arP); };
  if (arKey === k) return mark();
  const wait = arKey !== '' || hZone === 'aprow' ? 0 : 1; arKey = k; clearTimeout(arT);
  if (hZone === 'aprow') return show();
  arT = setTimeout(() => { if (arKey === k && (hZone === 'dock' || hZone === 'aprow')) show(); }, wait ? 160 : 90);      // flicking past costs nothing
}

/* ---------- moving around Home ----------
   Zones from top to bottom; the ones with nothing in them are skipped. */
function zones(){
  return [wantWidgets().length && 'wid', arOn && 'aprow', 'dock', cont.length && 'cont', recs.posters.length && 'posters', (recs.posters.length || cont.length) && faItems.length && 'fapps', live.length && 'live', radioOn() ? 'radio' : 'foot'].filter(Boolean);
}
function focusHome(){
  $('filmsBox').classList.toggle('none', !recs.posters.length && !cont.length);
  const z = zones();
  if (startTop) { hZone = z[0]; wIdx = dIdx = 0; } else if (z.indexOf(hZone) < 0 && hZone !== 'foot') hZone = z[0];
  wIdx = clamp(wIdx, 0, Math.max(0, wantWidgets().length - 1));
  paintFront(); paintAppRow(); paintRecs(); paintRadioRow(); paintFoot();
  const vh = innerHeight; let y = 0;
  if (hZone === 'cont' || hZone === 'posters' || hZone === 'fapps') y = $('filmsBox').offsetTop;
  else if (hZone === 'live') y = $('liveBox').offsetTop;
  else if (hZone === 'radio' || hZone === 'foot') y = $('duo').offsetTop;
  y = Math.min(y, Math.max(0, $('homeInner').scrollHeight - vh));
  $('homeInner').style.transform = 'translateY(' + (-y) + 'px)';
  $('home').classList.toggle('scrolled', y > 2);
}
function goSection(z){
  startTop = false; hZone = z; if (z === 'live') { lIdx = 0; lvList = false; }
  if (zones().indexOf(hZone) < 0) { toast(z === 'live' ? 'No live channels on this Fire TV yet' : z === 'radio' ? 'Turn on the Radio row in Settings first' : 'Nothing here yet'); hZone = zones()[0]; }
  focusHome();
}
function goTop(){ startTop = true; focusHome(); }
function homeKey(dir, ok, rep){
  const z = zones(), at = z.indexOf(hZone === 'foot' && radioOn() ? 'radio' : hZone), left = dir === 'left', side = left || dir === 'right', d = left ? -1 : 1;
  const edge = () => { if (left && !rep) openMenu(); };
  if (dir === 'up' || dir === 'down') {
    if (hZone === 'wid') { const n = nextWidget(wIdx, dir); if (n >= 0) { wIdx = n; return focusHome(); } }
    const step = dir === 'up' ? -1 : 1;
    if (hZone === 'live' && lvList && live[lIdx + step]) { lIdx += step; return focusHome(); }
    if (hZone === 'radio') { const n = rdI + step * RD_COLS, last = rdList.length - 1, row = i => Math.floor(i / RD_COLS); if (n >= 0 && (n <= last || row(rdI) < row(last))) { rdI = Math.min(n, last); return focusHome(); } }
    const to = z[at + step]; if (!to) return;
    if (to === 'live') { lvList = false; if (!live[lIdx] || live[lIdx].guideCard) lIdx = 0; }
    if (to === 'wid' && (P.layout === 'blocks' || P.layout === 'side')) wIdx = dir === 'up' ? wantWidgets().length - 1 : 0;
    hZone = to; return focusHome();
  }
  if (hZone === 'wid' && ok) return openWidget(wantWidgets()[wIdx]);
  if (hZone === 'wid' && side) {
    const n = nextWidget(wIdx, dir); if (n < 0) return edge(); wIdx = n;
  }
  if (hZone === 'dock') { if (ok) return openItem(dockItems()[dIdx]); if (left && !dIdx) return edge(); dIdx = clamp(dIdx + d, 0, dockItems().length - 1); }
  if (hZone === 'aprow') { if (left && !arI) return edge(); arI = clamp(arI + d, 0, arItems.length - 1); }
  if (hZone === 'cont' && side) { if (left && !cwI) return edge(); cwI = clamp(cwI + d, 0, cont.length - 1); }
  if (hZone === 'posters' && side) { if (left && !pIdx) return edge(); pIdx = clamp(pIdx + d, 0, recs.posters.length - 1); }
  if (hZone === 'fapps') { if (ok) return openItem(faItems[fmA]); if (left && !fmA) return edge(); fmA = clamp(fmA + d, 0, faItems.length - 1); }
  if (hZone === 'live' && side) { if (left === lvList) return left ? edge() : openTvg(); lvList = left; if (!left && live[lIdx].guideCard) lIdx = 0; }
  if (hZone === 'foot') { if (ok) return openSport(); if (left && !radioOn()) return edge(); if (left) hZone = 'radio'; }
  else if (hZone === 'radio' && side) { if (left && rdI % RD_COLS === 0) return edge(); if (left) rdI--; else if (rdI % RD_COLS < RD_COLS - 1 && rdI < rdList.length - 1) rdI++; else hZone = 'foot'; }
  focusHome();
}

/* ---------- the menu: the three-lines button ---------- */
const MENU_ALL = [['home', 'Home'], ['films', 'Films & TV'], ['live', 'Live TV'], ['football', 'Football'], ['games', 'Games'], ['apps', 'Apps'], ['radio', 'Radio'], ['amb', 'Ambiance'], ['search', 'Search'], ['custom', 'Customise'], ['settings', 'Settings']];
let MENU = MENU_ALL, MENU_BIG = 8, mIdx = 0, menuPage = '';       // menuPage: the page opened from the menu, so Back returns there
let menuFrom = null;       // the page the menu was opened over
function openMenu(){
  menuFrom = layer === 'home' ? null : { layer, page:menuPage }; menuPage = '';
  MENU = loadGames().ready ? MENU_ALL : MENU_ALL.filter(m => m[0] !== 'games');
  const extra = installed.filter(a => a.menu).map(a => ['app:' + a.pkg, a.menu]);      // companion apps on this TV, after Ambiance
  if (extra.length) MENU = MENU.slice(0, -3).concat(extra, MENU.slice(-3));
  MENU_BIG = MENU.length - 3;      // Games only with RetroArch on this TV
  $('mBig').classList.toggle('eight', MENU_BIG === 8); $('mBig').classList.toggle('nine', MENU_BIG > 8);
  const on = { sport:'football', amb:'amb', games:'games', tvg:'live', radio:'radio' }[layer] || { cont:'films', posters:'films', fapps:'films', live:'live', radio:'radio', foot:'football' }[hZone];
  mIdx = Math.max(0, MENU.findIndex(m => m[0] === on));
  if (layer !== 'home') $(layer).classList.add('hidden'); else pushNav();
  layer = 'menu';
  $('mBig').innerHTML = MENU.slice(0, MENU_BIG).map(m => '<div class="mw"><b>' + esc(m[1]) + '</b></div>').join('');
  $('mSmall').innerHTML = MENU.slice(MENU_BIG).map(m => '<div class="mw"><b>' + m[1] + '</b></div>').join('');
  $('menu').classList.remove('hidden'); paintMenu();
}
function paintMenu(){ $('menu').querySelectorAll('.mw').forEach((e, i) => e.classList.toggle('focus', i === mIdx)); }
function closeMenu(viaBack){ radioBack(); $('menu').classList.add('hidden'); if (layer === 'menu') layer = 'home'; if (!viaBack) popNavSilently(); focusHome(); }
// Right or the three-lines button: put the menu away, back to whatever it was opened over.
function leaveMenu(){
  if (!menuFrom) return closeMenu();
  $('menu').classList.add('hidden'); layer = menuFrom.layer; menuPage = menuFrom.page; $(layer).classList.remove('hidden');
}
function menuKey(dir, ok){
  if (ok) return menuGo(MENU[mIdx][0]);
  if (dir === 'down') mIdx = mIdx < MENU_BIG ? mIdx + 1 : mIdx;
  else if (dir === 'up') mIdx = mIdx >= MENU_BIG ? MENU_BIG - 1 : Math.max(0, mIdx - 1);
  else if (mIdx >= MENU_BIG) mIdx = clamp(mIdx + (dir === 'left' ? -1 : 1), MENU_BIG, MENU.length - 1);
  else if (dir === 'right') return leaveMenu();
  paintMenu();
}
function menuGo(k){
  closeMenu(false);
  if (k.startsWith('app:')) { const a = installed.find(x => 'app:' + x.pkg === k); return a && launch(a); }
  const page = { live:openTvg, radio:openRadio, football:openSport, amb:openAmb, games:openGames, apps:openAll, search:startSearch, custom:openCustom, settings:openSettings }[k];
  if (['live', 'radio', 'football', 'amb', 'games', 'apps'].includes(k)) menuPage = k;
  if (page) return NATIVE ? page() : setTimeout(page, 60);     // in a browser, let the history step back first
  if (k === 'home') return goTop();
  if (k === 'films') pIdx = cwI = 0;
  goSection(k === 'films' ? cont.length ? 'cont' : 'posters' : k);
}

/* ---------- Films & TV: what you're part-way through, then posters over a soft picture of the one you're on, its story, then every streaming app ---------- */
let fmA = 0, fmP = 0, faP = 0, fmHtml = '';
function paintFilms(){
  const p = $('fmRow').children, a = $('fmApps').children, w = $('cwRow').children, inCont = hZone === 'cont', r = inCont ? cont[cwI = clamp(cwI, 0, Math.max(0, cont.length - 1))] : recs.posters[pIdx], inApps = hZone === 'fapps', on = layer === 'home' && (inApps || inCont || hZone === 'posters');
  fmA = clamp(fmA, 0, Math.max(0, a.length - 1));
  for (let k = 0; k < p.length; k++) p[k].classList.toggle('focus', hZone === 'posters' && k === pIdx);
  for (let k = 0; k < w.length; k++) w[k].classList.toggle('focus', inCont && k === cwI);
  for (let k = 0; k < a.length; k++) a[k].classList.toggle('focus', inApps && k === fmA);
  $('filmsBox').classList.toggle('inapps', inApps); $('filmsBox').classList.toggle('live', on);
  if (!r) return;
  const html = '<b>' + esc(r.title || 'Carry on in ' + wName(r)) + '</b><em>' + (inCont ? [wName(r), wLeft(r)] : [r.provName, r.t === 'tv' ? 'Series' : 'Film', r.year, +r.rating ? '\u2605 ' + r.rating : '']).filter(Boolean).map(esc).join('  \u00b7  ') + '</em><span>' + esc(r.overview || '') + '</span>';
  if (html !== fmHtml) $('fmInfo').innerHTML = fmHtml = html;
  softArt('fmArt', r.k ? r : Object.assign({}, r, { k:r.title }));
  cwP = byWhole($('cwRow'), $('cwView'), cwI, cwP);
  fmP = byWhole($('fmRow'), $('fmView'), pIdx, fmP); faP = byWhole($('fmApps'), $('faView'), fmA, faP);
}
/* Rows move by whole items, so nothing is ever left half on the screen. */
function byWhole(row, view, i, first){
  const c = row.children; if (!c[1]) return 0;
  const step = (c[c.length - 1].offsetLeft - c[0].offsetLeft) / (c.length - 1), n = Math.round(view.clientWidth / step);
  first = clamp(first, Math.max(0, i - n + 1), i);
  row.style.transform = 'translateX(' + -first * step + 'px)';
  return first;
}
/* ---------- Ambiance ----------
   The scene you're on fills the screen, with the names of them all as big words down the side (scenes.js). OK fades the
   words away and the picture starts to move (AmbiActivity). OK there turns the sound on or off, Back returns.
   Only natural sound plays, never music. */
const SCENES = window.GREENER_SCENES || [];
let amIdx = 0, amOn = false, amT, amTimer = false, amShown = '';       // amTimer: on the sleep timer; amShown: the picture that's up
const sceneSmall = s => 'https://i.ytimg.com/vi/' + s.yt + '/hq2.jpg';
const sceneBig = s => 'https://i.ytimg.com/vi/' + s.yt + '/maxres2.jpg';
function openAmb(){
  layer = 'amb'; amTimer = false; endScene(); $('amb').classList.remove('hidden'); pushNav();
  amIdx = Math.max(0, SCENES.findIndex(s => s.yt === localStorage.getItem('greener.scene')));       // the one you had on last
  if (!$('amIn').children.length) $('amIn').innerHTML = SCENES.map(s => '<b>' + esc(s.n) + '</b>').join('');
  paintAmb();
}
function closeAmb(){ clearTimeout(amT); $('amb').classList.add('hidden'); if (layer === 'amb') { layer = 'home'; focusHome(); } }
function paintAmb(){
  const c = $('amIn').children, n = c.length, left = sleepLeft();
  for (let i = 0; i < n; i++) {                       // the words go round for ever, the chosen one always in the same place
    let k = (((i - amIdx) % n) + n) % n; if (k > n / 2) k -= n;
    const far = Math.abs(k);
    c[i].style.transform = 'translateY(' + (k * 4.7 + Math.sign(k) * .9).toFixed(2) + 'vw) scale(' + (k ? .62 : 1) + ')';
    c[i].style.opacity = k ? [0, .74, .52, .3][far] || 0 : amTimer ? .74 : 1;
    c[i].classList.toggle('jump', far > 4);           // out of sight: move to the other end without crossing the screen
  }
  $('amSleep').textContent = left ? 'Sleeps in ' + minsText(left) : 'Sleep timer off'; $('amSleep').classList.toggle('focus', amTimer);
  if (!amOn) showScene(SCENES[amIdx]);
}
/* The picture behind: the small one at once, then the sharp one if you stay. Only two are ever kept. */
function showScene(s){
  clearTimeout(amT); if (!s || amShown === sceneBig(s)) return;
  const put = async (url, ok) => {
    const p = new Image(); p.src = url;
    try { await p.decode(); } catch (e) { return; }
    if (SCENES[amIdx] !== s || (ok && !ok(p)) || $('amb').classList.contains('hidden') || amOn) return;
    const box = $('amBack'); while (box.children.length > 1) box.firstChild.remove();
    amShown = url; box.appendChild(p); p.getBoundingClientRect(); p.className = 'on';
  };
  if (amShown !== sceneSmall(s)) put(sceneSmall(s), () => amShown !== sceneBig(s));
  amT = setTimeout(() => put(sceneBig(s), p => p.naturalWidth > 400), 260);
}
function ambKey(dir, ok){
  if (amOn) return;
  const n = SCENES.length;
  if (amTimer) { if (ok) nextSleep(); else if (dir) amTimer = false; }
  else if (ok) return playScene(SCENES[amIdx]);
  else if (dir === 'left') return openMenu();
  else if (dir === 'right') amTimer = true;
  if (!ok && (dir === 'up' || dir === 'down')) amIdx = (amIdx + (dir === 'up' ? n - 1 : 1)) % n;
  paintAmb();
}
async function playScene(s){
  if (amOn) return;
  amOn = true; radioOff(); clearTimeout(amT); try { localStorage.setItem('greener.scene', s.yt); } catch (e) {}
  const st = $('amStill'), pic = new Image(); st.innerHTML = '<img src="' + (amShown === sceneBig(s) ? amShown : sceneSmall(s)) + '" alt=""><i class="aml"></i>'; st.classList.remove('hidden'); requestAnimationFrame(() => st.classList.add('on'));
  pic.src = sceneBig(s);
  await Promise.race([(pic.decode ? pic.decode() : Promise.resolve()).then(() => { if (amOn && pic.naturalWidth > 400) st.querySelector('img').replaceWith(pic); }, () => {}), new Promise(r => setTimeout(r, 1500))]);
  await new Promise(r => setTimeout(r, 380));                // let the still finish fading in before the player opens over it
  if (!amOn) return;
  if (NATIVE) st.querySelector('.aml')?.remove();                // the scene's own screen carries on with the line
  if (NATIVE) return NATIVE.openScene ? NATIVE.openScene(s.yt, s.from || 0, !!s.silent) : endScene();
  st.insertAdjacentHTML('beforeend', '<iframe allow="autoplay" src="' + 'https://www.youtube.com/embed/' + s.yt + '?autoplay=1&mute=1&controls=0&start=' + s.from + '"></iframe>');   // browser preview
}
function endScene(){ if (!amOn) return; amOn = false; const st = $('amStill'); st.classList.remove('on'); setTimeout(() => { if (!amOn) { st.classList.add('hidden'); st.innerHTML = ''; } }, 420); if (layer === 'amb') paintAmb(); }

/* ---------- Genie's own key ----------
   Optional: anyone can add a free Gemini key of their own on their TV. It's tried first and only kept if it works, so an
   empty or mistyped one never replaces a key that's already there. */
function askGenieKey(){ openKeyboard('Your Gemini key', '', window.auroraKey, false, true); }
window.auroraKey = async v => {
  v = (v || '').replace(/\s/g, ''); if (!v) return;
  toast('Checking the key');
  try {
    const r = await fetch('https://generativelanguage.googleapis.com/v1beta/models?pageSize=1', { headers:{ 'x-goog-api-key':v } });
    if (!r.ok) return toast(r.status === 429 || r.status >= 500 ? 'Google is busy. Try again in a minute.' : 'That key didn\u2019t work. Check it and try again.');
    P.geminiKey = v; save(); toast('Genie is ready'); if (layer === 'settings') renderSettings();
  } catch (e) { toast('Couldn\u2019t check the key. Is the internet working?'); }
};

/* ---------- football page ---------- */
/* While your team is playing, the two boxes under the score turn into the match's own numbers and what has happened. */
let fbStats = null, statBusy = false;
const STATS = [['possessionPct', 'Possession', '%'], ['totalShots', 'Shots'], ['shotsOnTarget', 'On target'], ['accuratePasses', 'Passes'], ['wonCorners', 'Corners'], ['foulsCommitted', 'Fouls']];
async function loadStats(){
  const m = fbNext(); if (!m || !fbLive || fbLive.id !== m.id || fbLive.state !== 'in' || layer !== 'sport' || statBusy) return;
  statBusy = true;
  try {
    const j = await getJson(ESPN + 'site/v2/sports/soccer/' + m.slug + '/summary?event=' + m.id), side = h => ((j.boxscore || {}).teams || []).find(t => t.homeAway === h) || {};
    const val = (t, k) => { const x = (t.statistics || []).find(s => s.name === k); return x ? Math.round(+x.displayValue) : null; }, H = side('home'), A = side('away');
    fbStats = { id:m.id, rows:STATS.map(([k, l, u]) => ({ l, u:u || '', h:val(H, k), a:val(A, k) })).filter(r => r.h != null && r.a != null),
      ev:(j.keyEvents || []).filter(e => e.scoringPlay || /card|penalty.*(miss|save)/i.test((e.type || {}).text)).map(e => { const t = e.type.text, p = (e.participants || [])[0];
        return { c:(e.clock || {}).displayValue || '', k:e.scoringPlay ? 'goal' : /red/i.test(t) ? 'red' : /yellow/i.test(t) ? 'yel' : 'miss', n:p ? p.athlete.displayName : '', x:/own/i.test(t) ? 'own goal' : /penalt/i.test(t) ? e.scoringPlay ? 'penalty' : 'missed penalty' : '', mine:(e.team || {}).id === team().id }; }).reverse() };
    if (layer === 'sport') paintSport();
  } catch (e) {} finally { statBusy = false; }
}
function openSport(){
  layer = 'sport'; $('sport').classList.remove('hidden'); pushNav();
  paintSport(); loadFootball(); pollMatch(); loadStats();
}
/* Football on Home, beside Radio: the next match, how the last few went, and where that leaves them. OK opens the page. */
let ftHtml = '';
function paintFoot(){
  $('duo').classList.toggle('solo', !radioOn());
  $('ftCard').classList.toggle('focus', layer === 'home' && hZone === 'foot');
  const t = team(), m = fbNext(), s = m && scoreLine(m); let html;
  if (!fb) html = '<div class="fi"><div class="wh">Getting ' + esc(t.name) + '\u2019s matches</div></div>';
  else {
    const me = fb.table.findIndex(r => r.id === t.id), from = clamp(me - 2, 0, Math.max(0, fb.table.length - 5));
    html = '<div class="fi"><div class="fnext"><div><div class="wh">' + (s ? esc(s.c) : m ? 'Next match' : 'No matches scheduled yet') + '</div>' + (m ? '<div class="nt">' + esc(versus(m)) + '</div><div class="wd nw">' + (s ? 'Kicked off ' + fmtTime(new Date(m.at)) : esc(matchWhen(m))) + '</div>' : '') + '</div>' + (s ? '<div class="nt">' + s.s + '</div>' : m ? crests(m) : '') + '</div>'
      + '<div class="fhalf"><div><div class="wrow"><span class="wh">Results</span></div>' + fb.past.slice(0, 4).map(x => '<div class="fx"><span class="wd">' + esc(dayWord(x.at)) + '</span><img src="' + crest(x.oid) + '" alt=""><span><b>' + esc(x.op) + '</b></span><b class="r' + (x.a > x.b ? 'W' : x.a < x.b ? 'L' : 'D') + '">' + x.a + '\u2013' + x.b + '</b></div>').join('') + '</div>'
      + '<div><div class="wrow"><span class="wh">Premier League</span></div><div class="ftab">' + fb.table.slice(from, from + 5).map(r => '<div' + (r.id === t.id ? ' class="me"' : '') + '><i>' + r.r + '</i><span>' + esc(r.n) + '</span><b>' + r.pts + '</b></div>').join('') + '</div></div></div></div>';
  }
  if (html !== ftHtml) $('ftCard').innerHTML = ftHtml = html;
}
function closeSport(){ $('sport').classList.add('hidden'); if (layer === 'sport') layer = 'home'; focusHome(); }
function paintSport(){
  const t = team(), m = fbNext();
  if (!fb) { $('spBody').innerHTML = '<div class="spEmpty">Getting ' + esc(t.name) + '\u2019s matches. If nothing appears, check the internet connection.</div>'; return; }
  const s = m && scoreLine(m), line = (x, right) => '<div class="fx"><span class="wd">' + esc(dayWord(x.at)) + '</span><img src="' + crest(x.oid) + '" alt=""><span><b>' + esc(x.op) + '</b> <span class="wd">' + (x.home ? 'home' : 'away') + '</span></span><b>' + right + '</b></div>';
  const live = s && fbLive.state === 'in', st = live && fbStats && fbStats.id === m.id ? fbStats : null, mineHome = m && m.home;
  const nums = () => st && st.rows.length ? st.rows.map(r => { const tot = r.h + r.a, w = tot ? r.h / tot * 100 : 50; return '<div class="stt"><div><b>' + r.h + r.u + '</b><span>' + r.l + '</span><b>' + r.a + r.u + '</b></div><p class="' + (mineHome ? 'mh' : 'ma') + '"><i style="width:' + w + '%"></i><u></u></p></div>'; }).join('') : '<div class="wd">' + (st ? 'No stats for this match yet' : 'Getting the match stats') + '</div>';
  // Every goal, and as many of the latest cards as fit.
  const cards = st ? st.ev.filter(e => e.k !== 'goal').slice(0, Math.max(0, 9 - st.ev.filter(e => e.k === 'goal').length)) : [];
  const evs = () => st && st.ev.length ? st.ev.filter(e => e.k === 'goal' || cards.includes(e)).slice(0, 9).map(e => '<div class="fx ev"><span class="wd">' + esc(e.c) + '</span><i class="' + e.k + '"></i><span><b>' + esc(e.n || 'Goal') + '</b>' + (e.x ? ' <span class="wd">' + e.x + '</span>' : '') + '</span><img src="' + crest(e.mine ? team().id : m.oid) + '" alt=""></div>').join('') : '<div class="wd">No goals or cards yet</div>';
  const top = !m ? '<div class="wh">No matches scheduled yet</div>' : '<div class="wrow"><span class="wh">' + (s ? esc(s.c) : 'Next match') + '</span><span class="wd">' + esc(m.comp) + '</span></div>' +
    (live ? '<div class="big"><span><img src="' + crest(mineHome ? t.id : m.oid) + '" alt=""><b>' + esc(mineHome ? t.name : m.op) + '</b></span><strong>' + s.s + '</strong><span><b>' + esc(mineHome ? m.op : t.name) + '</b><img src="' + crest(mineHome ? m.oid : t.id) + '" alt=""></span></div>'
      : '<div class="wrow end"><div><div class="nt">' + esc(versus(m)) + '</div><div class="wd nw">' + (s ? 'Kicked off ' + fmtTime(new Date(m.at)) : esc(matchWhen(m))) + '</div></div>' + (s ? '<div class="nt">' + s.s + '</div>' : crests(m)) + '</div>');
  $('spBody').innerHTML = '<div class="spl' + (live ? ' live' : '') + '"><div class="card nm">' + top + '</div><div class="sp2">' +
    (live ? '<div class="card"><div class="wh">Match stats</div>' + nums() + '</div><div class="card"><div class="wh">Goals and cards</div>' + evs() + '</div>'
      : '<div class="card"><div class="wh">Coming up</div>' + fb.next.filter(x => x !== m).slice(0, 6).map(x => line(x, fmtTime(new Date(x.at)))).join('') + '</div>' +
        '<div class="card"><div class="wrow"><span class="wh">Results</span>' + fbForm() + '</div>' + fb.past.slice(0, 6).map(x => line(x, x.a + '\u2013' + x.b)).join('') + '</div>') + '</div></div>' +
    '<div class="card tbl"><table><tr class="th"><td></td><td>Premier League</td><td>P</td><td>GD</td><td>Pts</td></tr>' + fb.table.map(r => '<tr' + (r.id === t.id ? ' class="me"' : '') + '><td>' + r.r + '</td><td>' + esc(r.n) + '</td><td>' + r.p + '</td><td>' + r.gd + '</td><td><b>' + r.pts + '</b></td></tr>').join('') + '</table></div>';
}
function sportKey(dir){ if (dir === 'left') openMenu(); }

/* ---------- Customise ----------
   Choices on the left, Home as it will look on the right. */
let cIdx = 0, cRows = [];
const teamList = () => (fb && fb.table.length ? fb.table.map(t => [t.id, t.n]) : [[team().id, team().name]]).sort((a, b) => a[1].localeCompare(b[1]));
function setTeam(id){ const t = teamList().find(x => x[0] === id); if (!t) return; P.team = { id, name:t[1] }; const table = fb && fb.table; fb = table ? { t:0, team:id, next:[], past:[], table } : null; fbLive = null; save(); loadFootball(true); }
function setWidget(i, k){
  const w = (P.widgets && P.widgets.length === 3 ? P.widgets : ['football', 'news', 'weather']).slice(), j = w.indexOf(k);
  if (j >= 0 && j !== i) w[j] = w[i];                          // already showing somewhere else: swap them
  w[i] = k; P.widgets = w; save(); refreshInfo();
}
const lookName = () => { const l = LOOKS.find(x => Object.keys(x[1]).every(k => P[k] === x[1][k])); return l ? l[0] : 'Your own'; };
function customRows(){
  const w = P.widgets && P.widgets.length === 3 ? P.widgets : ['football', 'news', 'weather'], n = SLOTS[P.layout], names = slotNames(P.layout).map(x => x ? x + ' widget' : 'Widget');
  return [{ l:'Layout', o:LAYOUTS, g:() => P.layout, s:v => { P.layout = v; } }]
    .concat(canSide() ? [{ l:'Side', o:WSIDES, g:sideNow, s:v => { P.wSide = v; } }] : [])
    .concat(n ? [{ l:'Widget style', o:WSTYLES, g:() => P.wStyle || 'open', s:v => { P.wStyle = v; } }] : [])
    .concat([{ l:'Background', o:backs(), g:() => P.back, s:v => { P.back = v; loadBack(); } }])
    .concat(P.back === 'art' ? [{ l:'Art style', o:Object.keys(ART_STYLES).map(k => [k, ART_STYLES[k]]), g:() => P.artStyle, s:v => { P.artStyle = v; artNext = null; artRecent = []; loadBack(); prepareArt(); } }] : [])
    .concat(names.slice(0, n).map((l, i) => ({ l, o:WIDGETS, g:() => w[i], s:v => setWidget(i, v) })), [
      { l:'Football team', o:teamList(), g:() => team().id, s:setTeam },
      { l:'Colours', o:LOOKS.map(x => [x[0], x[0]]), g:lookName, s:v => Object.assign(P, LOOKS.find(x => x[0] === v)[1]) },
      { l:'Highlight', o:HIGHLIGHTS, g:() => P.focus, s:v => { P.focus = v; } },
      { l:'Text size', o:SIZES.map(s => [s[0], s[1]]), g:() => P.size || 'm', s:v => { P.size = v; } },
      { l:'Easy-read', o:[['0', 'Off'], ['1', 'On']], g:() => P.easy ? '1' : '0', s:v => { P.easy = v === '1'; } }
    ]);
}
function openCustom(){ layer = 'custom'; cIdx = 0; $('custom').classList.remove('hidden'); pushNav(); paintCustom(); loadFootball(); }
function closeCustom(){ $('custom').classList.add('hidden'); if (layer === 'custom') layer = 'home'; goTop(); }
function paintCustom(){
  cRows = customRows(); cIdx = clamp(cIdx, 0, cRows.length - 1);
  $('cRows').innerHTML = cRows.map((r, i) => { const o = r.o.find(x => String(x[0]) === String(r.g())); return '<div class="crow' + (i === cIdx ? ' focus' : '') + '"><span>' + r.l + '</span><b>' + esc(o ? o[1] : r.g()) + '</b></div>'; }).join('');
  $('cRows').children[cIdx].scrollIntoView({ block:'nearest' });
  const c = $('front').cloneNode(true); c.removeAttribute('id'); c.querySelectorAll('[id]').forEach(e => e.removeAttribute('id')); c.querySelectorAll('.focus').forEach(e => e.classList.remove('focus'));
  $('cPrev').innerHTML = ''; $('cPrev').appendChild(c);
}
function customKey(dir, ok){
  if (dir === 'up' || dir === 'down') cIdx = clamp(cIdx + (dir === 'up' ? -1 : 1), 0, cRows.length - 1);
  else {
    const r = cRows[cIdx], n = r.o.length, i = r.o.findIndex(x => String(x[0]) === String(r.g()));
    r.s(r.o[(Math.max(i, dir === 'left' ? 0 : -1) + (dir === 'left' ? -1 : 1) + n) % n][0]); save(); applyTheme(); wIdx = 0; renderFront(); renderLive();
  }
  paintCustom();
}

/* ---------- the Greener TV page: your own websites ----------
   Sites sit under headings you name (Movies and Football to begin with). OK opens a site full screen with the ad
   blocker on; the last card under each heading adds one; the three-lines button renames, moves or removes. */
const isFolder = s => !!s && s.logo === 'greenertv', isAmb = s => !!s && s.id === 'ambiance';
const mySites = () => P.mySites || (P.mySites = []);
const heads = () => P.heads || (P.heads = ['Movies', 'Football']);
const headOf = k => heads().indexOf(k.g) >= 0 ? k.g : heads()[0];
const nameGuess = u => { const g = siteHost(u).split('.')[0]; return g.charAt(0).toUpperCase() + g.slice(1); };
const siteState = {}, stateWord = k => ({ up:'Working', slow:'Slow right now', down:'Not answering' })[(siteState[k.url] || {}).s] || '';
let gtItems = [], gtIdx = 0;
window.auroraSiteStatus = (url, s) => { siteState[url] = { s, t:Date.now() }; if (layer === 'gtv') paintGtv(); };
/* Each site's own icon is its logo. The Fire TV reads which icons a site offers, straight from that site; the first big
   enough to look sharp is kept. A site with only a tiny one, or none, shows its name. Looked for again after a month. */
const favOf = s => { const k = mySites().find(x => x.id === s.id); return k && k.iconFor === k.url && k.icon || ''; };
const favBusy = {};
function findIcons(){
  mySites().forEach(k => {
    if (favBusy[k.url] || (k.iconFor === k.url && Date.now() - (k.iconAt || 0) < 30 * 864e5)) return;
    favBusy[k.url] = true;
    if (NATIVE && NATIVE.siteIcons) return NATIVE.siteIcons(k.url);
    try { const o = new URL(/^https?:/.test(k.url) ? k.url : 'https://' + k.url).origin; auroraIcons(k.url, [o + '/apple-touch-icon.png', o + '/favicon.ico']); } catch (e) {}
  });
}
window.auroraIcons = async (url, list) => {
  let best = '', size = 0;
  for (const u of list || []) {
    const w = await new Promise(res => { const i = new Image(), t = setTimeout(() => res(0), 8000); i.onload = () => { clearTimeout(t); res(/\.svg(\?|$)/i.test(u) ? 512 : Math.min(i.naturalWidth, i.naturalHeight)); }; i.onerror = () => { clearTimeout(t); res(0); }; i.src = u; });
    if (w > size) { size = w; best = u; }
    if (size >= 120) break;
  }
  delete favBusy[url];
  if (!list) return;                                 // the site didn't answer: try again next time
  mySites().filter(k => k.url === url).forEach(k => { k.icon = size >= 48 ? best : ''; k.iconFor = url; k.iconAt = Date.now(); });
  save(); if (layer === 'gtv') paintGtv(); else if (layer === 'home') renderHome();
};
/* Sites that came with an update (sites.js): each is added once, under its heading. */
function addUpdateSites(){
  const had = P.gotSites || (P.gotSites = []); let n = 0;
  (window.GREENER_SITES || []).forEach(s => {
    if (!s || !s.url || had.indexOf(s.url) >= 0) return;
    had.push(s.url); n++;
    if (mySites().some(k => siteHost(k.url) === siteHost(s.url))) return;
    if (s.g && heads().indexOf(s.g) < 0) heads().push(s.g);
    mySites().push({ id:'u' + Date.now().toString(36) + n, name:s.name || nameGuess(s.url), url:s.url, g:s.g });
  });
  if (n) save();
  findIcons();
}
function checkSites(){
  const urls = mySites().map(k => k.url).filter(u => !siteState[u] || Date.now() - siteState[u].t > 60000); if (!urls.length) return;
  urls.forEach(u => { siteState[u] = { s:'checking', t:Date.now() }; });
  if (NATIVE && NATIVE.checkSites) return NATIVE.checkSites(JSON.stringify(urls));
  urls.forEach(u => fetch(/^https?:/.test(u) ? u : 'https://' + u, { mode:'no-cors' }).then(() => auroraSiteStatus(u, 'up'), () => auroraSiteStatus(u, 'down')));
}
function openGtv(){ layer = 'gtv'; gtIdx = 0; $('gtv').classList.remove('hidden'); pushNav(); paintGtv(); checkSites(); findIcons(); }
function closeGtv(){ $('gtv').classList.add('hidden'); if (layer === 'gtv') layer = 'home'; focusHome(); }
function paintGtv(){
  gtItems = []; let html = '';
  const card = (it, inner, cls) => { gtItems.push(it); return '<div class="gcard2 ' + cls + '"><div class="gin">' + inner + '</div></div>'; };
  heads().forEach(g => {
    html += '<div class="rhead">' + esc(g) + '</div><div class="grow">' + mySites().filter(k => headOf(k) === g).map(k => card({ k, g }, (favOf(k) ? '<img class="favi" src="' + esc(favOf(k)) + '" alt="">' : '') + '<b>' + esc(k.name) + '</b><i class="gd ' + ((siteState[k.url] || {}).s || '') + '"></i>', (siteState[k.url] || {}).s === 'down' ? 'off' : '')).join('') +
      card({ add:true, g }, '<span>Add a website</span>', 'plus') + '</div>';
  });
  html += '<div class="grow last">' + card({ head:true }, '<span>New heading</span>', 'plus slim') + '</div>';
  $('gtIn').innerHTML = html; gtIdx = clamp(gtIdx, 0, gtItems.length - 1);
  const c = gtCards(), el = c[gtIdx], it = gtItems[gtIdx]; el.classList.add('focus');
  const row = el.parentNode, top = row.previousElementSibling && row.previousElementSibling.className === 'rhead' ? row.previousElementSibling.offsetTop : row.offsetTop, room = $('gtView').clientHeight;
  $('gtIn').style.transform = 'translateY(' + (-Math.max(0, Math.min(Math.max(top - room * .25, el.offsetTop + el.offsetHeight - room * .8), $('gtIn').scrollHeight - room))) + 'px)';
  $('gtCap').textContent = it.k ? [stateWord(it.k), 'three-lines button for options'].filter(Boolean).join(', ') : it.add ? 'Goes under ' + it.g : 'Make your own section';
}
function openMine(k){ k.used = Date.now(); save(); openSite({ name:k.name, url:k.url }); }
const gtCards = () => Array.from($('gtIn').querySelectorAll('.gcard2'));
function gtvKey(dir, ok){
  const it = gtItems[gtIdx];
  if (ok) return it.k ? openMine(it.k) : it.add ? addSiteTo(it.g) : newHeading();
  const m = spatial(gtCards(), gtIdx, dir); if (m >= 0) { gtIdx = m; paintGtv(); }
}
function addSiteTo(g, done){
  openKeyboard('Web address of the site', 'https://', url => {
    if (!url || url === 'https://') return;
    openKeyboard('Name for it', nameGuess(url), name => { mySites().push({ id:Date.now().toString(36), name:name || nameGuess(url), url, g }); save(); if (done) done(); else { gtIdx = gtItems.findIndex(x => x.add && x.g === g); paintGtv(); } checkSites(); findIcons(); });
  }, true);
}
function newHeading(){
  openKeyboard('Name for the heading', '', v => { v = (v || '').trim(); if (!v) return; if (heads().some(h => h.toLowerCase() === v.toLowerCase())) return toast('You already have ' + v); heads().push(v); save(); paintGtv(); gtIdx = gtItems.findIndex(x => x.g === v); paintGtv(); });
}
/* The three-lines button: on a site its own options, on an "add" card the heading's. */
function gtvOptions(){
  const it = gtItems[gtIdx]; if (!it || it.head) return;
  openSettings(); stack = [it.k ? sitePage(it.k) : headPage(it.g)]; sIdx = 0; renderSettings();
}
function headPage(g){
  const h = heads, move = d => { const i = h().indexOf(g), j = clamp(i + d, 0, h().length - 1); h().splice(i, 1); h().splice(j, 0, g); save(); renderSettings(); };
  return { title:g, icon:'web', desc:'A heading in Greener TV.', items:() => [
    { kind:'action', label:'Rename', value:g, run:() => openKeyboard('Name for the heading', g, v => { v = (v || '').trim(); if (!v || v === g) return; if (h().some(x => x !== g && x.toLowerCase() === v.toLowerCase())) return toast('You already have ' + v); mySites().forEach(k => { if (headOf(k) === g) k.g = v; }); h()[h().indexOf(g)] = v; g = v; curPage().title = v; save(); renderSettings(); }) },
    { kind:'action', label:'Move Up', value:h().indexOf(g) ? '' : 'First', run:() => move(-1) },
    { kind:'action', label:'Move Down', value:h().indexOf(g) < h().length - 1 ? '' : 'Last', run:() => move(1) },
    ...(h().length > 1 ? [{ kind:'action', label:'Remove Heading', value:'Its websites move to ' + h().find(x => x !== g), danger:true, run:() => { const to = h().find(x => x !== g); mySites().forEach(k => { if (headOf(k) === g) k.g = to; }); P.heads = h().filter(x => x !== g); save(); popPage(); } }] : [])
  ] };
}
function sitesPage(){
  return { title:'Your Websites', icon:'web', desc:'These sit inside Greener TV. Each opens full screen, with the ad blocker on.', items:() => heads().flatMap(g => [{ kind:'header', label:g }].concat(
    mySites().filter(k => headOf(k) === g).map(k => ({ kind:'nav', label:k.name, value:siteHost(k.url), open:() => sitePage(k) })), [{ kind:'action', label:'Add a Website', value:'Under ' + g, run:() => addSiteTo(g, renderSettings) }])) };
}
function sitePage(k){
  const on = () => P.sites.some(s => s.id === k.id), both = (f, v) => { k[f] = v; P.sites.forEach(s => { if (s.id === k.id) s[f] = v; }); save(); renderHome(); renderSettings(); };
  return { title:k.name, icon:'web', desc:siteHost(k.url), items:() => [
    { kind:'action', label:'Open', run:() => openSite({ name:k.name, url:k.url }) },
    { kind:'choice', label:'Heading', options:heads().map(g => [g, g]), get:() => headOf(k), set:v => { k.g = v; save(); } },
    { kind:'toggle', label:'Show on Home Too', get:on, set:v => { P.sites = P.sites.filter(s => s.id !== k.id); if (v) P.sites.push({ id:k.id, name:k.name, url:k.url }); save(); renderHome(); } },
    { kind:'action', label:'Rename', value:k.name, run:() => openKeyboard('Name for it', k.name, v => { if (v) both('name', v); }) },
    { kind:'action', label:'Web Address', value:siteHost(k.url), run:() => openKeyboard('Web address of the site', k.url, v => { if (v) { both('url', v); findIcons(); } }, true) },
    { kind:'action', label:'Remove', danger:true, run:() => { P.mySites = mySites().filter(x => x !== k); P.sites = P.sites.filter(s => s.id !== k.id); save(); renderHome(); popPage(); toast(k.name + ' removed'); } }
  ] };
}

/* ---------- Greener Games ----------
   The PlayStation games in this TV's Games folder, on a ring that turns for ever, the chosen one at the front. OK opens it straight in RetroArch,
   a separate emulator app. Below it, one button connects a Bluetooth controller through Fire TV's own pairing screen, and a plus shows the code for adding games.
   The page and its menu word only appear once RetroArch is installed. Covers come from libretro's own cover library,
   matched on the file's name; a game without one shows its name instead. */
let gmData = { ready:false, games:[] }, gmIdx = 0, gmOnPad = false, gmAdd = false, gmPad = '', gmT;       // gmOnPad: false (the ring), true (controller button) or 'add' (the plus)
function loadGames(){
  try { gmData = NATIVE ? (NATIVE.games ? JSON.parse(NATIVE.games()) : gmData) : (window.PREVIEW_GAMES || gmData); } catch (e) { gmData = { ready:false, games:[] }; }
  return gmData;
}
function loadPad(){
  try { gmPad = (NATIVE ? NATIVE.controller && NATIVE.controller() : window.PREVIEW_PAD) || ''; } catch (e) { gmPad = ''; }
}
const gmTitle = n => n.replace(/\s*[([][^)\]]*[)\]]/g, '').replace(/_/g, ' ').trim().replace(/^(.+), (The|A|An)\b/, '$2 $1') || n;
// A game's name boiled down, so "Tomb Raider II (U) [SLUS-00437]" and "Tomb Raider 2" match.
function gmKey(n){
  const num = { ii:2, iii:3, iv:4, v:5, vi:6, vii:7, viii:8, ix:9 };
  return n.replace(/[([][^)\]]*[)\]]/g, ' ').toLowerCase().normalize('NFD').replace(/[\u0300-\u036f']/g, '').replace(/&/g, ' and ')
    .split(/[^a-z0-9]+/).filter(w => w && w !== 'the').map(w => num[w] || w).join('');
}
let gmBest;       // name boiled down -> cover file, from covers.js, which is only loaded with this page
function gmFind(n){
  if (!window.GM_COVERS) return '';
  if (!gmBest) {
    gmBest = {}; const all = window.GM_COVERS.split('\n');
    all.forEach(c => { gmBest[gmKey(c)] = c; });
    all.forEach(c => { const cut = c.indexOf(' - '), k = cut > 0 && gmKey(c.slice(0, cut)); if (k && !gmBest[k]) gmBest[k] = c; });       // without its subtitle
  }
  return gmBest[gmKey(n)] || '';
}
// Tried in turn: this exact version of the game, the same game's usual cover, then the library's own site, which is sometimes down.
const GM_ART = ['https://raw.githubusercontent.com/libretro-thumbnails/Sony_-_PlayStation/master/Named_Boxarts/', 'https://thumbnails.libretro.com/Sony%20-%20PlayStation/Named_Boxarts/'];
const gmFile = n => encodeURIComponent(n.replace(/[&*/:`<>?\\|"]/g, '_')) + '.png';
const gmCovers = n => { const b = gmFind(n); return [GM_ART[0] + gmFile(n)].concat(b && b !== n ? [GM_ART[0] + gmFile(b)] : [], GM_ART[1] + gmFile(n)); };
function drawGames(){
  $('gmIn').innerHTML = gmData.games.map(g => '<div class="gmc"><i></i><b>' + esc(gmTitle(g.name)) + '</b><img alt=""></div>').join('');
  gmData.games.forEach((g, i) => {
    const img = $('gmIn').children[i].lastChild, from = gmCovers(g.name); let at = 0;
    img.onload = () => { img.classList.add('on'); if (i === gmIdx) paintGames(); };
    img.onerror = () => { if (++at < from.length) img.src = from[at]; else img.remove(); };
    img.src = from[0];
  });
  gmTurn = gmPos = gmIdx; placeGames();
}
function openGames(){
  gmAdd = false;
  loadGames(); loadPad(); layer = 'games'; gmIdx = clamp(gmIdx, 0, Math.max(0, gmData.games.length - 1)); gmOnPad = !gmData.games.length;
  $('games').classList.remove('hidden'); pushNav(); drawGames(); paintGames();
  if (!window.GM_COVERS) { const s = document.createElement('script'); s.src = 'covers.js'; s.onload = () => { if (layer === 'games') { drawGames(); paintGames(); } }; document.head.appendChild(s); }
  clearInterval(gmT); gmT = setInterval(checkGames, 2500);
}
function closeGames(){ clearInterval(gmT); if (NATIVE && NATIVE.dropStop && layer === 'games') NATIVE.dropStop(); $('games').classList.add('hidden'); if (layer === 'games') { layer = 'home'; focusHome(); } }
function closeAdd(){ gmAdd = false; paintGames(); }
// While the page is open: a controller connecting, or a game arriving from the PC, shows by itself.
function checkGames(){
  if (layer !== 'games') return;
  const names = () => gmData.games.map(g => g.file).join('|'), was = names(), had = gmData.games.map(g => g.name), on = (gmData.games[gmIdx] || {}).file, pad = gmPad;
  loadGames(); loadPad(); paintFree();
  if (names() !== was) { gmIdx = Math.max(0, gmData.games.findIndex(g => g.file === on)); if (!gmData.games.length) { gmOnPad = true; gmAdd = false; } else if (!was) gmOnPad = false; drawGames();
    const g = gmAdd && gmData.games.find(g => !had.includes(g.name)); if (g) toast(gmTitle(g.name) + ' is ready to play'); }
  else if (pad === gmPad) return;
  paintGames();
}
// Bottom right: the room left on this Fire TV, counted the way its own settings count it.
function paintFree(){
  const f = gmData.free;
  $('gmFree').textContent = f == null ? '' : (f < 1e9 ? Math.round(f / 1e6) + ' MB' : (f / 1e9).toFixed(1) + ' GB') + ' free';
}
function paintGames(){
  paintFree();
  const c = $('gmIn').children, g = gmData.games[gmIdx];
  for (let i = 0; i < c.length; i++) { c[i].classList.toggle('sel', i === gmIdx); c[i].classList.toggle('focus', i === gmIdx && !gmOnPad); }
  $('gmName').textContent = gmAdd ? 'Add games' : g ? gmTitle(g.name) : 'Add your first game';
  $('games').classList.toggle('none', !g || gmAdd); $('games').classList.toggle('add', gmAdd); if (!g || gmAdd) paintDrop();
  const art = c[gmIdx] && c[gmIdx].querySelector('img.on');
  $('gmBg').style.opacity = art && !gmAdd ? 1 : 0;
  if (art) $('gmBg').style.backgroundImage = 'url("' + art.src + '")';
  $('gmPad').classList.toggle('focus', gmOnPad === true); $('gmPlus').classList.toggle('focus', gmOnPad === 'add'); $('gmPad').classList.toggle('on', !!gmPad);
  $('gmPadT').textContent = gmPad || 'Connect a controller';
  $('gmHint').textContent = gmAdd ? 'Press Back when you\u2019re done.' : !gmOnPad ? '' : gmOnPad === 'add' ? 'Add games from your phone or computer' : gmPad ? 'Connected. Press OK to add another.' : 'Hold the pairing button on your controller until its light flashes, then press OK.';
}
// The ring. gmTurn counts steps without ever wrapping, so it always turns the short way; gmPos follows it.
let gmTurn = 0, gmPos = 0, gmRaf = 0, gmLast = 0;
function placeGames(){
  const c = $('gmIn').children, n = c.length, bend = n > 9 ? Math.log(1 - 38 / 180) / Math.log(1 - 2 / n) : 1;       // many games: keep room beside the front one
  for (let i = 0; i < n; i++) {
    let d = (((i - gmPos) % n) + n) % n; if (d > n / 2) d -= n;
    const a = Math.PI * (1 - Math.pow(Math.max(0, 1 - Math.abs(d) / (n / 2)), bend)) * Math.sign(d), back = (1 - Math.cos(a)) / 2, el = c[i];
    el.style.transform = 'translate3d(' + (Math.sin(a) * 38).toFixed(2) + 'vw,' + (-back * 10.5).toFixed(2) + 'vw,0) scale(' + (1 / (1 + 1.3 * back)).toFixed(3) + ') perspective(70vw) rotateY(' + (-Math.sin(a) * 32).toFixed(1) + 'deg)';
    el.style.zIndex = Math.round(100 - back * 99);
    el.firstChild.style.opacity = (Math.min(.82, back * 1.5)).toFixed(2);
  }
}
function turnGames(now){
  const dt = Math.min(50, now - gmLast || 16); gmLast = now;
  gmPos += (gmTurn - gmPos) * (1 - Math.exp(-dt / 95));
  if (Math.abs(gmTurn - gmPos) < .002) { gmPos = gmTurn; gmRaf = 0; } else gmRaf = requestAnimationFrame(turnGames);
  placeGames();
}
function turnBy(step){
  const n = gmData.games.length; if (n < 2) return;
  gmTurn += step; gmIdx = ((gmTurn % n) + n) % n;
  if (!gmRaf) { gmLast = 0; gmRaf = requestAnimationFrame(turnGames); }
}
// No games, or the plus: a code to scan, for the page this Fire TV serves to phones and computers on the same Wi-Fi (GameDrop.java).
function paintDrop(){
  let url = ''; try { url = (NATIVE ? NATIVE.dropStart && NATIVE.dropStart() : window.PREVIEW_DROP) || ''; } catch (e) {}
  if ($('gmQr').dataset.url === url) return; $('gmQr').dataset.url = url;
  $('gmQr').innerHTML = url ? '<svg viewBox="-3 -3 35 35"><path d="' + qrPath(url) + '"/></svg>' : '';
  $('gmQrT').innerHTML = url ? 'Scan with your phone, or on a computer go to <b>' + esc(url.replace('http://', '')) + '</b>' : 'Connect this Fire TV to your Wi\u2011Fi to add games.';
}
function gamesKey(dir, ok){
  const n = gmData.games.length;
  if (gmAdd) { if (ok) closeAdd(); return; }
  if (ok) { if (gmOnPad === 'add') { gmAdd = true; paintGames(); } else if (gmOnPad) pairPad(); else if (n) playGame(gmData.games[gmIdx]); return; }
  if (dir === 'down') gmOnPad = gmOnPad || true;
  else if (dir === 'up') { if (n) gmOnPad = false; }
  else if (gmOnPad) { if (dir === 'right') { if (n) gmOnPad = 'add'; } else if (gmOnPad === 'add') gmOnPad = true; else return openMenu(); }
  else turnBy(dir === 'left' ? -1 : 1);
  paintGames();
}
function pairPad(){ if (!NATIVE || !NATIVE.pairController || !NATIVE.pairController()) toast('Open Fire TV\u2019s Settings, then Controllers & Bluetooth Devices'); }
function playGame(g){ radioOff(); if (!NATIVE || !NATIVE.playGame(g.file)) toast('That game won\u2019t open'); }

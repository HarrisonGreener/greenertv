/* ---------- Greener Games ----------
   A page of the PlayStation games in this TV's Games folder. OK opens one straight in RetroArch, a separate emulator app.
   The page and its menu word only appear once RetroArch is installed. Covers come from libretro's own cover library,
   matched on the file's name; a game without one shows its name instead. */
const GM_COLS = 6;
let gmData = { ready:false, games:[] }, gmIdx = 0;
function loadGames(){
  try { gmData = NATIVE ? (NATIVE.games ? JSON.parse(NATIVE.games()) : gmData) : (window.PREVIEW_GAMES || gmData); } catch (e) { gmData = { ready:false, games:[] }; }
  return gmData;
}
const gmTitle = n => n.replace(/\s*[([][^)\]]*[)\]]/g, '').replace(/_/g, ' ').trim() || n;
const gmCover = n => 'https://thumbnails.libretro.com/Sony%20-%20PlayStation/Named_Boxarts/' + encodeURIComponent(n.replace(/[&*/:`<>?\\|"]/g, '_')) + '.png';
function openGames(){
  loadGames(); layer = 'games'; gmIdx = clamp(gmIdx, 0, Math.max(0, gmData.games.length - 1)); $('games').classList.remove('hidden'); pushNav();
  $('gmIn').innerHTML = gmData.games.map(g => '<div class="gmc"><b>' + esc(gmTitle(g.name)) + '</b><img src="' + esc(gmCover(g.name)) + '" alt="" onerror="this.remove()"></div>').join('');
  $('gmNone').classList.toggle('hidden', !!gmData.games.length);
  paintGames();
}
function closeGames(){ $('games').classList.add('hidden'); if (layer === 'games') { layer = 'home'; focusHome(); } }
function paintGames(){
  const c = $('gmIn').children, el = c[gmIdx], room = $('gmView').clientHeight;
  for (let i = 0; i < c.length; i++) c[i].classList.toggle('focus', i === gmIdx);
  $('gmName').textContent = el ? gmTitle(gmData.games[gmIdx].name) : '';
  if (el) $('gmIn').style.transform = 'translateY(' + -Math.max(0, Math.min(el.offsetTop - room * .25, $('gmIn').scrollHeight - room)) + 'px)';
}
function gamesKey(dir, ok){
  const n = gmData.games.length;
  if (ok) { if (n) playGame(gmData.games[gmIdx]); return; }
  if (dir === 'left') { if (!n || gmIdx % GM_COLS === 0) return openMenu(); gmIdx--; }
  else if (dir === 'right') { if (gmIdx % GM_COLS < GM_COLS - 1 && gmIdx < n - 1) gmIdx++; }
  else if (dir === 'up') { if (gmIdx >= GM_COLS) gmIdx -= GM_COLS; }
  else if (gmIdx + GM_COLS < n) gmIdx += GM_COLS;
  else if (n && Math.floor(gmIdx / GM_COLS) < Math.floor((n - 1) / GM_COLS)) gmIdx = n - 1;
  paintGames();
}
function playGame(g){ radioOff(); if (!NATIVE || !NATIVE.playGame(g.file)) toast('That game won\u2019t open'); }

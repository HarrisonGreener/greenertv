'use strict';
/* The Home album: photos sent from a phone (PhoneServer.java) and kept only on this Fire TV. They take turns as Home's
   background, a new one each hour, and one photo or a slideshow can fill the screen. */
let alb = { dir:'', list:[] }, albNew = '', albNewAt = 0, albAt = 0, albT = 0, albPlay = false, albSure = 0;
const albHour = () => Math.floor(Date.now() / 36e5), albSrc = id => alb.dir + id + '.jpg';
const backs = () => alb.list.length || P.back === 'mine' ? BACKS.concat([['mine', 'Your photos']]) : BACKS;
function tellAlbum(){ if (NATIVE && NATIVE.photosHome) NATIVE.photosHome(P.back === 'mine'); }
function albumHome(on){
  if (on === (P.back === 'mine')) return;
  if (on) { P.backWas = P.back; P.back = 'mine'; } else P.back = P.backWas && P.backWas !== 'mine' ? P.backWas : 'photo';
  save(); loadBack(); paintPhoto();
}
/* A photo that has just arrived shows straight away; after that they go in turn. */
function albumBack(){
  const l = alb.list, id = albNew && albNewAt === albHour() && l.indexOf(albNew) >= 0 ? albNew : l[albHour() % (l.length || 1)];
  back = id ? { key:'', kind:'mine', src:albSrc(id) } : null; paintPhoto();
}
function readAlbum(){
  let a = {}; try { a = JSON.parse(NATIVE && NATIVE.photos ? NATIVE.photos() : window.PREVIEW_PHOTOS || '{}'); } catch (e) {}
  alb = { dir:a.dir || '', list:a.list || [] }; return a;
}
window.auroraPhotos = started => {
  const had = alb.list, a = started || readAlbum();
  if (!started && alb.list.length && alb.list[0] !== had[0] && had.indexOf(alb.list[0]) < 0) { albNew = alb.list[0]; albNewAt = albHour(); }
  if (a.home) albumHome(a.home === '1');
  else if (!P.albumOnce && alb.list.length) { P.albumOnce = true; save(); albumHome(true); }      // the first photos ever sent go on Home
  if (P.back === 'mine' && !alb.list.length && alb.dir) { P.albumOnce = false; albumHome(false); }      // no photos left: back to the background they had before
  if (P.back === 'mine') albumBack();
  if (layer === 'album') { if (!alb.list.length) closeAlbum(); else albAt = clamp(albAt, 0, alb.list.length - 1); }
  if (layer === 'settings') renderSettings();
  if (a.show && alb.list.length) openAlbum(a.show);
};
function openAlbum(id){
  if (gOn) stopGallery(true);
  if (layer !== 'album') { auroraHome(); layer = 'album'; $('album').classList.remove('hidden'); pushNav(); }
  albAt = Math.max(0, alb.list.indexOf(id)); albPlay = id === 'all'; paintAlbum();
  clearInterval(albT); albT = setInterval(() => { if (document.hidden) return; lastInput = Date.now(); if (albPlay && alb.list.length > 1) { albAt = (albAt + 1) % alb.list.length; paintAlbum(); } }, 8000);
}
function paintAlbum(){
  const src = albSrc(alb.list[albAt]), i = new Image();
  i.onload = () => {
    if (layer !== 'album' || src !== albSrc(alb.list[albAt])) return;
    const [a, b] = $('album').children, to = a.classList.contains('on') ? b : a, from = to === a ? b : a;
    to.style.backgroundImage = 'url("' + src + '")'; to.classList.add('on'); from.classList.remove('on');
  };
  i.src = src;
}
function albumKey(dir, ok){
  lastInput = Date.now(); const n = alb.list.length;
  if (dir === 'left' || dir === 'right') { albPlay = false; albAt = (albAt + (dir === 'left' ? -1 : 1) + n) % n; paintAlbum(); }
  else if (ok) albPlay = !albPlay;
}
function closeAlbum(){
  clearInterval(albT); if ($('album').classList.contains('hidden')) return;
  $('album').classList.add('hidden'); for (const e of $('album').children) { e.classList.remove('on'); e.style.backgroundImage = ''; }
  if (layer === 'album') { layer = 'home'; renderHome(); }      // otherwise Home is closing everything
}
/* In Settings, under Add Your Phone. */
function albumRows(){
  if (!alb.list.length) return [];
  const sure = Date.now() - albSure < 8000;
  return [{ kind:'header', label:'Your photos' }, { kind:'action', label:'Play Slideshow', value:alb.list.length + (alb.list.length === 1 ? ' photo' : ' photos'), run:() => openAlbum('all') },
    { kind:'toggle', label:'Show on Home', get:() => P.back === 'mine', set:albumHome },
    { kind:'action', label:sure ? 'Press OK Again to Remove Them' : 'Remove All Photos', value:'From this TV only', danger:true, run:() => {
      if (!sure) { albSure = Date.now(); return renderSettings(); }
      albSure = 0; if (NATIVE && NATIVE.photosClear) NATIVE.photosClear(); else window.PREVIEW_PHOTOS = '{"dir":"x"}'; auroraPhotos(); toast('Photos removed');
    } }];
}
{ const a = readAlbum(); addEventListener('DOMContentLoaded', () => auroraPhotos(a)); }

/* ---------- a code in the corner of the typing page, until a phone is connected ----------
   Turning the phone remote off in Settings hides it. */
let kpT = 0;
function kbPhone(){ clearInterval(kpT); if (kb) kpT = setInterval(paintKbPhone, 1000); paintKbPhone(); }
function typingUrl(){
  if (P.phoneOff) return '';
  if (!NATIVE) return window.PREVIEW_PHONE || '';
  try { if (NATIVE.phoneAddress() === 'off') NATIVE.phoneTurn(true); return NATIVE.phoneAddress(); } catch (e) { return ''; }
}
function paintKbPhone(){
  const url = kb ? typingUrl() : '', n = NATIVE ? (NATIVE.phoneCount ? NATIVE.phoneCount() : 0) : window.PREVIEW_PHONES || 0;
  const e = $('kPh'); e.classList.toggle('hidden', !url || n > 0);
  if (url && e.dataset.url !== url) { e.dataset.url = url; e.querySelector('i').innerHTML = '<svg viewBox="-3 -3 35 35"><path d="' + qrPath(url) + '"/></svg>'; }
}

/* ---------- AirPlay ----------
   An iPhone's screen on the TV needs a separate app. This only takes you to one. */
const airApp = () => installed.find(a => /airscreen/i.test(a.label + a.pkg));
function airPage(){
  return { title:'AirPlay', icon:'firetv', desc:'Show your iPhone\u2019s screen on the TV. It needs an app from the Amazon Appstore. Netflix and similar apps show a black picture this way, so open those on the TV.', items:() => {
    const a = airApp();
    return [a ? { kind:'action', label:'Open ' + a.label, run:() => NATIVE.launch(a.pkg) } : { kind:'action', label:'Get AirScreen', value:'In the Appstore', run:() => { if (NATIVE && NATIVE.store) NATIVE.store('com.ionitech.airscreen'); } },
      { kind:'note', label:'AirScreen is made by another company. Its free version has adverts and a daily time limit.' },
      { kind:'note', label:'Once it\u2019s open, go to Control Centre on your iPhone, tap Screen Mirroring and choose this Fire TV.' },
      { kind:'note', label:'Just sending photos? Use Add Your Phone instead. It has no adverts and no time limit.' }];
  } };
}

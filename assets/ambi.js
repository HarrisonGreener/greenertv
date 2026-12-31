/* Ambiance: runs inside the YouTube player. Shows only the picture: no title, logo, controls or spinner.
   Keeps it playing, goes back to the start of the scene before the video runs out, and says when the picture is moving. */
(function () {
  if (!/(^|\.)youtube(-nocookie)?\.com$/.test(location.hostname) || window.__greenerAmbi) return;
  window.__greenerAmbi = 1;
  var from = +(new URLSearchParams(location.search).get('start') || 0), quiet = /[?&]mute=1/.test(location.search), shown = false;
  var css = 'html,body{background:#000!important;cursor:none!important}' +
    'body *{visibility:hidden!important}video{visibility:visible!important;opacity:1!important}' +       // everything but the picture
    '.html5-video-player{background:#000!important}';
  function style() {
    if (document.getElementById('greenerAmbi') || !document.documentElement) return;
    var s = document.createElement('style'); s.id = 'greenerAmbi'; s.textContent = css; document.documentElement.appendChild(s);
  }
  style(); document.addEventListener('DOMContentLoaded', style);
  addEventListener('message', function (e) { if (e.data && 'greenerQuiet' in Object(e.data)) { quiet = !!e.data.greenerQuiet; tick(); } });
  function tick() {
    style();
    var v = document.querySelector('video'); if (!v) return;
    if (v.muted !== quiet) v.muted = quiet;
    if (document.querySelector('.ad-showing')) return;            // yt-tv.js jumps past it
    if (v.paused && v.readyState >= 2) { var p = v.play(); if (p && p.catch) p.catch(function () {}); }
    if (v.duration > 120 && v.duration - v.currentTime < 10) v.currentTime = from;
    if (!shown && !v.paused && v.readyState >= 3 && v.currentTime > from + .2) { shown = true; parent.postMessage({ greenerPlaying:1 }, '*'); }
  }
  setInterval(tick, 300);
})();

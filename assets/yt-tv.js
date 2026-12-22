/* YouTube's TV page (youtube.com/tv) without adverts.
   YouTube sends each video's adverts inside the video's data (adPlacements, playerAds, adSlots). This runs
   before YouTube's own code and removes them from that data as it arrives, so no advert is ever scheduled.
   If one still starts, it is skipped to its end. Runs once per page; safe to run again. */
(function () {
  if (window.__auroraYt) return;
  window.__auroraYt = 1;
  var KEYS = ['adPlacements', 'playerAds', 'adSlots', 'adBreakHeartbeatParams', 'adBreakParams'];
  function strip(o, d) {
    if (!o || typeof o !== 'object' || d > 5) return o;
    for (var i = 0; i < KEYS.length; i++) if (Object.prototype.hasOwnProperty.call(o, KEYS[i])) delete o[KEYS[i]];
    if (o.playerResponse) strip(o.playerResponse, d + 1);
    if (o.response) strip(o.response, d + 1);
    if (Array.isArray(o)) for (var j = 0; j < o.length && j < 6; j++) strip(o[j], d + 1);
    return o;
  }
  var parse = JSON.parse;
  JSON.parse = function () { var r = parse.apply(this, arguments); try { strip(r, 0); } catch (e) {} return r; };
  if (window.Response && Response.prototype.json) {
    var rj = Response.prototype.json;
    Response.prototype.json = function () { return rj.call(this).then(function (r) { try { strip(r, 0); } catch (e) {} return r; }); };
  }
  // Belt and braces: an advert that still plays is jumped to its end, and its Skip button pressed.
  setInterval(function () {
    var ad = document.querySelector('.ad-showing, .ad-interrupting, ytlr-ad-badge, [class*="ad-badge"], [class*="AdBadge"]');
    if (!ad) return;
    var v = document.querySelector('video');
    if (v && isFinite(v.duration) && v.duration > 0) v.currentTime = v.duration;
    var skip = document.querySelector('[class*="skip-ad"], [class*="SkipAd"], [class*="skip_ad"]');
    if (skip) skip.click();
  }, 700);
})();

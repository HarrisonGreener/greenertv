/* Greener TV key service (a Cloudflare Worker).
   Holds the TMDB and Gemini keys, so the app can be public and still work on every TV.
   It only answers the few questions Greener TV asks, so it's no use to anyone as a free film or AI service:
     GET  /film/<path>   film and series lookups (allow-listed, cached for 6 hours)
     POST /genie         { q, services }  -> what Genie suggests; the prompt is written here, not by the caller
   Secrets: TMDB_KEY, GEMINI_KEY. Never put them in this file. */
const FILM_PATHS = /^(discover\/(movie|tv)|(movie|tv)\/\d{1,9}(\/watch\/providers)?|search\/(movie|tv|multi))$/;
const SERVICES = ['Netflix', 'Disney+', 'Apple TV', 'Prime Video', 'BBC iPlayer', 'Channel 4', 'Channel 5', 'NOW'];
const MODELS = ['gemini-flash-lite-latest', 'gemini-3.5-flash-lite'];
const CORS = { 'Access-Control-Allow-Origin':'*', 'Access-Control-Allow-Methods':'GET, POST, OPTIONS', 'Access-Control-Allow-Headers':'Content-Type' };
const reply = (body, status = 200, extra = {}) => new Response(typeof body === 'string' ? body : JSON.stringify(body), { status, headers:{ 'Content-Type':'application/json', ...CORS, ...extra } });

export default {
  async fetch(req, env, ctx) {
    const url = new URL(req.url), who = req.headers.get('CF-Connecting-IP') || 'local';
    if (req.method === 'OPTIONS') return new Response(null, { status:204, headers:CORS });
    try {
      if (req.method === 'GET' && url.pathname === '/') return reply({ ok:true, film:!!env.TMDB_KEY, genie:!!env.GEMINI_KEY });
      if (req.method === 'GET' && url.pathname.startsWith('/film/')) return await film(url, env, ctx, who);
      if (req.method === 'POST' && url.pathname === '/genie') return await genie(req, env, who);
      return reply({ error:'Not found' }, 404);
    } catch (e) { return reply({ error:'Something went wrong' }, 502); }   // never echo the error: it could contain an address with a key in it
  }
};
const allowed = async (limiter, who) => !limiter || (await limiter.limit({ key:who })).success;

async function film(url, env, ctx, who) {
  const path = url.pathname.slice(6);
  if (!FILM_PATHS.test(path)) return reply({ error:'Not found' }, 404);
  const q = new URLSearchParams(url.search); q.delete('api_key'); q.sort();
  const cache = globalThis.caches && caches.default, key = new Request(url.origin + '/film/' + path + '?' + q);
  const hit = cache && await cache.match(key); if (hit) return hit;
  if (!await allowed(env.FILM_LIMIT, who)) return reply({ error:'Too many requests' }, 429);
  q.set('api_key', (env.TMDB_KEY || '').trim());
  const r = await fetch('https://api.themoviedb.org/3/' + path + '?' + q);
  if (!r.ok) return reply({ error:'Film lookup failed' }, r.status === 404 ? 404 : 502);
  const out = reply(await r.text(), 200, { 'Cache-Control':'public, max-age=21600' });
  if (cache) ctx.waitUntil(cache.put(key, out.clone()));
  return out;
}

async function genie(req, env, who) {
  if (!await allowed(env.GENIE_LIMIT, who)) return reply({ error:'Too many requests' }, 429);
  const raw = await req.text(); if (raw.length > 2000) return reply({ error:'Too long' }, 413);
  let b; try { b = JSON.parse(raw); } catch (e) { return reply({ error:'Bad request' }, 400); }
  const q = String((b && b.q) || '').slice(0, 300).replace(/"/g, "'").trim(); if (!q) return reply({ error:'Bad request' }, 400);
  const mine = SERVICES.filter(s => Array.isArray(b.services) && b.services.includes(s));
  const prompt = 'You are Genie, a warm, witty film, TV and music guide on a TV in the UK. The viewer has these streaming services: ' +
    (mine.join(', ') || 'none') + ', and Spotify for music. They said: "' + q + '".\n' +
    'Reply with JSON only, in this shape: {"say": "one friendly sentence, under 22 words, about your picks", "kind": "watch" or "listen", ' +
    '"type": "movie" or "tv" (the main kind they want), "genres": ["TMDB genre names that fit"], ' +
    '"picks": [{"title": "exact title", "year": 2019, "type": "movie" or "tv", "why": "reason in under 9 words"}], ' +
    '"music": [{"q": "Spotify search text", "label": "short name", "why": "under 9 words"}]}. ' +
    'For watching give 14 real titles, mostly ones likely to be streaming in the UK on their services, mixing crowd-pleasers and a few hidden gems; music stays empty. ' +
    'For listening give 8 music picks (artists, albums or playlists); picks stays empty.';
  const body = JSON.stringify({ contents:[{ role:'user', parts:[{ text:prompt }] }], generationConfig:{ responseMimeType:'application/json', temperature:0.9, maxOutputTokens:4000 } });
  for (const model of MODELS) {
    try {
      const r = await fetch('https://generativelanguage.googleapis.com/v1beta/models/' + model + ':generateContent',
        { method:'POST', headers:{ 'Content-Type':'application/json', 'x-goog-api-key':(env.GEMINI_KEY || '').trim() }, body, signal:AbortSignal.timeout(model === MODELS[0] ? 9000 : 20000) });
      if (!r.ok) continue;
      const j = await r.json(), text = (j.candidates?.[0]?.content?.parts || []).map(p => p.text || '').join('').trim().replace(/^`+(json)?/, '').replace(/`+$/, '');
      const plan = JSON.parse(text);
      if (plan && (plan.picks || plan.music)) return reply(plan);
    } catch (e) {}
  }
  return reply({ error:'Genie is busy' }, 503);
}

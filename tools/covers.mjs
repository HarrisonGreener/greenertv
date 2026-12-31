// Makes assets/covers.js: one cover file name per PS1 game, from libretro's cover library. Run: node tools/covers.mjs
// The library also holds pointers (links) to other covers, which GitHub serves as text, so only real pictures are listed.
import fs from 'node:fs';
const api = 'https://api.github.com/repos/libretro-thumbnails/Sony_-_PlayStation/git/trees/';
const get = async u => { const r = await fetch(u, { headers:{ 'User-Agent':'cover-list' } }); if (!r.ok) throw Error(r.status + ' ' + u); return r.json(); };
const dir = (await get(api + 'master')).tree.find(t => t.path === 'Named_Boxarts');
const { tree, truncated } = await get(api + dir.sha); if (truncated) throw Error('list cut short');
const names = tree.filter(t => t.mode === '100644' && t.path.endsWith('.png')).map(t => t.path.slice(0, -4));
const gmKey = new Function(fs.readFileSync(new URL('../assets/games.js', import.meta.url), 'utf8').match(/^function gmKey[\s\S]*?^}/m)[0] + ';return gmKey')();
const score = n => (/\((USA|World)/.test(n) ? 0 : /\(Europe/.test(n) ? 100 : 200) + (/demo|beta|proto|hack|bonus|sample|taikenban/i.test(n) ? 1000 : 0) + n.length / 10;
const best = {};
for (const n of names) { const k = gmKey(n); if (k && (!best[k] || score(n) < score(best[k]))) best[k] = n; }
const list = Object.values(best).sort();
fs.writeFileSync(new URL('../assets/covers.js', import.meta.url), '/* Made by tools/covers.mjs: one cover per PS1 game */\nwindow.GM_COVERS = ' + JSON.stringify(list.join('\n')) + ';\n');
console.log(names.length, 'covers,', list.length, 'games');

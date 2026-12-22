// Turns the public ad-block lists (EasyList, EasyPrivacy, uBlock filters, Peter Lowe's list)
// into the compact files Aurora's website screen uses:
//   adblock-domains.txt  blocked domains (a domain blocks its subdomains)
//   adblock-allow.txt    domains the lists say never to block (keeps sites working)
//   adblock-paths.txt    address fragments that mark an ad wherever it's hosted, e.g. /popunder.js
//   adblock-hide.txt     on-page hiding rules: "selector" for every site, "domain1,domain2##selector" for one site
// Usage: node build-adlists.js <folder with the downloaded lists> <assets folder>
const fs = require('fs'), path = require('path');
const [, , inDir, outDir] = process.argv;

const block = new Set(), allow = new Set(), paths = new Set(), hide = [], hideSeen = new Set();
const HOST = /^[a-z0-9.-]+\.[a-z0-9-]{2,}$/;
// Options that only narrow which requests are blocked; Aurora blocks them all, which is stricter but fine for ads.
const OK_OPTS = /^(third-party|3p|script|image|stylesheet|css|subdocument|frame|xmlhttprequest|xhr|media|object|ping|popup|other|font|websocket|all|important|document|doc)$/;
// Cosmetic features only uBlock understands: skip.
const EXT = /:-abp-|:has-text|:xpath|:upward|:matches-|:remove\(|:style\(|:watch-attr|:min-text-length|:others|:matches-path|:if\(|:if-not|:nth-ancestor|:contains\(|\+js\(|^\+js/;

function opts(o) { return !o || o.split(',').every(x => OK_OPTS.test(x.replace(/^~/, '')) && !/^~(third-party|3p)$/.test(x)); }

for (const f of fs.readdirSync(inDir)) {
  for (let line of fs.readFileSync(path.join(inDir, f), 'utf8').split(/\r?\n/)) {
    line = line.trim();
    if (!line || line[0] === '!' || line[0] === '[' || line[0] === '#' && !line.startsWith('##')) continue;

    // Peter Lowe's list: one domain per line.
    if (HOST.test(line)) { block.add(line.toLowerCase()); continue; }

    // Cosmetic: "##sel" or "a.com,b.com##sel" (skip exceptions #@#, and #?# #$# extended forms).
    const ci = line.indexOf('##');
    if (ci >= 0 && line.indexOf('#@#') < 0) {
      const doms = line.slice(0, ci), sel = line.slice(ci + 2);
      if (!sel || EXT.test(sel) || /#[?$@]#/.test(line) || sel.length > 300) continue;
      if (doms && doms.split(',').some(d => d.startsWith('~') || !HOST.test(d.replace(/\.\*$/, '.com')))) continue;
      const rule = doms ? doms + '##' + sel : sel;
      if (!hideSeen.has(rule)) { hideSeen.add(rule); hide.push(rule); }
      continue;
    }
    if (line.includes('#@#') || line.includes('#?#') || line.includes('#$#')) continue;

    // Network rules.
    const isAllow = line.startsWith('@@');
    if (isAllow) line = line.slice(2);
    const di = line.lastIndexOf('$');
    const body = di > 0 ? line.slice(0, di) : line, o = di > 0 ? line.slice(di + 1) : '';
    if (/domain=|from=|to=|redirect|removeparam|csp=|header=|permissions=|denyallow|method=|rewrite|replace=/.test(o)) continue;

    let m = /^\|\|([a-z0-9.-]+)\^?\|?$/i.exec(body);
    if (m && HOST.test(m[1].toLowerCase())) {
      if (isAllow) allow.add(m[1].toLowerCase());
      else if (opts(o)) block.add(m[1].toLowerCase());
      continue;
    }
    // Address fragments like "/adserver/" or "-popunder.js": plain text, no wildcards in the middle, long enough to be safe.
    if (!isAllow && opts(o) && /^[\/_.-]/.test(body)) {
      const frag = body.replace(/\^$/, '').replace(/\*$/, '');
      if (frag.length >= 7 && /^[a-z0-9\/_.=?&-]+$/i.test(frag) && !/\*/.test(frag)) paths.add(frag.toLowerCase());
    }
  }
}
for (const a of allow) block.delete(a);

const head = '! Built ' + new Date().toISOString().slice(0, 10) + ' from EasyList, EasyPrivacy, uBlock filters and Peter Lowe\'s list.\n';
fs.writeFileSync(path.join(outDir, 'adblock-domains.txt'), head + [...block].sort().join('\n') + '\n');
fs.writeFileSync(path.join(outDir, 'adblock-allow.txt'), head + [...allow].sort().join('\n') + '\n');
fs.writeFileSync(path.join(outDir, 'adblock-paths.txt'), head + [...paths].sort().join('\n') + '\n');
fs.writeFileSync(path.join(outDir, 'adblock-hide.txt'), head + hide.join('\n') + '\n');
console.log(JSON.stringify({ domains: block.size, allow: allow.size, paths: paths.size, hideGeneric: hide.filter(h => !h.includes('##')).length, hideSiteSpecific: hide.filter(h => h.includes('##')).length }));

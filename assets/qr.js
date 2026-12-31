/* A QR code for a short web address (up to 53 characters), as an SVG path: version 3, error correction L, mask 0. */
function qrPath(text){
  const N = 29, data = new TextEncoder().encode(text), bits = []; if (data.length > 53) return '';
  const put = (v, n) => { while (n--) bits.push(v >> n & 1); };
  put(4, 4); put(data.length, 8); data.forEach(b => put(b, 8)); put(0, Math.min(4, 440 - bits.length)); while (bits.length % 8) bits.push(0);
  const cw = []; for (let i = 0; i < bits.length; i += 8) cw.push(parseInt(bits.slice(i, i + 8).join(''), 2));
  for (let p = 0; cw.length < 55; p ^= 1) cw.push(p ? 17 : 236);
  const mul = (a, b) => { let r = 0; for (; b; b >>= 1) { if (b & 1) r ^= a; a = a << 1 ^ (a & 128 ? 285 : 0); } return r; };
  let gen = [1], root = 1;                                              // 15 check bytes
  for (let i = 0; i < 15; i++) { const g = gen.concat(0); gen.forEach((c, j) => { g[j + 1] ^= mul(c, root); }); gen = g; root = mul(root, 2); }
  const rem = cw.concat(Array(15).fill(0));
  for (let i = 0; i < 55; i++) { const c = rem[i]; if (c) gen.forEach((g, j) => { rem[i + j] ^= mul(g, c); }); }
  const all = cw.concat(rem.slice(55)).flatMap(b => [7, 6, 5, 4, 3, 2, 1, 0].map(i => b >> i & 1));
  const m = Array.from({ length:N }, () => Array(N).fill(null)), set = (r, c, v) => { if (r >= 0 && c >= 0 && r < N && c < N) m[r][c] = v ? 1 : 0; };
  for (const [r, c] of [[0, 0], [0, N - 7], [N - 7, 0]]) for (let i = -1; i < 8; i++) for (let j = -1; j < 8; j++)
    set(r + i, c + j, i >= 0 && j >= 0 && i < 7 && j < 7 && (i % 6 === 0 || j % 6 === 0 || (i > 1 && i < 5 && j > 1 && j < 5)));
  for (let i = -2; i < 3; i++) for (let j = -2; j < 3; j++) set(22 + i, 22 + j, Math.max(Math.abs(i), Math.abs(j)) !== 1);
  for (let i = 8; i < N - 8; i++) { set(6, i, i % 2 === 0); set(i, 6, i % 2 === 0); }
  const f = '111011111000100';                                         // "L, mask 0"
  for (let i = 0; i < 15; i++) {
    const v = +f[i];
    if (i < 6) set(8, i, v); else if (i < 8) set(8, i + 1, v); else if (i === 8) set(7, 8, v); else set(14 - i, 8, v);
    if (i < 7) set(N - 1 - i, 8, v); else set(8, N - 15 + i, v);
  }
  set(N - 8, 8, 1);
  let k = 0, up = true;
  for (let c = N - 1; c > 0; c -= 2, up = !up) { if (c === 6) c--; for (let i = 0; i < N; i++) { const r = up ? N - 1 - i : i; for (const x of [c, c - 1]) if (m[r][x] === null) m[r][x] = (all[k++] || 0) ^ ((r + x) % 2 === 0 ? 1 : 0); } }
  return m.map((row, r) => row.map((v, c) => v ? 'M' + c + ' ' + r + 'h1v1h-1z' : '').join('')).join('');
}

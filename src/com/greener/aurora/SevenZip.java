package com.greener.aurora;

import java.io.*;
import java.util.*;
import java.util.zip.CRC32;

/**
 * Unpacks .7z files (many game downloads are one, often with .zip on the end of the name). Reads the usual kinds, LZMA,
 * LZMA2 and stored, and checks every file it writes against the checksum in the archive.
 */
final class SevenZip {
    interface Want { boolean file(String name); }
    interface Progress { void at(double part); }

    private static final class Folder { int id; byte[] props = new byte[0]; long pack, packed, size; int count = 1; long[] sizes; Long crc; Long[] crcs; }

    private final RandomAccessFile f;
    private byte[] h; private int p;
    private List<Folder> folders = new ArrayList<>();
    private final List<String> names = new ArrayList<>();
    private boolean[] empty;

    static void unpack(File archive, File dir, Want want, Progress on) throws IOException {
        RandomAccessFile f = new RandomAccessFile(archive, "r");
        try { new SevenZip(f).run(dir, want, on); }
        catch (IndexOutOfBoundsException | NegativeArraySizeException e) { throw new IOException("damaged"); }
        finally { f.close(); }
    }

    private SevenZip(RandomAccessFile f) { this.f = f; }

    private void run(File dir, Want want, final Progress on) throws IOException {
        h = new byte[32]; f.readFully(h);
        p = 12;
        long at = le(8), size = le(8);
        if (size <= 0 || size > 1 << 24) throw new IOException("header");
        h = new byte[(int) size]; f.seek(32 + at); f.readFully(h); p = 0;
        while (h[p] == 0x17) {       // the list of files is packed too
            p++; streams();
            Folder d = folders.get(0);
            if (d.size > 1 << 26) throw new IOException("header");
            final ByteArrayOutputStream o = new ByteArrayOutputStream();
            decode(d, o);
            h = o.toByteArray(); p = 0; folders = new ArrayList<>();
        }
        if (h[p++] != 1) throw new IOException("header");
        for (int t; (t = h[p++]) != 0; ) {
            if (t == 4) streams(); else if (t == 5) files(); else throw new IOException("header");
        }
        long total = 1, before = 0;
        for (Folder d : folders) total += d.size;
        int n = 0;
        for (Folder d : folders) {
            List<String> mine = new ArrayList<>(); boolean any = false;
            for (int i = 0; i < d.count; i++) {
                while (n < names.size() && empty != null && empty[n]) n++;
                String name = names.get(n++).replaceAll(".*[/\\\\]", "");
                boolean w = !name.startsWith(".") && want.file(name);
                any |= w; mine.add(w ? name : null);
            }
            if (any) {
                final double from = before, all = total;
                Split s = new Split(d, mine, dir) { @Override void at(long done) { if (on != null) on.at((from + done) / all); } };
                try { decode(d, s); s.finish(); } finally { s.close(); }
            }
            before += d.size;
        }
    }

    /** One long stream cut into its files. */
    private abstract static class Split extends OutputStream {
        private final Folder d; private final List<String> names; private final File dir;
        private int i = -1; private long left, done, said; private OutputStream out; private final CRC32 crc = new CRC32();
        Split(Folder d, List<String> names, File dir) { this.d = d; this.names = names; this.dir = dir; }
        abstract void at(long done);
        private void next() throws IOException {
            check();
            if (++i >= d.count) throw new IOException("too long");
            left = d.sizes[i]; crc.reset();
            if (names.get(i) != null) out = new FileOutputStream(new File(dir, names.get(i)));
        }
        private void check() throws IOException {
            if (i < 0 || i >= d.count) return;
            close();
            if (left > 0 || names.get(i) != null && d.crcs[i] != null && d.crcs[i] != crc.getValue()) throw new IOException("damaged");
        }
        @Override public void write(int b) throws IOException { write(new byte[] { (byte) b }, 0, 1); }
        @Override public void write(byte[] b, int off, int n) throws IOException {
            while (n > 0) {
                while (left == 0) next();
                int k = (int) Math.min(n, left);
                if (out != null) { out.write(b, off, k); crc.update(b, off, k); }
                off += k; n -= k; left -= k; done += k;
            }
            if (done - said > 1 << 24) { said = done; at(done); }
        }
        void finish() throws IOException { check(); }
        @Override public void close() throws IOException { if (out != null) { OutputStream o = out; out = null; o.close(); } }
    }

    // ---- the archive's own list ----
    private long le(int n) { long v = 0; for (int i = 0; i < n; i++) v |= (h[p++] & 0xffL) << 8 * i; return v; }
    private long num() {
        int b = h[p++] & 0xff, mask = 0x80; long v = 0;
        for (int i = 0; i < 8; i++, mask >>= 1) {
            if ((b & mask) == 0) return v | (long) (b & mask - 1) << 8 * i;
            v |= (h[p++] & 0xffL) << 8 * i;
        }
        return v;
    }
    private int count() throws IOException { long n = num(); if (n < 0 || n > 100000) throw new IOException("header"); return (int) n; }
    private boolean[] bits(int n) { boolean[] r = new boolean[n]; int b = 0; for (int i = 0; i < n; i++) { if (i % 8 == 0) b = h[p++]; r[i] = (b >> 7 - i % 8 & 1) != 0; } return r; }
    private Long[] digests(int n) {
        boolean[] has = null; if (h[p++] == 0) has = bits(n);
        Long[] r = new Long[n]; for (int i = 0; i < n; i++) if (has == null || has[i]) r[i] = le(4);
        return r;
    }

    private void streams() throws IOException {
        long pos = 32; long[] packs = new long[0];
        for (int t; (t = h[p++]) != 0; ) {
            if (t == 6) {
                pos += num(); packs = new long[count()];
                for (int k; (k = h[p++]) != 0; ) { if (k == 9) for (int i = 0; i < packs.length; i++) packs[i] = num(); else if (k == 10) digests(packs.length); else throw new IOException("header"); }
            } else if (t == 7) {
                if (h[p++] != 11) throw new IOException("header");
                int n = count(); if (h[p++] != 0) throw new IOException("header");
                for (int i = 0; i < n; i++) {
                    Folder d = new Folder();
                    if (num() != 1) throw new IOException("kind");       // more than one step: not used for discs
                    int flag = h[p++];
                    for (int k = 0; k < (flag & 15); k++) d.id = d.id << 8 | h[p++] & 0xff;
                    if ((flag & 0x10) != 0) throw new IOException("kind");
                    if ((flag & 0x20) != 0) { int k = count(); d.props = Arrays.copyOfRange(h, p, p + k); p += k; }
                    if (i >= packs.length) throw new IOException("header");
                    d.pack = pos; d.packed = packs[i]; pos += packs[i];
                    folders.add(d);
                }
                if (h[p++] != 12) throw new IOException("header");
                for (Folder d : folders) { d.size = num(); d.sizes = new long[] { d.size }; d.crcs = new Long[1]; }
                for (int k; (k = h[p++]) != 0; ) { if (k != 10) throw new IOException("header"); Long[] c = digests(n); for (int i = 0; i < n; i++) folders.get(i).crcs[0] = folders.get(i).crc = c[i]; }
            } else if (t == 8) {
                int k = h[p++];
                if (k == 13) { for (Folder d : folders) d.count = count(); k = h[p++]; }
                for (Folder d : folders) {
                    d.sizes = new long[d.count]; d.crcs = new Long[d.count]; long left = d.size;
                    for (int i = 0; i < d.count; i++) { d.sizes[i] = i < d.count - 1 && k == 9 ? num() : left; left -= d.sizes[i]; if (left < 0) throw new IOException("header"); }
                    if (d.count == 1) d.crcs[0] = d.crc;
                }
                if (k == 9) k = h[p++];
                for (; k != 0; k = h[p++]) {
                    if (k != 10) throw new IOException("header");
                    int n = 0; for (Folder d : folders) if (d.count != 1 || d.crc == null) n += d.count;
                    Long[] c = digests(n); n = 0;
                    for (Folder d : folders) if (d.count != 1 || d.crc == null) for (int i = 0; i < d.count; i++) d.crcs[i] = c[n++];
                }
            } else throw new IOException("header");
        }
    }

    private void files() throws IOException {
        int n = count();
        for (int t; (t = h[p++]) != 0; ) {
            long size = num(); int end = p + (int) size;
            if (t == 14) empty = bits(n);
            else if (t == 17) {
                if (h[p++] != 0) throw new IOException("header");
                StringBuilder s = new StringBuilder();
                while (names.size() < n) { char c = (char) le(2); if (c == 0) { names.add(s.toString()); s.setLength(0); } else s.append(c); }
            }
            p = end;
        }
        if (names.size() != n) throw new IOException("header");
    }

    // ---- unpacking ----
    private void decode(Folder d, OutputStream out) throws IOException {
        f.seek(d.pack); inLeft = d.packed; ip = il = 0; o = out; made = 0; w = null;
        if (d.id == 0) {
            for (long n = d.size; n > 0; ) { if (ip == il) more(); int k = (int) Math.min(n, il - ip); out.write(in, ip, k); ip += k; n -= k; }
            return;
        }
        long dict;
        if (d.id == 0x030101 && d.props.length >= 5) { dict = 0; for (int i = 4; i > 0; i--) dict = dict << 8 | d.props[i] & 0xff; }
        else if (d.id == 0x21 && d.props.length == 1 && d.props[0] <= 40) dict = d.props[0] == 40 ? 0xffffffffL : (2L | d.props[0] & 1) << d.props[0] / 2 + 11;
        else throw new IOException("kind");
        w = new byte[(int) Math.min(1 << 30, Math.max(4096, Math.min(dict, d.size)))];
        wp = wf = 0; seen = 0;
        if (d.id == 0x030101) { props(d.props[0] & 0xff); reset(); start(); lzma(d.size); }
        else for (int c; (c = one()) != 0; ) {
            if (c < 0x80) {
                if (c > 2) throw new IOException("damaged");
                if (c == 1) seen = 0;
                for (int n = (one() << 8 | one()) + 1; n > 0; ) {
                    if (ip == il) more();
                    int k = Math.min(n, Math.min(il - ip, w.length - wp));
                    System.arraycopy(in, ip, w, wp, k); ip += k; n -= k; wp += k; seen += k; made += k;
                    if (wp == w.length) flush();
                }
            } else {
                int n = ((c & 31) << 16 | one() << 8 | one()) + 1; one(); one();
                int mode = c >> 5 & 3;
                if (mode == 3) seen = 0;
                if (mode >= 2) props(one());
                if (mode >= 1) reset();
                if (probs == null) throw new IOException("damaged");
                start(); lzma(n);
                if (wp - wf > 1 << 22) flush();       // so the page can show it moving
            }
        }
        flush();
        if (made != d.size) throw new IOException("damaged");
        w = null; probs = null;
    }

    private final byte[] in = new byte[1 << 18]; private int ip, il; private long inLeft;
    private OutputStream o; private byte[] w; private int wp, wf; private long seen, made;
    private void more() throws IOException { int n = inLeft <= 0 ? -1 : f.read(in, 0, (int) Math.min(in.length, inLeft)); if (n <= 0) throw new EOFException(); inLeft -= n; ip = 0; il = n; }
    private int one() throws IOException { if (ip == il) more(); return in[ip++] & 0xff; }
    private void flush() throws IOException { o.write(w, wf, wp - wf); if (wp == w.length) wp = 0; wf = wp; }

    private static final int REP = 192, G0 = 204, G1 = 216, G2 = 228, LONG = 240, SLOT = 432, SPEC = 688, ALIGN = 816, LEN = 832, RLEN = 1346, LIT = 1860;
    private short[] probs; private int lc, lpMask, pbMask, state, r0, r1, r2, r3, range, code;
    private void props(int b) throws IOException {
        if (b >= 225) throw new IOException("damaged");
        lc = b % 9; b /= 9; int lp = b % 5; lpMask = (1 << lp) - 1; pbMask = (1 << b / 5) - 1;
        if (lc + lp > 12) throw new IOException("damaged");
        probs = new short[LIT + (0x300 << lc + lp)];
    }
    private void reset() throws IOException { if (probs == null) throw new IOException("damaged"); Arrays.fill(probs, (short) 1024); state = r0 = r1 = r2 = r3 = 0; }
    private void start() throws IOException { one(); range = -1; code = 0; for (int i = 0; i < 4; i++) code = code << 8 | one(); }

    private int bit(int i) throws IOException {
        int v = probs[i], bound = (range >>> 11) * v, r;
        if (code + 0x80000000 < bound + 0x80000000) { range = bound; probs[i] = (short) (v + (2048 - v >> 5)); r = 0; }
        else { range -= bound; code -= bound; probs[i] = (short) (v - (v >> 5)); r = 1; }
        if ((range & 0xff000000) == 0) { range <<= 8; code = code << 8 | (ip < il ? in[ip++] & 0xff : one()); }
        return r;
    }
    private int tree(int at, int n) throws IOException { int m = 1; for (int i = 0; i < n; i++) m = m << 1 | bit(at + m); return m - (1 << n); }
    private int back(int at, int n) throws IOException { int m = 1, v = 0; for (int i = 0; i < n; i++) { int b = bit(at + m); m = m << 1 | b; v |= b << i; } return v; }
    private int length(int at, int ps) throws IOException {
        if (bit(at) == 0) return 2 + tree(at + 2 + ps * 8, 3);
        if (bit(at + 1) == 0) return 10 + tree(at + 130 + ps * 8, 3);
        return 18 + tree(at + 258, 8);
    }

    private void lzma(long n) throws IOException {
        final byte[] w = this.w, in = this.in; final short[] probs = this.probs; final int size = w.length;
        while (n > 0) {
            int ps = (int) seen & pbMask;
            if (bit((state << 4) + ps) == 0) {
                int prev = seen == 0 ? 0 : w[wp == 0 ? size - 1 : wp - 1] & 0xff;
                int at = LIT + 0x300 * ((((int) seen & lpMask) << lc) + (prev >> 8 - lc)), m = 1;
                if (state >= 7) {
                    int k = wp - r0 - 1, match = w[k < 0 ? k + size : k] & 0xff;
                    while (m < 0x100) { int mb = match >> 7 & 1; match <<= 1; int b = bit(at + (1 + mb << 8) + m); m = m << 1 | b; if (mb != b) break; }
                }
                int range = this.range, code = this.code;       // most of a disc is made here, so it is written out in full
                while (m < 0x100) {
                    int i = at + m, v = probs[i], bound = (range >>> 11) * v;
                    if (code + 0x80000000 < bound + 0x80000000) { range = bound; probs[i] = (short) (v + (2048 - v >> 5)); m <<= 1; }
                    else { range -= bound; code -= bound; probs[i] = (short) (v - (v >> 5)); m = m << 1 | 1; }
                    if ((range & 0xff000000) == 0) { range <<= 8; code = code << 8 | (ip < il ? in[ip++] & 0xff : one()); }
                }
                this.range = range; this.code = code;
                w[wp++] = (byte) m; seen++; made++; n--;
                if (wp == size) flush();
                state = state < 4 ? 0 : state < 10 ? state - 3 : state - 6;
                continue;
            }
            int len;
            if (bit(REP + state) == 0) {
                r3 = r2; r2 = r1; r1 = r0;
                len = length(LEN, ps); state = state < 7 ? 7 : 10;
                int slot = tree(SLOT + (Math.min(len - 2, 3) << 6), 6);
                if (slot < 4) r0 = slot;
                else {
                    int k = (slot >> 1) - 1; r0 = (2 | slot & 1) << k;
                    if (slot < 14) r0 += back(SPEC + r0 - slot, k);
                    else {
                        int v = 0;
                        for (int i = k - 4; i > 0; i--) {
                            range >>>= 1; code -= range; int t = code >> 31; code += range & t; v = (v << 1) + t + 1;
                            if ((range & 0xff000000) == 0) { range <<= 8; code = code << 8 | one(); }
                        }
                        r0 += (v << 4) + back(ALIGN, 4);
                    }
                }
                if (r0 == -1) throw new IOException("damaged");       // an end mark before the end
            } else {
                if (bit(G0 + state) == 0) {
                    if (bit(LONG + (state << 4) + ps) == 0) { state = state < 7 ? 9 : 11; copy(1); n--; continue; }
                } else {
                    int d;
                    if (bit(G1 + state) == 0) d = r1; else { if (bit(G2 + state) == 0) d = r2; else { d = r3; r3 = r2; } r2 = r1; }
                    r1 = r0; r0 = d;
                }
                len = length(RLEN, ps); state = state < 7 ? 8 : 11;
            }
            if (len > n) len = (int) n;
            copy(len); n -= len;
        }
    }

    private void copy(int len) throws IOException {
        final byte[] w = this.w; final int size = w.length;
        if (r0 < 0 || r0 >= seen || r0 >= size) throw new IOException("damaged");
        int k = wp - r0 - 1; if (k < 0) k += size;
        seen += len; made += len;
        while (len-- > 0) { w[wp++] = w[k++]; if (k == size) k = 0; if (wp == size) flush(); }
    }
}

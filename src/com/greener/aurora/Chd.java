package com.greener.aurora;

import java.io.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.*;
import java.util.zip.Deflater;

/**
 * Turns a PlayStation disc (.cue and .bin) into one smaller .chd, losing nothing. This is MAME's CHD version 5 with its
 * "cdzl" compression, which RetroArch reads. Check changes with MAME's own tool: chdman verify -i game.chd
 */
final class Chd {
    interface Progress { void at(double part); }

    private static final int SECTOR = 2352, SUB = 96, FRAME = SECTOR + SUB, PER = 8, HUNK = FRAME * PER;
    private static final int[] CRC = new int[256], F = new int[256], B = new int[256];
    static {
        for (int i = 0; i < 256; i++) {
            int c = i << 8;
            for (int j = 0; j < 8; j++) c = (c & 0x8000) != 0 ? c << 1 ^ 0x1021 : c << 1;
            CRC[i] = c & 0xffff;
            int f = i << 1 ^ ((i & 0x80) != 0 ? 0x11d : 0);
            F[i] = f; B[i ^ f] = i;
        }
    }

    private static final class Track { File file; String type; int start = -1, one = -1, frames, gap, gapAfter; boolean gapInFile; }
    private static final class Packed { byte[] data; int length, crc; boolean plain; }

    /** Throws if the disc is of a kind this can't shrink, or there's no room; the original is never touched. */
    static void make(File cue, File out, final Progress on) throws Exception {
        List<Track> tracks = read(cue);
        long frames = 0;
        for (Track t : tracks) frames += (t.frames + 3) / 4 * 4;
        final long total = frames * FRAME;
        final int hunks = (int) ((total + HUNK - 1) / HUNK);
        int cores = Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors()));
        ExecutorService pool = Executors.newFixedThreadPool(cores);
        RandomAccessFile o = new RandomAccessFile(out, "rw");
        boolean good = false;
        try {
            o.setLength(0);
            byte[] meta = meta(tracks);
            o.write(new byte[124]); o.write(meta);
            long first = o.getFilePointer(), at = first;
            MessageDigest sha = MessageDigest.getInstance("SHA-1");
            Bits types = new Bits(hunks / 8 + 64), sizes = new Bits(hunks * 5 + 64);
            types.put(1, 4); types.put(1, 4);                              // the code table: "shrunk" is 0, "as it is" is 1
            types.put(1, 4); types.put(0, 4); types.put(0, 4);
            types.put(1, 4); types.put(1, 4);
            types.put(1, 4); types.put(0, 4); types.put(8, 4);
            int mapCrc = 0xffff;
            byte[] entry = new byte[12];
            Deque<Future<Packed>> going = new ArrayDeque<>();
            Source in = new Source(tracks);
            try {
                for (int read = 0, done = 0; done < hunks; ) {
                    while (read < hunks && going.size() < cores * 6) {
                        final byte[] h = new byte[HUNK];
                        in.fill(h);
                        sha.update(h, 0, (int) Math.min(HUNK, total - (long) read * HUNK));
                        going.add(pool.submit(new Callable<Packed>() { @Override public Packed call() { return pack(h); } }));
                        read++;
                    }
                    Packed p = going.remove().get();
                    o.write(p.data, 0, p.length);
                    types.put(p.plain ? 1 : 0, 1);
                    if (!p.plain) sizes.put(p.length, 16);
                    sizes.put(p.crc, 16);
                    entry[0] = (byte) (p.plain ? 4 : 0);
                    be(entry, 1, p.length, 3); be(entry, 4, at, 6); be(entry, 10, p.crc, 2);
                    mapCrc = crc(mapCrc, entry, 12);
                    at += p.length;
                    if (++done % 256 == 0 && on != null) on.at((double) done / hunks);
                }
            } finally { in.close(); }
            types.add(sizes);
            byte[] map = types.end(), mh = new byte[16];
            be(mh, 0, map.length, 4); be(mh, 4, first, 6); be(mh, 10, mapCrc, 2); mh[12] = 16;
            o.write(mh); o.write(map);

            byte[] raw = sha.digest(), head = new byte[124];
            System.arraycopy("MComprHD".getBytes("US-ASCII"), 0, head, 0, 8);
            be(head, 8, 124, 4); be(head, 12, 5, 4);
            System.arraycopy("cdzl".getBytes("US-ASCII"), 0, head, 16, 4);
            be(head, 32, total, 8); be(head, 40, at, 8); be(head, 48, 124, 8); be(head, 56, HUNK, 4); be(head, 60, FRAME, 4);
            System.arraycopy(raw, 0, head, 64, 20);
            System.arraycopy(overall(raw, meta), 0, head, 84, 20);
            o.seek(0); o.write(head);
            o.getFD().sync();
            good = true;
        } finally {
            pool.shutdownNow();
            o.close();
            if (!good) out.delete();
        }
    }

    // ---- the .cue ----
    private static List<Track> read(File cue) throws IOException {
        List<Track> all = new ArrayList<>();
        File file = null; Track t = null;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(cue), "UTF-8"))) {
            for (String l; (l = r.readLine()) != null; ) {
                l = l.replace("\ufeff", "").trim();
                Matcher m;
                if ((m = Pattern.compile("(?i)FILE\\s+(?:\"([^\"]+)\"|(\\S+))\\s+(\\S+)").matcher(l)).matches()) {
                    if (!m.group(3).equalsIgnoreCase("BINARY")) throw new IOException("not binary");
                    file = beside(cue, (m.group(1) != null ? m.group(1) : m.group(2)).replaceAll(".*[/\\\\]", ""));
                } else if ((m = Pattern.compile("(?i)TRACK\\s+(\\d+)\\s+(\\S+)").matcher(l)).matches()) {
                    if (file == null || Integer.parseInt(m.group(1)) != all.size() + 1) throw new IOException("track order");
                    String k = m.group(2).toUpperCase(Locale.ROOT);
                    t = new Track(); t.file = file;
                    t.type = k.equals("AUDIO") ? "AUDIO" : k.equals("MODE1/2352") ? "MODE1_RAW" : k.equals("MODE2/2352") ? "MODE2_RAW" : null;
                    if (t.type == null) throw new IOException("track kind " + k);
                    all.add(t);
                } else if (t != null && (m = Pattern.compile("(?i)(PREGAP|POSTGAP|INDEX\\s+(\\d+))\\s+(\\d+):(\\d+):(\\d+)").matcher(l)).matches()) {
                    int at = (Integer.parseInt(m.group(3)) * 60 + Integer.parseInt(m.group(4))) * 75 + Integer.parseInt(m.group(5));
                    if (m.group(2) == null) { if (m.group(1).equalsIgnoreCase("PREGAP")) t.gap = at; else t.gapAfter = at; }
                    else {
                        int n = Integer.parseInt(m.group(2));
                        if (t.start < 0) t.start = at;
                        if (n == 1) t.one = at;
                    }
                }
            }
        }
        if (all.isEmpty()) throw new IOException("no tracks");
        for (int i = 0; i < all.size(); i++) {
            t = all.get(i);
            if (t.one < 0) throw new IOException("no index");
            if (t.one > t.start) { if (t.gap > 0) throw new IOException("two gaps"); t.gap = t.one - t.start; t.gapInFile = true; }
            Track next = i + 1 < all.size() && all.get(i + 1).file.equals(t.file) ? all.get(i + 1) : null;
            long size = t.file.length();
            if (size == 0 || size % SECTOR != 0) throw new IOException("odd size");
            t.frames = (next != null ? next.start : (int) (size / SECTOR)) - t.start;
            if (t.frames <= 0 || (long) (t.start + t.frames) * SECTOR > size) throw new IOException("bad track");
        }
        return all;
    }

    private static File beside(File cue, String name) throws IOException {
        File f = new File(cue.getParentFile(), name);
        if (f.isFile()) return f;
        File[] all = cue.getParentFile().listFiles();
        if (all != null) for (File x : all) if (x.getName().equalsIgnoreCase(name)) return x;
        throw new FileNotFoundException(name);
    }

    /** The disc as CHD keeps it: each sector with 96 empty bytes after it, sound the other way round, tracks in fours. */
    private static final class Source {
        private final List<Track> tracks; private int t = -1, left, pad; private InputStream in;
        private final byte[] s = new byte[SECTOR];
        Source(List<Track> tracks) { this.tracks = tracks; }
        void fill(byte[] h) throws IOException {
            for (int i = 0; i < PER; i++) {
                if (left == 0 && pad == 0) { if (t + 1 >= tracks.size()) return; open(tracks.get(++t)); }
                if (left == 0) { pad--; continue; }
                left--;
                for (int n = 0; n < SECTOR; ) { int k = in.read(s, n, SECTOR - n); if (k < 0) throw new EOFException(); n += k; }
                if (tracks.get(t).type.equals("AUDIO")) for (int k = 0; k < SECTOR; k += 2) { byte b = s[k]; s[k] = s[k + 1]; s[k + 1] = b; }
                System.arraycopy(s, 0, h, i * FRAME, SECTOR);
            }
        }
        private void open(Track k) throws IOException {
            close();
            FileInputStream f = new FileInputStream(k.file);
            f.getChannel().position((long) k.start * SECTOR);
            in = new BufferedInputStream(f, 1 << 18);
            left = k.frames; pad = (4 - k.frames % 4) % 4;
        }
        void close() throws IOException { if (in != null) in.close(); }
    }

    // ---- packing ----
    private static final ThreadLocal<Deflater[]> ZIP = new ThreadLocal<Deflater[]>() {
        @Override protected Deflater[] initialValue() { return new Deflater[] { new Deflater(9, true), new Deflater(9, true) }; }
    };

    private static Packed pack(byte[] h) {
        Packed p = new Packed();
        p.crc = crc(0xffff, h, HUNK);
        byte[] main = new byte[SECTOR * PER], sub = new byte[SUB * PER], out = new byte[HUNK];
        for (int i = 0; i < PER; i++) {
            System.arraycopy(h, i * FRAME, main, i * SECTOR, SECTOR);
            System.arraycopy(h, i * FRAME + SECTOR, sub, i * SUB, SUB);
            if (standard(main, i * SECTOR)) {       // its error correction can be worked out again, so it needn't be kept
                out[0] |= 1 << i;
                Arrays.fill(main, i * SECTOR, i * SECTOR + 12, (byte) 0);
                Arrays.fill(main, i * SECTOR + 2076, i * SECTOR + SECTOR, (byte) 0);
            }
        }
        Deflater[] z = ZIP.get();
        int a = deflate(z[0], main, out, 3), b = a < 0 ? -1 : deflate(z[1], sub, out, 3 + a);
        if (b < 0) { p.plain = true; p.data = h; p.length = HUNK; return p; }
        be(out, 1, a, 2);
        p.data = out; p.length = 3 + a + b;
        return p;
    }

    private static int deflate(Deflater d, byte[] in, byte[] out, int at) {
        d.reset(); d.setInput(in); d.finish();
        int n = 0;
        while (!d.finished()) {
            if (at + n >= out.length) return -1;
            n += d.deflate(out, at + n, out.length - at - n);
        }
        return n;
    }

    private static boolean standard(byte[] s, int at) {
        if (s[at] != 0 || s[at + 11] != 0) return false;
        for (int i = 1; i < 11; i++) if (s[at + i] != -1) return false;
        return parity(s, at, 86, 24, 2, 86, 2076) && parity(s, at, 52, 43, 86, 88, 2248);
    }

    private static boolean parity(byte[] s, int at, int rows, int length, int step, int inc, int to) {
        int size = rows * length;
        boolean two = s[at + 15] == 2;
        for (int r = 0; r < rows; r++) {
            int i = (r >> 1) * step + (r & 1), a = 0, b = 0;
            for (int n = 0; n < length; n++) {
                int v = two && i < 4 ? 0 : s[at + 12 + i] & 0xff;
                i += inc; if (i >= size) i -= size;
                a = F[a ^ v]; b ^= v;
            }
            a = B[F[a] ^ b];
            if ((s[at + to + r] & 0xff) != a || (s[at + to + r + rows] & 0xff) != (a ^ b)) return false;
        }
        return true;
    }

    // ---- the rest of the file ----
    private static byte[] meta(List<Track> tracks) throws IOException {
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        for (int i = 0; i < tracks.size(); i++) {
            Track t = tracks.get(i);
            byte[] d = ("TRACK:" + (i + 1) + " TYPE:" + t.type + " SUBTYPE:NONE FRAMES:" + t.frames + " PREGAP:" + t.gap + " PGTYPE:" + (t.gapInFile ? "V" + t.type : "MODE1")
                + " PGSUB:NONE POSTGAP:" + t.gapAfter + "\0").getBytes("US-ASCII");
            byte[] h = new byte[16];
            System.arraycopy("CHT2".getBytes("US-ASCII"), 0, h, 0, 4);
            h[4] = 1; be(h, 5, d.length, 3);
            be(h, 8, i + 1 < tracks.size() ? 124 + all.size() + 16 + d.length : 0, 8);
            all.write(h); all.write(d);
        }
        return all.toByteArray();
    }

    private static byte[] overall(byte[] raw, byte[] meta) throws Exception {
        List<byte[]> list = new ArrayList<>();
        for (int i = 0; i < meta.length; ) {
            int n = (meta[i + 5] & 0xff) << 16 | (meta[i + 6] & 0xff) << 8 | meta[i + 7] & 0xff;
            MessageDigest d = MessageDigest.getInstance("SHA-1");
            d.update(meta, i + 16, n);
            byte[] e = new byte[24];
            System.arraycopy(meta, i, e, 0, 4); System.arraycopy(d.digest(), 0, e, 4, 20);
            list.add(e); i += 16 + n;
        }
        Collections.sort(list, new Comparator<byte[]>() { @Override public int compare(byte[] a, byte[] b) {
            for (int i = 0; i < a.length; i++) if (a[i] != b[i]) return (a[i] & 0xff) - (b[i] & 0xff);
            return 0;
        } });
        MessageDigest d = MessageDigest.getInstance("SHA-1");
        d.update(raw);
        for (byte[] e : list) d.update(e);
        return d.digest();
    }

    private static int crc(int c, byte[] b, int n) { for (int i = 0; i < n; i++) c = (c << 8 ^ CRC[(c >> 8 ^ b[i]) & 0xff]) & 0xffff; return c; }
    private static void be(byte[] b, int at, long v, int n) { while (n-- > 0) { b[at + n] = (byte) v; v >>>= 8; } }

    private static final class Bits {
        private byte[] b; private int n;       // n counts bits
        Bits(int size) { b = new byte[size]; }
        void put(int v, int count) {
            if ((n + count) / 8 + 1 >= b.length) b = Arrays.copyOf(b, b.length * 2);
            while (count-- > 0) { if ((v >> count & 1) != 0) b[n >> 3] |= 0x80 >> (n & 7); n++; }
        }
        void add(Bits o) { for (int i = 0; i < o.n; i++) put(o.b[i >> 3] >> (7 - (i & 7)) & 1, 1); }
        byte[] end() { return Arrays.copyOf(b, (n + 7) / 8); }
    }
}

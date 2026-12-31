package com.greener.aurora;

import java.io.*;
import java.util.*;

/**
 * The Home album: photos sent from a phone, kept in this app's own private folder on this Fire TV and nowhere else.
 * The phone shrinks each one first and sends a small square copy with it. Plain Java, so it can be tested on a computer.
 */
final class Photos {
    static final int MOST = 200, BIGGEST = 4 << 20;
    private static final long SPARE = 300L << 20;       // always leave the Fire TV this much room
    private final File dir;

    Photos(File dir) { this.dir = dir; dir.mkdirs(); }

    static final class Full extends IOException { Full(String m) { super(m); } }

    /** Names of the photos, newest first. */
    synchronized List<String> list() {
        List<String> l = new ArrayList<>(); String[] f = dir.list();
        if (f != null) for (String n : f) if (n.matches("\\d{13}-[0-9a-f]{12}\\.jpg")) l.add(n.substring(0, n.length() - 4));
        Collections.sort(l, Collections.reverseOrder());
        return l;
    }
    synchronized long size() { long s = 0; File[] f = dir.listFiles(); if (f != null) for (File x : f) s += x.length(); return s; }

    /** Four bytes for the small copy's length, the small copy, then the photo. The same photo sent twice is kept once. */
    synchronized String add(byte[] b) throws IOException {
        if (b.length < 8) throw new IOException("empty");
        int n = (b[0] & 255) << 24 | (b[1] & 255) << 16 | (b[2] & 255) << 8 | b[3] & 255;
        if (n < 4 || n > b.length - 8) throw new IOException("not a photo");
        byte[] small = Arrays.copyOfRange(b, 4, 4 + n), big = Arrays.copyOfRange(b, 4 + n, b.length);
        if (!jpeg(small, 400, 400) || !jpeg(big, 2600, 1500)) throw new IOException("not a photo");
        String same; try { same = hex(java.security.MessageDigest.getInstance("SHA-1").digest(big)); } catch (java.security.NoSuchAlgorithmException e) { throw new IOException(e); }
        List<String> all = list();
        for (String o : all) if (o.endsWith(same)) return o;
        if (all.size() >= MOST) throw new Full("many");
        if (dir.getUsableSpace() < SPARE + b.length) throw new Full("space");
        long t = System.currentTimeMillis();
        if (!all.isEmpty()) t = Math.max(t, Long.parseLong(all.get(0).substring(0, 13)) + 1);       // in the order sent, even if the clock is behind
        String id = String.format(Locale.ROOT, "%013d", t) + "-" + same;
        write(id + ".s", small); write(id + ".jpg", big);
        return id;
    }
    private void write(String name, byte[] b) throws IOException {
        File part = new File(dir, "part");
        try (FileOutputStream o = new FileOutputStream(part)) { o.write(b); }
        if (!part.renameTo(new File(dir, name))) throw new IOException("couldn't save");
    }
    private static String hex(byte[] b) { StringBuilder s = new StringBuilder(); for (int i = 0; i < 6; i++) s.append(String.format(Locale.ROOT, "%02x", b[i] & 255)); return s.toString(); }

    /** The file of a photo or its small copy, or null: a name can only ever be one of the album's own. */
    synchronized File file(String id, boolean small) { return list().contains(id) ? new File(dir, id + (small ? ".s" : ".jpg")) : null; }
    synchronized boolean remove(String id) { File f = file(id, false); if (f == null) return false; new File(dir, id + ".s").delete(); return f.delete(); }
    synchronized void clear() { for (String id : list()) remove(id); }

    /** Whether this is a JPEG no bigger than these sizes: a small file can claim to be enormous and use up the memory. */
    static boolean jpeg(byte[] b, int w, int h) {
        if (b.length < 4 || (b[0] & 255) != 0xff || (b[1] & 255) != 0xd8) return false;
        for (int i = 2; i + 9 < b.length; ) {
            if ((b[i] & 255) != 0xff) return false;
            int m = b[i + 1] & 255;
            if (m == 0xff) { i++; continue; }
            if (m == 0xda || m == 0xd9) return false;
            if (m >= 0xc0 && m <= 0xcf && m != 0xc4 && m != 0xc8 && m != 0xcc) {
                int y = (b[i + 5] & 255) << 8 | b[i + 6] & 255, x = (b[i + 7] & 255) << 8 | b[i + 8] & 255;
                return x > 0 && y > 0 && x <= w && y <= h;
            }
            i += 2 + ((b[i + 2] & 255) << 8 | b[i + 3] & 255);
        }
        return false;
    }
}

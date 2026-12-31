package com.greener.aurora;

import android.content.Context;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.regex.*;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * A small web page this Fire TV serves on the home Wi-Fi, for putting PlayStation games on it from a phone or computer.
 * It only runs once Greener Games has shown its code, until a minute after that page is left and nothing is copying, and its address holds a random code
 * that is only shown on the TV. Games are put together beside the Games folder, then moved in whole.
 */
final class GameDrop {
    private static final int PORT = 8123;
    private static final String PLAIN = ".*\\.(cue|bin|img|chd|pbp|iso|m3u)";
    private static GameDrop self;

    private final Context app;
    private final File games;
    private final String code;
    private final ServerSocket socket;
    private final Map<String, JSONObject> jobs = new HashMap<>();       // each copy being put together, for the page to ask after
    private int busy;
    private boolean closing;
    private long last;

    /** Starts the page if need be. Its address, or "" if this Fire TV isn't on a home network. */
    static synchronized String start(Context c, File games) {
        String ip = address();
        if (ip == null || games == null) return "";
        try {
            if (self == null) self = new GameDrop(c.getApplicationContext(), games);
            self.closing = false;
            return "http://" + ip + ":" + PORT + "/" + self.code;
        } catch (IOException e) { return ""; }
    }

    static synchronized void stop() {
        final GameDrop d = self;
        if (d == null || d.closing) return;
        d.closing = true; d.last = System.currentTimeMillis();
        new Thread(new Runnable() { @Override public void run() {       // a phone may still be sending the rest of its games
            while (true) {
                try { Thread.sleep(5000); } catch (InterruptedException e) { return; }
                synchronized (GameDrop.class) {
                    if (d != self || !d.closing) return;
                    if (d.busy > 0 || System.currentTimeMillis() - d.last < 60000) continue;
                    try { d.socket.close(); } catch (IOException ignored) { }
                    self = null; return;
                }
            }
        } }, "GameDropClose").start();
    }

    private static synchronized void busy(GameDrop d, int by) { d.busy += by; d.last = System.currentTimeMillis(); }

    private GameDrop(Context app, File games) throws IOException {
        this.app = app; this.games = games;
        // Kept from one time to the next, so a page left open on a phone still works after an update.
        android.content.SharedPreferences kept = app.getSharedPreferences("gamedrop", 0);
        String c = kept.getString("code", "");
        if (c.length() != 5) {
            java.security.SecureRandom r = new java.security.SecureRandom();
            StringBuilder s = new StringBuilder();
            for (int i = 0; i < 5; i++) s.append("ABCDEFGHJKLMNPQRSTUVWXYZ23456789".charAt(r.nextInt(32)));
            c = s.toString();
            kept.edit().putString("code", c).apply();
        }
        code = c;
        socket = new ServerSocket();
        socket.setReuseAddress(true);
        socket.bind(new InetSocketAddress(PORT));
        File[] old = games.getParentFile().listFiles();
        if (old != null) for (File f : old) if (f.getName().startsWith(".phone-")) delete(f);       // left by a copy that was cut off
        new Thread(new Runnable() { @Override public void run() {
            while (!socket.isClosed()) try {
                final Socket s = socket.accept();
                new Thread(new Runnable() { @Override public void run() { serve(s); } }).start();
            } catch (IOException ignored) { }
        } }, "GameDrop").start();
    }

    private static String address() {
        try {
            for (NetworkInterface n : Collections.list(NetworkInterface.getNetworkInterfaces()))
                if (n.isUp() && !n.isLoopback()) for (InetAddress a : Collections.list(n.getInetAddresses()))
                    if (a instanceof Inet4Address && a.isSiteLocalAddress()) return a.getHostAddress();
        } catch (Exception ignored) { }
        return null;
    }

    private void serve(Socket s) {
        busy(this, 1);
        try {
            s.setSoTimeout(60000);
            InputStream in = new BufferedInputStream(s.getInputStream(), 1 << 16);
            OutputStream out = s.getOutputStream();
            String[] first = line(in).split(" ");
            long length = 0;
            for (String h; !(h = line(in)).isEmpty(); ) if (h.toLowerCase(Locale.ROOT).startsWith("content-length:")) length = Long.parseLong(h.substring(15).trim());
            if (first.length < 2) return;
            String[] target = first[1].split("\\?", 2);
            Map<String, String> q = new HashMap<>();
            if (target.length > 1) for (String p : target[1].split("&")) { String[] kv = p.split("=", 2); if (kv.length > 1) q.put(kv[0], URLDecoder.decode(kv[1], "UTF-8")); }
            String path = target[0], what = path.equals("/" + code) ? "" : path.startsWith("/" + code + "/") ? path.substring(code.length() + 2) : null;
            if (what == null) { Thread.sleep(400); send(out, "404 Not Found", "text/plain", "This page has closed. Open Greener Games on the TV and scan the code again.".getBytes("UTF-8")); return; }
            if (what.isEmpty() && first[0].equals("GET")) { send(out, "200 OK", "text/html; charset=utf-8", new String(all(app.getAssets().open("drop.html")), "UTF-8").replace("BASE", "/" + code).getBytes("UTF-8")); return; }
            if (what.equals("logo.svg")) { send(out, "200 OK", "image/svg+xml", all(app.getAssets().open("logo-greenergames.svg"))); return; }
            if (what.equals("font.ttf")) { send(out, "200 OK", "font/ttf", all(app.getAssets().open("fonts/Archivo.ttf"))); return; }
            JSONObject r = new JSONObject();
            String b = q.get("b");
            if (what.equals("free")) r.put("free", games.getUsableSpace() - (200L << 20));
            else if (b == null || !b.matches("[a-z0-9]{4,20}")) r.put("error", "Try again.");
            else {
                File dir = new File(games.getParentFile(), ".phone-" + b);
                if (what.equals("file") && first[0].equals("PUT")) receive(new Limited(in, length), q.get("p"), dir, r);
                else if (what.equals("done") && first[0].equals("POST")) { begin(b, dir); r.put("ok", true); }
                else if (what.equals("state")) { synchronized (jobs) { JSONObject j = jobs.get(b); r = new JSONObject(j == null ? "{\"error\":\"Try again.\"}" : j.toString()); } }
                else if (what.equals("cancel") && first[0].equals("POST")) { delete(dir); android.util.Log.i("GameDrop", "Not added: " + String.valueOf(q.get("why")).replaceAll("[\\r\\n]", " ")); }
            }
            send(out, "200 OK", "application/json", r.toString().getBytes("UTF-8"));
        } catch (Exception ignored) {       // the phone went away: it starts again with a new copy
        } finally { try { s.close(); } catch (IOException ignored) { } busy(this, -1); }
    }

    private static String line(InputStream in) throws IOException {
        StringBuilder s = new StringBuilder();
        for (int c; (c = in.read()) != -1 && c != '\n'; ) { if (c != '\r') s.append((char) c); if (s.length() > 8192) throw new IOException(); }
        return s.toString();
    }

    private static void send(OutputStream out, String status, String type, byte[] body) throws IOException {
        out.write(("HTTP/1.1 " + status + "\r\nContent-Type: " + type + "\r\nContent-Length: " + body.length + "\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n").getBytes("UTF-8"));
        out.write(body); out.flush();
    }

    /** One file from the phone. A zip is unpacked as it arrives, so it never needs room for both; a 7z has to arrive whole.
        Goes by what the file starts with, not its name: many downloads called .zip are really 7z. */
    private void receive(InputStream in, String name, File dir, JSONObject r) throws Exception {
        name = name == null ? "" : name.replaceAll(".*[/\\\\]", "");
        String low = name.toLowerCase(Locale.ROOT);
        dir.mkdirs();
        PushbackInputStream back = new PushbackInputStream(in, 4);
        in = back;
        byte[] head = new byte[4]; int got = 0;
        try {
            for (int n; got < 4 && (n = back.read(head, got, 4 - got)) > 0; ) got += n;
            back.unread(head, 0, got);
            String start = new String(head, 0, got, "ISO-8859-1");
            if (start.startsWith("7z\u00bc\u00af")) save(in, File.createTempFile("pack", ".7z", dir));
            else if (start.equals("Rar!")) r.put("error", "The TV can\u2019t open rar files. Unpack it first, then add what\u2019s inside.");
            else if (start.startsWith("PK")) {
                java.util.zip.ZipInputStream z = new java.util.zip.ZipInputStream(in);
                for (java.util.zip.ZipEntry e; (e = z.getNextEntry()) != null; ) {
                    String n = e.getName().replaceAll(".*[/\\\\]", "");
                    if (!e.isDirectory() && !n.startsWith(".") && n.toLowerCase(Locale.ROOT).matches(PLAIN)) save(z, new File(dir, n));
                    else if (n.toLowerCase(Locale.ROOT).endsWith(".ecm")) new File(dir, "found.ecm").createNewFile();
                }
            } else if (low.matches(PLAIN) && !name.startsWith(".")) save(in, new File(dir, name));
        } catch (java.util.zip.ZipException e) { r.put("error", "That zip can\u2019t be opened. Unzip it first, then add what\u2019s inside."); }
        catch (IOException e) { r.put("error", games.getUsableSpace() < (50L << 20) ? "The Fire TV is full." : "The copy was interrupted. Try again."); }
        byte[] rest = new byte[1 << 16];
        while (in.read(rest) > 0) { }       // the browser only listens once everything is sent
        if (!r.has("error")) r.put("ok", true);
    }

    private static void save(InputStream in, File to) throws IOException {
        byte[] buf = new byte[1 << 18];
        try (OutputStream o = new FileOutputStream(to)) { for (int n; (n = in.read(buf)) > 0; ) o.write(buf, 0, n); }
    }

    /** Something worth telling the person, in words for them. */
    private static final class Told extends Exception { Told(String m) { super(m); } }

    private void say(String b, JSONObject j) { synchronized (jobs) { jobs.put(b, j); } }

    /** Shrinking takes a minute or two, so it carries on by itself while the page asks how it's going. */
    private void begin(final String b, final File dir) throws Exception {
        synchronized (jobs) { if (jobs.containsKey(b)) return; jobs.put(b, new JSONObject().put("part", 0)); }
        busy(this, 1);
        new Thread(new Runnable() { @Override public void run() {
            JSONObject r = new JSONObject();
            try { finish(dir, r, b); }
            catch (Exception e) { try { r = new JSONObject().put("error", e instanceof Told ? e.getMessage() : "That didn\u2019t work. Try again."); } catch (Exception ignored) { } }
            finally { delete(dir); say(b, r); android.util.Log.i("GameDrop", r.toString()); busy(GameDrop.this, -1); }
        } }, "GameDropFinish").start();
    }

    /** Makes a game's discs smaller. Anything that can't be shrunk is kept as it came. */
    private List<File> shrink(List<File> parts, final String b, final int game, final int games) {
        List<File> cues = new ArrayList<>(), made = new ArrayList<>();
        for (File f : parts) if (ends(f, ".cue")) cues.add(f);
        if (cues.isEmpty()) return parts;
        try {
            for (int i = 0; i < cues.size(); i++) {
                final double from = i, of = cues.size();
                File to = new File(cues.get(i).getParentFile(), stem(cues.get(i)) + ".chd");
                Chd.make(cues.get(i), to, new Chd.Progress() { @Override public void at(double p) {
                    try { say(b, new JSONObject().put("part", (game + (from + p) / of) / games)); } catch (Exception ignored) { }
                } });
                made.add(to);
            }
            List<File> now = new ArrayList<>();
            for (File f : parts) if (ends(f, ".m3u")) {
                String list = new String(all(new FileInputStream(f)), "UTF-8").replaceAll("(?im)\\.cue[ \\t]*$", ".chd").replaceAll("(?m)^.*[/\\\\]", "");
                try (OutputStream o = new FileOutputStream(f)) { o.write(list.getBytes("UTF-8")); }
                now.add(f);
            }
            for (File f : parts) if (ends(f, ".chd") || ends(f, ".pbp") || ends(f, ".iso")) now.add(f);
            now.addAll(made);
            return now;
        } catch (Exception e) { for (File f : made) f.delete(); return parts; }
    }

    private boolean has(String name) {
        File[] all = games.listFiles();
        if (all != null) for (File f : all) if ((f.isDirectory() ? f.getName() : stem(f)).equalsIgnoreCase(name)) return true;
        return false;
    }

    /** Everything has arrived: work out the games, make them smaller and move each one in. */
    private void finish(final File dir, JSONObject r, final String b) throws Exception {
        JSONArray added = new JSONArray(), problems = new JSONArray();
        r.put("added", added).put("problems", problems);
        File[] all = dir.listFiles();
        if (all != null) for (final File f : all) if (ends(f, ".7z")) {
            try {
                SevenZip.unpack(f, dir, new SevenZip.Want() { @Override public boolean file(String n) {
                    String l = n.toLowerCase(Locale.ROOT);
                    if (l.endsWith(".ecm")) try { new File(dir, "found.ecm").createNewFile(); } catch (IOException ignored) { }
                    return l.matches(PLAIN);
                } }, new SevenZip.Progress() { @Override public void at(double p) {
                    try { say(b, new JSONObject().put("part", p).put("doing", "Unpacking")); } catch (Exception ignored) { }
                } });
            } catch (IOException | OutOfMemoryError e) {
                android.util.Log.w("GameDrop", "7z", e);
                String m = String.valueOf(e.getMessage());
                throw new Told(games.getUsableSpace() < (50L << 20) ? "The Fire TV is full." : m.equals("kind") || e instanceof OutOfMemoryError ? "The TV can\u2019t open this kind of 7z. Unpack it first, then add what\u2019s inside."
                    : "This download is damaged. Try downloading it again.");
            }
            f.delete();
        }
        Map<String, File> files = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        all = dir.listFiles();
        if (all != null) for (File f : all) files.put(f.getName(), f);
        Map<String, List<File>> found = new LinkedHashMap<>();       // main file -> all its files
        Set<File> used = new HashSet<>();
        for (File f : files.values()) if (ends(f, ".cue")) {
            List<File> parts = new ArrayList<>(); parts.add(f); used.add(f);
            String missing = null;
            Matcher m = Pattern.compile("(?im)^\\s*FILE\\s+(?:\"([^\"]+)\"|(\\S+))").matcher(new String(all(new FileInputStream(f)), "UTF-8"));
            while (m.find()) {
                String want = (m.group(1) != null ? m.group(1) : m.group(2)).replaceAll(".*[/\\\\]", "");
                File p = files.get(want);
                if (p == null) missing = want; else { used.add(p); if (!parts.contains(p)) parts.add(p); }
            }
            if (missing != null || parts.size() < 2) problems.put(stem(f) + ": " + (missing == null ? "the .cue file is damaged." : missing + " is missing. Add both together."));
            else found.put(f.getName(), parts);
        }
        for (File f : files.values()) {
            if (ends(f, ".chd") || ends(f, ".pbp") || ends(f, ".iso")) found.put(f.getName(), new ArrayList<>(Collections.singletonList(f)));
            else if ((ends(f, ".bin") || ends(f, ".img")) && !used.contains(f)) {
                byte[] h = new byte[16];
                try (DataInputStream d = new DataInputStream(new FileInputStream(f))) { d.readFully(h); } catch (EOFException ignored) { }
                boolean disc = h[0] == 0 && h[11] == 0 && (h[15] == 1 || h[15] == 2);
                for (int i = 1; i < 11; i++) disc &= h[i] == (byte) 0xff;
                if (!disc || f.getName().matches("(?i).*\\(track\\s*\\d+\\).*")) { problems.put(f.getName() + ": " + (disc ? "it needs its .cue file too." : "this isn\u2019t a PS1 disc.")); continue; }
                File cue = new File(dir, stem(f) + ".cue");
                try (Writer w = new OutputStreamWriter(new FileOutputStream(cue), "UTF-8")) { w.write("FILE \"" + f.getName() + "\" BINARY\r\n  TRACK 01 MODE" + h[15] + "/2352\r\n    INDEX 01 00:00:00\r\n"); }
                found.put(cue.getName(), new ArrayList<>(Arrays.asList(cue, f)));
            }
        }
        for (File f : files.values()) if (ends(f, ".m3u")) {       // several discs, one game
            List<File> parts = new ArrayList<>(); parts.add(f);
            List<String> discs = new ArrayList<>();
            for (String l : new String(all(new FileInputStream(f)), "UTF-8").split("\\r?\\n")) {
                l = l.trim().replaceAll(".*[/\\\\]", "");
                if (!l.isEmpty() && !l.startsWith("#") && files.containsKey(l) && found.containsKey(files.get(l).getName())) discs.add(files.get(l).getName());
            }
            for (String d : discs) parts.addAll(found.remove(d));
            if (parts.size() > 1) found.put(f.getName(), parts);
        }
        int n = 0;
        for (Map.Entry<String, List<File>> g : found.entrySet()) {
            File main = g.getValue().get(0);
            if (has(stem(main))) { n++; problems.put(stem(main) + " is already on the TV."); continue; }
            g.setValue(shrink(g.getValue(), b, n++, found.size()));
            main = g.getValue().get(0);
            File to = new File(games, g.getValue().size() > 1 ? stem(main) : main.getName());
            boolean ok;
            if (g.getValue().size() > 1) {
                File box = new File(dir, "game-" + added.length());
                ok = box.mkdirs();
                for (File p : g.getValue()) ok &= p.renameTo(new File(box, p.getName()));
                ok = ok && box.renameTo(to);
            } else ok = main.renameTo(to);
            if (ok) added.put(stem(main)); else problems.put(stem(main) + " couldn\u2019t be added.");
        }
        if (found.isEmpty() && problems.length() == 0) problems.put(files.containsKey("found.ecm") ? "This one is packed as .ecm, which the TV can\u2019t open. Look for a .bin and .cue, or .chd, version." : "There was no PS1 game in that.");
    }

    private static boolean ends(File f, String x) { return f.getName().toLowerCase(Locale.ROOT).endsWith(x); }
    private static String stem(File f) { String n = f.getName(); int i = n.lastIndexOf('.'); return i > 0 ? n.substring(0, i) : n; }
    private static void delete(File f) { File[] in = f.listFiles(); if (in != null) for (File x : in) delete(x); f.delete(); }
    private static byte[] all(InputStream in) throws IOException {
        try { ByteArrayOutputStream o = new ByteArrayOutputStream(); byte[] b = new byte[8192]; for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n); return o.toByteArray(); }
        finally { in.close(); }
    }

    /** Only this request's bytes, and an error if the phone stops half way. */
    private static final class Limited extends InputStream {
        private final InputStream in; private long left;
        Limited(InputStream in, long left) { this.in = in; this.left = left; }
        @Override public int read() throws IOException { byte[] b = new byte[1]; return read(b, 0, 1) < 0 ? -1 : b[0] & 0xff; }
        @Override public int read(byte[] b, int off, int len) throws IOException {
            if (len == 0) return 0;
            if (left <= 0) return -1;
            int n = in.read(b, off, (int) Math.min(len, left));
            if (n < 0) throw new EOFException();
            left -= n; return n;
        }
    }
}

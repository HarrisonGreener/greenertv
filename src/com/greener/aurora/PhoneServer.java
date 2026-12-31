package com.greener.aurora;

import java.io.*;
import java.net.*;
import java.security.MessageDigest;
import java.util.*;

/**
 * The phone remote's page, served by this Fire TV on the home Wi-Fi, and the live connection behind it (a WebSocket).
 * Everything sits under a long random code that is only in the QR code on the TV: without it there is nothing here.
 * It also answers to a name (greener-xxxx.local), so a phone's Home Screen icon still works if the router moves the TV.
 * Plain Java, with nothing from Android, so it can be tested on a computer.
 */
final class PhoneServer implements Closeable {
    interface Tv {
        /** A message from a phone. */
        void on(String json);
        /** What the phone should show now. */
        String state();
        /** page, font, logo or icon. */
        byte[] file(String name) throws IOException;
        void phones(int connected);
        /** The Home album, whether Home is showing it, and word that it changed. */
        Photos photos();
        boolean photosOnHome();
        void photosChanged();
        /** A small picture of Home as it looks now, or null when something else is showing. */
        byte[] shot();
    }
    private static final int MOST = 24, LONGEST = 16384;

    private final String code, name;
    private final Tv tv;
    private final ServerSocket socket;
    private final List<Phone> phones = new ArrayList<>();
    private MulticastSocket names;
    private int open;
    private volatile boolean closed;

    PhoneServer(String code, String name, int port, Tv tv) throws IOException {
        this.code = code; this.name = name; this.tv = tv;
        socket = new ServerSocket();
        socket.setReuseAddress(true);
        socket.bind(new InetSocketAddress(port));
        thread("PhoneServer", new Runnable() { @Override public void run() { listen(); } });
        thread("PhoneName", new Runnable() { @Override public void run() { answerName(); } });
    }

    private static void thread(String n, Runnable r) { Thread t = new Thread(r, n); t.setDaemon(true); t.start(); }

    /** To every connected phone. */
    void say(String json) {
        List<Phone> all; synchronized (phones) { all = new ArrayList<>(phones); }
        for (Phone p : all) p.say(json);
    }

    @Override public void close() {
        closed = true;
        try { socket.close(); } catch (IOException ignored) { }
        MulticastSocket m = names; if (m != null) m.close();
        synchronized (phones) { for (Phone p : phones) p.hang(); }
    }

    /** This TV's address on the home network, or null. */
    static String address() {
        try {
            for (NetworkInterface n : Collections.list(NetworkInterface.getNetworkInterfaces()))
                if (n.isUp() && !n.isLoopback() && !n.isPointToPoint()) for (InetAddress a : Collections.list(n.getInetAddresses()))
                    if (a instanceof Inet4Address && a.isSiteLocalAddress()) return a.getHostAddress();
        } catch (Exception ignored) { }
        return null;
    }

    private void listen() {
        while (!closed) try {
            final Socket s = socket.accept();
            synchronized (this) { if (open >= MOST) { s.close(); continue; } open++; }
            thread("Phone", new Runnable() { @Override public void run() {
                try { s.setSoTimeout(10000); s.setTcpNoDelay(true); serve(s); } catch (Exception ignored) { }
                finally { try { s.close(); } catch (IOException ignored) { } synchronized (PhoneServer.this) { open--; } }
            } });
        } catch (IOException e) { if (!closed) try { Thread.sleep(200); } catch (InterruptedException x) { return; } }
    }

    private static String line(InputStream in, int[] left) throws IOException {
        StringBuilder b = new StringBuilder();
        for (int c; (c = in.read()) >= 0 && c != '\n'; ) { if (--left[0] < 0) throw new IOException("too long"); if (c != '\r') b.append((char) c); }
        return b.toString();
    }

    private void serve(Socket s) throws Exception {
        InputStream in = new BufferedInputStream(s.getInputStream()); OutputStream out = s.getOutputStream();
        int[] left = { 16384 };
        String[] ask = line(in, left).split(" ");
        Map<String, String> head = new HashMap<>();
        for (String l; !(l = line(in, left)).isEmpty(); ) { int i = l.indexOf(':'); if (i > 0) head.put(l.substring(0, i).toLowerCase(Locale.ROOT), l.substring(i + 1).trim()); }
        boolean post = ask[0].equals("POST");
        if (ask.length < 2 || !(post || ask[0].equals("GET"))) { send(out, "405 Method Not Allowed", "text/plain", new byte[0]); return; }
        String path = ask[1].split("\\?")[0], mine = "/" + code;
        String start = path.length() >= mine.length() ? path.substring(0, mine.length()) : "", rest = path.substring(start.length());
        if (!MessageDigest.isEqual(start.getBytes("UTF-8"), mine.getBytes("UTF-8")) || !(rest.isEmpty() || rest.startsWith("/"))) { send(out, "404 Not Found", "text/plain", new byte[0]); return; }
        if (post) { photo(rest, in, out, head); return; }
        if (rest.matches("/photo/[0-9a-f-]+") || rest.matches("/small/[0-9a-f-]+")) {
            File f = tv.photos().file(rest.substring(7), rest.startsWith("/small"));
            if (f == null) { send(out, "404 Not Found", "text/plain", new byte[0]); return; }
            byte[] b = new byte[(int) f.length()];
            try (DataInputStream d = new DataInputStream(new FileInputStream(f))) { d.readFully(b); }
            send(out, "200 OK", "image/jpeg", b); return;
        }
        switch (rest) {
            case "/photos": send(out, "200 OK", "application/json", album().getBytes("UTF-8")); return;
            case "": case "/": send(out, "200 OK", "text/html; charset=utf-8", new String(tv.file("page"), "UTF-8").replace("BASE", mine).replace("NAME", name).getBytes("UTF-8")); return;
            case "/font.ttf": send(out, "200 OK", "font/ttf", tv.file("font")); return;
            case "/logo.svg": send(out, "200 OK", "image/svg+xml", tv.file("logo")); return;
            case "/icon.png": send(out, "200 OK", "image/png", tv.file("icon")); return;
            case "/here": send(out, "200 OK", "text/plain; from=any", "yes".getBytes("UTF-8")); return;
            case "/shot": { byte[] b = tv.shot(); send(out, b == null ? "404 Not Found" : "200 OK", "image/jpeg; now", b == null ? new byte[0] : b); return; }
            case "/live": live(s, in, out, head); return;
            default: send(out, "404 Not Found", "text/plain", new byte[0]);
        }
    }

    private String album() {
        StringBuilder b = new StringBuilder("{\"most\":" + Photos.MOST + ",\"home\":" + tv.photosOnHome() + ",\"size\":" + tv.photos().size() + ",\"list\":[");
        String c = ""; for (String id : tv.photos().list()) { b.append(c).append('"').append(id).append('"'); c = ","; }
        return b.append("]}").toString();
    }

    /** A photo arriving, or one to remove. Only from this page. */
    private void photo(String what, InputStream in, OutputStream out, Map<String, String> head) throws IOException {
        String from = head.get("origin"); int n;
        try { n = Integer.parseInt(String.valueOf(head.get("content-length"))); } catch (NumberFormatException e) { n = -1; }
        if (from == null || !from.equals("http://" + head.get("host"))) { send(out, "403 Forbidden", "text/plain", new byte[0]); return; }
        boolean add = what.equals("/photos"), remove = what.equals("/remove");
        if (!add && !remove) { send(out, "404 Not Found", "text/plain", new byte[0]); return; }
        if (n < 1 || n > (add ? Photos.BIGGEST : 64)) { send(out, "413 Payload Too Large", "text/plain", new byte[0]); return; }
        byte[] b = new byte[n]; new DataInputStream(in).readFully(b);
        String said = "200 OK";
        try { if (add) tv.photos().add(b); else tv.photos().remove(new String(b, "UTF-8")); }
        catch (Photos.Full e) { said = "507 Insufficient Storage"; } catch (IOException e) { said = "415 Unsupported Media Type"; }
        if (said.startsWith("200")) tv.photosChanged();
        send(out, said, "application/json", album().getBytes("UTF-8"));
    }

    private static void send(OutputStream out, String status, String type, byte[] body) throws IOException {
        boolean keep = type.startsWith("font") || type.startsWith("image");
        out.write(("HTTP/1.1 " + status + "\r\nContent-Type: " + type + "\r\nContent-Length: " + body.length + "\r\nCache-Control: " + (type.endsWith("; now") ? "no-store" : type.equals("image/jpeg") ? "private, max-age=86400" : keep ? "max-age=86400" : "no-store")
                + "\r\nReferrer-Policy: no-referrer\r\nX-Content-Type-Options: nosniff\r\nX-Frame-Options: DENY" + (type.endsWith("from=any") ? "\r\nAccess-Control-Allow-Origin: *" : "") + "\r\nConnection: close\r\n\r\n").getBytes("UTF-8"));
        out.write(body); out.flush();
    }

    /* ---------- the live connection ---------- */
    private void live(Socket s, InputStream in, OutputStream out, Map<String, String> head) throws Exception {
        String key = head.get("sec-websocket-key"), from = head.get("origin");
        if (key == null || from == null || !from.equals("http://" + head.get("host"))) { send(out, "403 Forbidden", "text/plain", new byte[0]); return; }       // only this page may connect
        byte[] h = MessageDigest.getInstance("SHA-1").digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").getBytes("UTF-8"));
        out.write(("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: " + base64(h) + "\r\n\r\n").getBytes("UTF-8")); out.flush();
        s.setSoTimeout(45000);       // the page says hello every 15 seconds
        final Phone me = new Phone(s, out);
        int n; synchronized (phones) { phones.add(me); n = phones.size(); }
        try {
            tv.phones(n); me.say(tv.state());
            DataInputStream d = new DataInputStream(in);
            ByteArrayOutputStream whole = new ByteArrayOutputStream();
            while (true) {
                int a = d.readUnsignedByte(), b = d.readUnsignedByte(), op = a & 15; long len = b & 127;
                if (len == 126) len = d.readUnsignedShort(); else if (len == 127) len = d.readLong();
                if ((b & 128) == 0 || len < 0 || len + whole.size() > LONGEST) return;
                byte[] mask = new byte[4], data = new byte[(int) len]; d.readFully(mask); d.readFully(data);
                for (int i = 0; i < data.length; i++) data[i] ^= mask[i & 3];
                if (op == 8) return;
                if (op == 9) { me.frame(10, data); continue; }
                if (op == 10) continue;
                whole.write(data);
                if ((a & 128) == 0) continue;
                String m = whole.toString("UTF-8"); whole.reset();
                if (m.equals("hello")) me.say("{\"t\":\"hello\"}"); else tv.on(m);
            }
        } finally { me.hang(); synchronized (phones) { phones.remove(me); n = phones.size(); } tv.phones(n); }
    }

    /** One phone. Messages go out on its own thread, so a phone that has gone quiet never holds up the TV. */
    private static final class Phone {
        private final Socket s; private final OutputStream out;
        private final java.util.concurrent.LinkedBlockingQueue<String> queue = new java.util.concurrent.LinkedBlockingQueue<>(64);
        Phone(Socket s, OutputStream out) {
            this.s = s; this.out = out;
            thread("PhoneSay", new Runnable() { @Override public void run() {
                try { while (true) { String j = queue.take(); if (j.isEmpty()) return; frame(1, j.getBytes("UTF-8")); } } catch (Exception e) { hang(); }
            } });
        }
        void say(String j) { if (!queue.offer(j)) hang(); }
        void hang() { queue.clear(); queue.offer(""); try { s.close(); } catch (IOException ignored) { } }
        synchronized void frame(int op, byte[] b) throws IOException {
            ByteArrayOutputStream f = new ByteArrayOutputStream(); f.write(128 | op);
            if (b.length < 126) f.write(b.length); else if (b.length < 65536) { f.write(126); f.write(b.length >> 8); f.write(b.length); } else throw new IOException("too long");
            f.write(b); out.write(f.toByteArray()); out.flush();
        }
    }

    private static String base64(byte[] b) {       // java.util.Base64 isn't on older Fire TVs
        String a = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"; StringBuilder o = new StringBuilder();
        for (int i = 0; i < b.length; i += 3) {
            int v = (b[i] & 255) << 16 | (i + 1 < b.length ? (b[i + 1] & 255) << 8 : 0) | (i + 2 < b.length ? b[i + 2] & 255 : 0);
            o.append(a.charAt(v >> 18)).append(a.charAt(v >> 12 & 63)).append(i + 1 < b.length ? a.charAt(v >> 6 & 63) : '=').append(i + 2 < b.length ? a.charAt(v & 63) : '=');
        }
        return o.toString();
    }

    /* ---------- the name: "who is greener-xxxx.local?" (multicast DNS) ---------- */
    private void answerName() {
        while (!closed) try {
            InetAddress group = InetAddress.getByName("224.0.0.251");
            names = new MulticastSocket(5353); names.setTimeToLive(255);
            String ip = address();
            if (ip != null) names.setNetworkInterface(NetworkInterface.getByInetAddress(InetAddress.getByName(ip)));
            names.joinGroup(group); names.setSoTimeout(30000);
            byte[] buf = new byte[1500];
            while (!closed) {
                String now = address();
                if (now == null || !now.equals(ip)) break;       // moved to another network: join again there
                DatagramPacket p = new DatagramPacket(buf, buf.length);
                try { names.receive(p); } catch (SocketTimeoutException e) { continue; }
                byte[] r = reply(buf, p.getLength(), name, InetAddress.getByName(ip).getAddress());
                if (r != null) names.send(new DatagramPacket(r, r.length, group, 5353));
            }
            names.close();
            if (!closed) Thread.sleep(3000);
        } catch (Exception e) { MulticastSocket m = names; if (m != null) m.close(); if (closed) return; try { Thread.sleep(10000); } catch (InterruptedException x) { return; } }
    }

    /** The answer to a packet that asks for this name's address, or null. */
    static byte[] reply(byte[] q, int len, String name, byte[] ip) {
        if (len < 12 || (q[2] & 0x80) != 0) return null;
        int count = (q[4] & 255) << 8 | q[5] & 255, at = 12;
        for (int i = 0; i < count && i < 20; i++) {
            StringBuilder n = new StringBuilder(); int p = at, jumps = 0; boolean jumped = false;
            while (true) {
                if (p >= len) return null;
                int l = q[p] & 255;
                if (l == 0) { if (!jumped) at = p + 1; break; }
                if ((l & 0xc0) == 0xc0) { if (p + 1 >= len || ++jumps > 5) return null; if (!jumped) at = p + 2; jumped = true; p = (l & 63) << 8 | q[p + 1] & 255; continue; }
                if (p + l >= len) return null;
                if (n.length() > 0) n.append('.');
                for (int k = 1; k <= l; k++) n.append((char) (q[p + k] & 255));
                p += l + 1;
            }
            if (at + 4 > len) return null;
            int type = (q[at] & 255) << 8 | q[at + 1] & 255; at += 4;
            if ((type == 1 || type == 255) && n.toString().equalsIgnoreCase(name + ".local")) {
                ByteArrayOutputStream o = new ByteArrayOutputStream();
                byte[] h = { 0, 0, (byte) 0x84, 0, 0, 0, 0, 1, 0, 0, 0, 0 }; o.write(h, 0, 12);
                for (String part : (name + ".local").split("\\.")) { o.write(part.length()); for (char c : part.toCharArray()) o.write(c); }
                byte[] t = { 0, 0, 1, (byte) 0x80, 1, 0, 0, 0, 120, 0, 4 }; o.write(t, 0, t.length); o.write(ip, 0, 4);
                return o.toByteArray();
            }
        }
        return null;
    }
}

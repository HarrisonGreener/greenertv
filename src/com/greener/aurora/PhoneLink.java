package com.greener.aurora;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.*;
import android.view.KeyEvent;
import java.io.*;
import org.json.JSONObject;

/**
 * The phone remote on the Android side: passes a phone's presses to whatever is on screen. That is Greener TV itself, one of its
 * websites (which run in another process, so they register here), or another app, where only Back, Home and play/pause work:
 * Android doesn't let one app press the arrows in another. Off until the code is first shown on the TV.
 */
public final class PhoneLink extends android.app.Service {
    static final int PORT = 8124, FRONT = 1, STATE = 2, DO = 3;
    private static final String PREFS = "phone";
    private static final Handler ui = new Handler(Looper.getMainLooper());
    private static PhoneServer server;
    private static Context app;
    private static android.net.wifi.WifiManager.MulticastLock lock;
    private static volatile int phones;
    // What's in front, and what it last said about itself. Only touched on the main thread, except to read.
    private static MainActivity main;
    private static Messenger site;
    private static volatile String mainKb = "", siteState = "", last = "{\"at\":\"app\"}";

    static boolean on(Context c) { return c.getSharedPreferences(PREFS, 0).getBoolean("on", false); }

    private static String random(int n) {
        java.security.SecureRandom r = new java.security.SecureRandom(); StringBuilder s = new StringBuilder();
        for (int i = 0; i < n; i++) s.append("abcdefghjkmnpqrstuvwxyz23456789".charAt(r.nextInt(31)));
        return s.toString();
    }

    /** Starts the remote if it has been turned on. */
    static synchronized void start(Context c) {
        if (server != null || !on(c)) return;
        app = c.getApplicationContext();
        SharedPreferences p = app.getSharedPreferences(PREFS, 0);
        if (p.getString("code", "").length() != 16) p.edit().putString("code", random(16)).apply();
        if (p.getString("name", "").isEmpty()) p.edit().putString("name", "greener-" + random(4)).apply();
        try {
            server = new PhoneServer(p.getString("code", ""), p.getString("name", ""), PORT, new PhoneServer.Tv() {
                @Override public void on(final String json) { ui.post(new Runnable() { @Override public void run() { act(json); } }); }
                @Override public String state() { return last; }
                @Override public void phones(final int n) { phones = n; }
                @Override public Photos photos() { return album(app); }
                @Override public boolean photosOnHome() { return app.getSharedPreferences(PREFS, 0).getBoolean("onHome", false); }
                @Override public void photosChanged() { ui.post(new Runnable() { @Override public void run() { photosNews(); } }); }
                @Override public byte[] shot() { return PhoneLink.shot(); }
                @Override public byte[] file(String n) throws IOException {
                    try (InputStream in = n.equals("icon") ? app.getResources().openRawResource(R.drawable.icon)
                            : app.getAssets().open(n.equals("page") ? "phone.html" : n.equals("font") ? "fonts/Archivo.ttf" : "logo-greenertv.svg")) {
                        ByteArrayOutputStream o = new ByteArrayOutputStream(); byte[] b = new byte[16384];
                        for (int k; (k = in.read(b)) > 0; ) o.write(b, 0, k);
                        return o.toByteArray();
                    }
                }
            });
            try {
                lock = ((android.net.wifi.WifiManager) app.getSystemService(WIFI_SERVICE)).createMulticastLock("greener-phone");
                lock.setReferenceCounted(false); lock.acquire();
            } catch (Exception ignored) { }
        } catch (IOException e) { server = null; }
    }

    static synchronized void stop() {
        if (server != null) server.close();
        server = null; phones = 0;
        try { if (lock != null) lock.release(); } catch (Exception ignored) { }
    }

    static void turn(Context c, boolean on) {
        c.getSharedPreferences(PREFS, 0).edit().putBoolean("on", on).commit();
        if (on) start(c); else stop();
    }

    /** A new code: every phone has to scan again. */
    static void forget(Context c) { stop(); c.getSharedPreferences(PREFS, 0).edit().remove("code").commit(); start(c); }

    static String address(Context c) {
        String ip = PhoneServer.address();
        return ip == null || server == null ? "" : "http://" + ip + ":" + PORT + "/" + c.getSharedPreferences(PREFS, 0).getString("code", "");
    }
    static int connected() { return phones; }

    /* ---------- the Home album ---------- */
    private static Photos album;
    static synchronized Photos album(Context c) { if (album == null) album = new Photos(new File(c.getApplicationContext().getFilesDir(), "photos")); return album; }
    // What a phone asked for, until Greener TV's page picks it up: the album on Home or not, and a photo to show now ("all" for a slideshow).
    private static String wantHome = "", wantShow = "";

    /** Everything the TV's page needs: where the photos are, their names, and what a phone asked for since last time. */
    static synchronized String photos(Context c) {
        try {
            JSONObject o = new JSONObject().put("dir", "file://" + new File(c.getFilesDir(), "photos").getPath() + "/").put("list", new org.json.JSONArray(album(c).list())).put("home", wantHome).put("show", wantShow);
            wantHome = wantShow = ""; return o.toString();
        } catch (org.json.JSONException e) { return "{}"; }
    }
    static void photosHome(Context c, boolean on) { c.getSharedPreferences(PREFS, 0).edit().putBoolean("onHome", on).apply(); }
    private static void photosNews() { MainActivity a = MainActivity.current; if (a != null) a.photosNews(); }

    /* ---------- what's in front ---------- */
    static void front(MainActivity a, boolean in) { if (in) main = a; else if (main == a) main = null; tell(); if (in && !wantShow.isEmpty()) ui.postDelayed(new Runnable() { @Override public void run() { photosNews(); } }, 700); }
    static void keyboard(String kb) { mainKb = kb; ui.post(new Runnable() { @Override public void run() { tell(); } }); }

    /** How Home is set up, to every phone. */
    static void look(String json) { PhoneServer p = server; if (p != null) p.say(json); }

    private static final Object SHOT = new Object();
    /** Home as it looks now, small. Only Greener TV's own window, and only while Home is showing: never a page being typed on. */
    private static byte[] shot() {
        if (Build.VERSION.SDK_INT < 26) return null;
        synchronized (SHOT) {
            final android.graphics.Bitmap b = android.graphics.Bitmap.createBitmap(640, 360, android.graphics.Bitmap.Config.ARGB_8888);
            final java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
            final boolean[] good = { false };
            ui.post(new Runnable() { @Override public void run() {
                final MainActivity a = main;
                if (a == null) { done.countDown(); return; }
                a.homeShowing(new android.webkit.ValueCallback<String>() { @Override public void onReceiveValue(String yes) {
                    if (!"true".equals(yes) || main != a) { done.countDown(); return; }
                    try {
                        android.view.PixelCopy.request(a.getWindow(), b, new android.view.PixelCopy.OnPixelCopyFinishedListener() {
                            @Override public void onPixelCopyFinished(int r) { good[0] = r == android.view.PixelCopy.SUCCESS; done.countDown(); }
                        }, ui);
                    } catch (IllegalArgumentException e) { done.countDown(); }
                } });
            } });
            try { if (!done.await(3, java.util.concurrent.TimeUnit.SECONDS) || !good[0]) return null; } catch (InterruptedException e) { return null; }
            ByteArrayOutputStream o = new ByteArrayOutputStream(); b.compress(android.graphics.Bitmap.CompressFormat.JPEG, 80, o); b.recycle();
            return o.toByteArray();
        }
    }

    private static void tell() {
        String s = main != null ? "{\"at\":\"home\"" + (mainKb.isEmpty() ? "" : ",\"kb\":" + mainKb) + "}" : site != null && !siteState.isEmpty() ? siteState : "{\"at\":\"app\"}";
        if (s.equals(last)) return;
        last = s;
        PhoneServer p = server; if (p != null) p.say(s);
    }

    private static final Messenger desk = new Messenger(new Handler(Looper.getMainLooper()) {
        @Override public void handleMessage(Message m) {
            if (m.what == FRONT) { if (m.arg1 == 1) site = m.replyTo; else if (m.replyTo != null && m.replyTo.equals(site)) { site = null; siteState = ""; } }
            else if (m.what == STATE) siteState = m.getData().getString("s", "");
            tell();
        }
    });
    @Override public IBinder onBind(Intent i) { return desk.getBinder(); }

    /* ---------- a phone's presses ---------- */
    private static void act(String json) {
        try {
            JSONObject m = new JSONObject(json);
            String t = m.optString("t"), k = m.optString("k");
            if (t.equals("open")) {
                String u = m.optString("v").trim();
                if (!u.matches("(?i)https?://.+")) u = "https://" + u;
                if (!u.matches("(?i)https?://[^\\s/]+\\.[^\\s]+")) return;
                m.put("v", u);
            }
            if (t.equals("album")) { synchronized (PhoneLink.class) { wantHome = m.optBoolean("v") ? "1" : "0"; } photosHome(app, m.optBoolean("v")); photosNews(); return; }
            if (t.equals("show")) {
                synchronized (PhoneLink.class) { wantShow = m.optString("v"); }
                if (main != null) photosNews(); else app.startActivity(new Intent(app, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT));
                return;
            }
            if (main != null) { main.phone(m); return; }
            if (t.equals("yours")) return;      // only while Greener TV is on screen
            if (k.equals("hold")) { k = "ok"; m.put("k", k); }      // websites have nothing to hold for
            if (site != null) {
                Message x = Message.obtain(null, DO); Bundle b = new Bundle(); b.putString("m", m.toString()); x.setData(b);
                try { site.send(x); return; } catch (RemoteException e) { site = null; tell(); }
            }
            if (t.equals("open")) { app.startActivity(new Intent(app, SiteActivity.class).putExtra("url", m.getString("v")).putExtra("name", "").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return; }
            if (!t.equals("key")) return;
            if (k.equals("home")) app.startActivity(new Intent(app, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT));
            else if (k.equals("back")) { HomeWatcher w = HomeWatcher.self; if (w != null) w.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK); }
            else {
                int c = code(k);
                if (c != KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE && c != KeyEvent.KEYCODE_MEDIA_REWIND && c != KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) return;
                android.media.AudioManager a = (android.media.AudioManager) app.getSystemService(AUDIO_SERVICE);
                a.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, c)); a.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, c));
            }
        } catch (Exception e) { android.util.Log.w("AuroraPhone", "press ignored: " + e.getClass().getSimpleName()); }
    }

    static int code(String k) {
        switch (k) {
            case "up": return KeyEvent.KEYCODE_DPAD_UP; case "down": return KeyEvent.KEYCODE_DPAD_DOWN;
            case "left": return KeyEvent.KEYCODE_DPAD_LEFT; case "right": return KeyEvent.KEYCODE_DPAD_RIGHT;
            case "ok": return KeyEvent.KEYCODE_DPAD_CENTER; case "back": return KeyEvent.KEYCODE_BACK; case "menu": return KeyEvent.KEYCODE_MENU;
            case "play": return KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE; case "rew": return KeyEvent.KEYCODE_MEDIA_REWIND; case "ff": return KeyEvent.KEYCODE_MEDIA_FAST_FORWARD;
            default: return 0;
        }
    }

    /** One whole press of a button, down then up, as the remote sends it. */
    static void press(android.app.Activity a, String k) {
        if (k.equals("hold")) { hold(a); return; }
        int c = code(k); if (c == 0) return;
        long now = SystemClock.uptimeMillis();
        for (int up = 0; up < 2; up++) a.dispatchKeyEvent(new KeyEvent(now, SystemClock.uptimeMillis(), up == 0 ? KeyEvent.ACTION_DOWN : KeyEvent.ACTION_UP, c, 0, 0, android.view.KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, android.view.InputDevice.SOURCE_KEYBOARD));
    }

    /** OK held down: the remote sends it again while it's held, then lets go. The gaps let the page see each one in turn. */
    private static void hold(final android.app.Activity a) {
        final long now = SystemClock.uptimeMillis();
        for (int i = 0; i < 3; i++) {
            final int n = i;
            ui.postDelayed(new Runnable() { @Override public void run() {
                if (a.isFinishing()) return;
                a.dispatchKeyEvent(new KeyEvent(now, SystemClock.uptimeMillis(), n == 2 ? KeyEvent.ACTION_UP : KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER, n == 1 ? 1 : 0, 0,
                        android.view.KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, android.view.InputDevice.SOURCE_KEYBOARD));
            } }, n * 150);
        }
    }
}

package com.greener.aurora;

import android.app.Notification;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Continue watching. Two things Android only shares with an app that has "notification access":
 *  - what is playing: an app's media session says how far in you are, and sometimes the title;
 *  - the rows of films and series that apps such as Netflix and iPlayer offer the TV's home screen
 *    (Android delivers those as notifications marked "recommendation").
 * Any other kind of notification is skipped without being read. Nothing here leaves the TV.
 * Needs access granted once over ADB; without it Greener TV still works, it just knows less.
 */
public class Watching extends NotificationListenerService {
    static volatile Watching self = null;
    private static final String PREFS = "watching";
    private static final int KEEP = 40;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<Object, Track> tracks = new HashMap<>();
    private MediaSessionManager manager;
    private boolean ticking = false;

    /* ---------- what's playing ---------- */
    private final MediaSessionManager.OnActiveSessionsChangedListener changed = new MediaSessionManager.OnActiveSessionsChangedListener() {
        @Override public void onActiveSessionsChanged(List<MediaController> list) { follow(list); }
    };
    private final Runnable tick = new Runnable() { @Override public void run() {
        ticking = false;
        boolean any = false;
        for (Track t : tracks.values()) if (t.since > 0) { t.count(); any = true; }
        if (any) startTick();
    } };
    private void startTick() { if (!ticking) { ticking = true; main.postDelayed(tick, 30000); } }

    @Override public void onListenerConnected() {
        self = this;
        try {
            manager = (MediaSessionManager) getSystemService(Context.MEDIA_SESSION_SERVICE);
            ComponentName me = new ComponentName(this, Watching.class);
            manager.addOnActiveSessionsChangedListener(changed, me, main);
            follow(manager.getActiveSessions(me));
        } catch (Exception ignored) { }
    }
    @Override public void onListenerDisconnected() { stop(); }
    @Override public void onDestroy() { stop(); super.onDestroy(); }
    private void stop() {
        self = null;
        main.removeCallbacks(tick); ticking = false;
        try { if (manager != null) manager.removeOnActiveSessionsChangedListener(changed); } catch (Exception ignored) { }
        for (Track t : new ArrayList<>(tracks.values())) t.end();
        tracks.clear();
    }

    private void follow(List<MediaController> list) {
        Set<Object> now = new HashSet<>();
        if (list != null) for (MediaController c : list) {
            Object k = c.getSessionToken();
            now.add(k);
            if (tracks.containsKey(k) || getPackageName().equals(c.getPackageName())) continue;
            if (getPackageManager().getLeanbackLaunchIntentForPackage(c.getPackageName()) == null) continue;     // Alexa and other background voices
            Track t = new Track(c);
            tracks.put(k, t);
            c.registerCallback(t, main);
            t.state(c.getPlaybackState());
        }
        for (Object k : new ArrayList<>(tracks.keySet())) if (!now.contains(k)) tracks.remove(k).end();
    }

    private static String text(MediaMetadata m, String key) { CharSequence s = m == null ? null : m.getText(key); return s == null ? "" : s.toString().trim(); }

    private final class Track extends MediaController.Callback {
        final MediaController c;
        PlaybackState last;
        JSONObject rec;            // the visit being recorded
        long since = 0;            // when the current stretch of playing began (0: not playing)
        Track(MediaController c) { this.c = c; }

        long position(PlaybackState s) {
            if (s == null) return 0;
            long p = s.getPosition();
            if (s.getState() == PlaybackState.STATE_PLAYING && s.getLastPositionUpdateTime() > 0) p += (long) ((SystemClock.elapsedRealtime() - s.getLastPositionUpdateTime()) * s.getPlaybackSpeed());
            return Math.max(0, p);
        }
        void begin() {
            rec = new JSONObject();
            try { rec.put("pkg", c.getPackageName()).put("start", System.currentTimeMillis()).put("played", 0).put("title", ""); } catch (JSONException ignored) { }
            describe(c.getMetadata());
        }
        void describe(MediaMetadata m) {
            if (m == null || rec == null) return;
            String title = text(m, MediaMetadata.METADATA_KEY_DISPLAY_TITLE);
            if (title.isEmpty()) title = text(m, MediaMetadata.METADATA_KEY_TITLE);
            String sub = text(m, MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE);
            if (sub.isEmpty()) sub = text(m, MediaMetadata.METADATA_KEY_ARTIST);
            String art = text(m, MediaMetadata.METADATA_KEY_ART_URI);
            if (art.isEmpty()) art = text(m, MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI);
            try {
                if (!title.isEmpty()) rec.put("title", title).put("sub", sub);
                if (art.startsWith("https://")) rec.put("art", art);
                long d = m.getLong(MediaMetadata.METADATA_KEY_DURATION);
                if (d > 0) rec.put("dur", d);
            } catch (JSONException ignored) { }
        }
        /** Adds the time played so far and notes the position. */
        void count() {
            if (rec == null) return;
            long now = SystemClock.elapsedRealtime();
            try {
                if (since > 0) { rec.put("played", rec.optLong("played") + now - since); since = now; }
                long p = position(last);
                if (p > 0) rec.put("pos", p);
                rec.put("at", System.currentTimeMillis());
            } catch (JSONException ignored) { }
            save(rec);
        }
        void state(PlaybackState s) {
            int st = s == null ? PlaybackState.STATE_NONE : s.getState();
            boolean playing = st == PlaybackState.STATE_PLAYING;
            if (since > 0) count();                                   // up to this moment, by the old state
            if (st == PlaybackState.STATE_NONE || st == PlaybackState.STATE_STOPPED || st == PlaybackState.STATE_ERROR) { since = 0; rec = null; last = null; return; }
            last = s;
            if (playing) {
                if (rec == null) begin();
                if (since == 0) since = SystemClock.elapsedRealtime();
                startTick();
            } else if (since > 0) { count(); since = 0; }
        }
        void end() { if (since > 0) count(); since = 0; rec = null; try { c.unregisterCallback(this); } catch (Exception ignored) { } }

        @Override public void onPlaybackStateChanged(PlaybackState s) { state(s); }
        @Override public void onMetadataChanged(MediaMetadata m) {
            if (rec == null) return;
            String had = rec.optString("title"), next = text(m, MediaMetadata.METADATA_KEY_DISPLAY_TITLE);
            if (next.isEmpty()) next = text(m, MediaMetadata.METADATA_KEY_TITLE);
            if (!had.isEmpty() && !next.isEmpty() && !had.equals(next)) { count(); begin(); if (since > 0) since = SystemClock.elapsedRealtime(); }     // the next episode, or another film
            else describe(m);
        }
        @Override public void onSessionDestroyed() { end(); tracks.values().remove(this); }
    }

    /** Keeps the latest visits on this TV, so they survive a restart. */
    private void save(JSONObject rec) {
        if (rec.optLong("played") < 60000) return;                    // a trailer or a quick look
        SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
        JSONArray out = new JSONArray();
        try {
            JSONArray old = new JSONArray(p.getString("log", "[]"));
            for (int i = Math.max(0, old.length() - KEEP); i < old.length(); i++) {
                JSONObject o = old.getJSONObject(i);
                if (o.optLong("start") != rec.optLong("start") || !o.optString("pkg").equals(rec.optString("pkg"))) out.put(o);
            }
        } catch (JSONException ignored) { }
        out.put(rec);
        p.edit().putString("log", out.toString()).apply();
    }
    static String log(Context c) { return c.getSharedPreferences(PREFS, MODE_PRIVATE).getString("log", "[]"); }
    static void clear(Context c) { c.getSharedPreferences(PREFS, MODE_PRIVATE).edit().remove("log").apply(); }

    /* ---------- the apps' own rows ---------- */
    private static boolean isRow(StatusBarNotification n) { return n != null && Notification.CATEGORY_RECOMMENDATION.equals(n.getNotification().category); }

    /** { package: [ { key, title, text, img, p, max, group } ] } for the packages asked for. Slow (pictures): call off the main thread. */
    static String rows(Set<String> pkgs) {
        Watching w = self;
        JSONObject all = new JSONObject();
        if (w == null) return "{}";
        try {
            File dir = new File(w.getCacheDir(), "rows");
            dir.mkdirs();
            Set<String> used = new HashSet<>();
            StatusBarNotification[] list = w.getActiveNotifications();
            if (list != null) for (StatusBarNotification n : list) {
                if (!isRow(n) || !pkgs.contains(n.getPackageName())) continue;
                Bundle x = n.getNotification().extras;
                CharSequence title = x.getCharSequence(Notification.EXTRA_TITLE), text = x.getCharSequence(Notification.EXTRA_TEXT);
                if (title == null || title.length() == 0) continue;
                String img = x.getString("android.backgroundImageUri", "");
                if (!img.startsWith("https://")) img = w.picture(dir, n, title.toString(), used);
                JSONArray a = all.optJSONArray(n.getPackageName());
                if (a == null) all.put(n.getPackageName(), a = new JSONArray());
                a.put(new JSONObject().put("key", n.getKey()).put("title", title.toString()).put("text", text == null ? "" : text.toString()).put("img", img)
                        .put("p", x.getInt(Notification.EXTRA_PROGRESS, 0)).put("max", x.getInt(Notification.EXTRA_PROGRESS_MAX, 0))
                        .put("group", String.valueOf(n.getNotification().getGroup())).put("at", n.getPostTime()));
            }
            File[] have = dir.listFiles();
            if (have != null) for (File f : have) if (!used.contains(f.getName())) f.delete();
        } catch (Exception ignored) { }
        return all.toString();
    }
    private String picture(File dir, StatusBarNotification n, String title, Set<String> used) {
        String name = Integer.toHexString((n.getKey() + title).hashCode()) + ".jpg";
        File f = new File(dir, name);
        try {
            if (!f.exists()) {
                Object o = n.getNotification().extras.getParcelable(Notification.EXTRA_LARGE_ICON);
                Bitmap b = o instanceof Bitmap ? (Bitmap) o : null;
                if (b == null && android.os.Build.VERSION.SDK_INT >= 23 && o instanceof android.graphics.drawable.Icon) {
                    Drawable d = ((android.graphics.drawable.Icon) o).loadDrawable(this);
                    if (d == null || d.getIntrinsicWidth() <= 0) return "";
                    b = Bitmap.createBitmap(d.getIntrinsicWidth(), d.getIntrinsicHeight(), Bitmap.Config.ARGB_8888);
                    d.setBounds(0, 0, b.getWidth(), b.getHeight()); d.draw(new Canvas(b));
                }
                if (b == null) return "";
                FileOutputStream out = new FileOutputStream(f);
                try { b.compress(Bitmap.CompressFormat.JPEG, 85, out); } finally { out.close(); }
            }
            used.add(name);
            return "file://" + f.getAbsolutePath();
        } catch (Exception e) { f.delete(); return ""; }
    }
    /** Opens one of those titles in its own app. */
    static boolean open(String key) {
        Watching w = self;
        if (w == null) return false;
        try {
            StatusBarNotification[] l = w.getActiveNotifications(new String[] { key });
            if (l == null || l.length == 0 || !isRow(l[0]) || l[0].getNotification().contentIntent == null) return false;
            l[0].getNotification().contentIntent.send();
            return true;
        } catch (Exception e) { return false; }
    }
}

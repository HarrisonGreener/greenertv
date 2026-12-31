package com.greener.aurora;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityEvent;

/**
 * Makes Aurora the home screen in practice. Fire OS doesn't let another app be the default home,
 * so this watches which screen is in front: whenever Amazon's home screen appears (Home button,
 * Back out of an app, start-up, waking the stick), Aurora is brought straight back over it.
 * It only reads which app is in front; it never reads what's on screen.
 * Turn it off in Aurora › Settings › Home Screen, or in Fire TV's Accessibility settings.
 */
public class HomeWatcher extends AccessibilityService {
    static final String PREFS = "aurora", KEY_ON = "takeover";
    private static final String[] AMAZON_HOME = { "com.amazon.tv.launcher", "com.amazon.firehomestarter", "com.amazon.tv.leanbacklauncher" };
    private long lastLaunch = 0;
    /** Amazon's own Settings page is part of its home app: while it's open, leave it alone. */
    private boolean inSettings = false;
    /** Set just before Greener TV opens Fire TV's settings, which pass through Amazon's home on the way. */
    static volatile long openingSettings = 0;
    /** True while Fire OS actually has the watcher running (Watchdog checks this). */
    static volatile boolean alive = false;
    /** The running watcher, for the sleep timer. */
    static volatile HomeWatcher self = null;

    /** Puts the Fire TV to sleep (as Home > Sleep does). False if the watcher isn't running. */
    static boolean sleepNow() {
        HomeWatcher s = self;
        if (s == null || android.os.Build.VERSION.SDK_INT < 28) return false;
        return s.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN);
    }

    /** Once, on updating to 3.1: Home goes back to Aurora (it had been switched to Amazon's screen). */
    static void resetOnce(Context c) {
        android.content.SharedPreferences p = c.getSharedPreferences(PREFS, MODE_PRIVATE);
        if (!p.getBoolean("reset31", false)) p.edit().putBoolean(KEY_ON, true).putBoolean("reset31", true).commit();
    }

    static boolean enabled(Context c) { return c.getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(KEY_ON, true); }
    static void setEnabled(Context c, boolean on) { c.getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_ON, on).apply(); }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent e) {
        int type = e.getEventType();
        if (e.getPackageName() == null) return;
        if (type != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && type != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED && type != AccessibilityEvent.TYPE_VIEW_FOCUSED) return;
        String pkg = e.getPackageName().toString();
        if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            String cls = String.valueOf(e.getClassName());
            if (cls.endsWith(".MainSettingsActivity")) { inSettings = true; openingSettings = 0; }
            else if (cls.contains(".HomeActivity") || pkg.equals(getPackageName())) inSettings = false;
        }
        boolean amazonHome = false;
        for (String h : AMAZON_HOME) if (h.equals(pkg)) amazonHome = true;
        if (!amazonHome || !enabled(this)) return;
        if (inSettings || SystemClock.uptimeMillis() - openingSettings < 3000) return;
        android.util.Log.i("AuroraHome", "Amazon home seen (event " + type + "), bringing Aurora back");
        long now = SystemClock.uptimeMillis();
        if (now - lastLaunch < 1500) return;          // one jump per visit, never a loop
        lastLaunch = now;
        try {
            startActivity(new Intent(this, MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT | Intent.FLAG_ACTIVITY_NO_ANIMATION)
                    .putExtra("home", true));
        } catch (Exception ignored) { }
    }

    /** Fire OS starts this watcher early in start-up, well before its "boot finished" message: open Aurora
     *  straight away instead of waiting for Amazon's home screen to change again (which took about a minute). */
    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        alive = true;
        self = this;
        resetOnce(this);
        PhoneLink.start(this);
        android.util.Log.i("AuroraHome", "watcher connected");
        if (!enabled(this)) return;
        lastLaunch = SystemClock.uptimeMillis();
        try {
            startActivity(new Intent(this, MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT | Intent.FLAG_ACTIVITY_NO_ANIMATION)
                    .putExtra("home", true));
        } catch (Exception ignored) { }
    }

    @Override public boolean onUnbind(Intent i) { alive = false; self = null; return super.onUnbind(i); }
    @Override public void onDestroy() { alive = false; self = null; super.onDestroy(); }
    @Override public void onInterrupt() { }
}

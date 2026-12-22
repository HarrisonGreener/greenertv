package com.greener.aurora;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.AudioManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.widget.Toast;

/**
 * Sleep timer: after the chosen time, pauses whatever is playing (radio, Netflix, iPlayer...), comes back to
 * Aurora and puts the Fire TV to sleep, which also turns the TV off over HDMI. One minute before, a note says so.
 * Fire OS's alarm clock wakes this up, so it works whichever app is in front.
 */
public class SleepTimer extends BroadcastReceiver {
    static final String SLEEP = "com.greener.aurora.SLEEP", WARN = "com.greener.aurora.SLEEP_WARN";
    private static final String KEY = "sleepAt";

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences(HomeWatcher.PREFS, Context.MODE_PRIVATE); }

    /** When the Fire TV will go to sleep (ms since 1970), or 0 if the timer is off. */
    static long endsAt(Context c) {
        long t = prefs(c).getLong(KEY, 0);
        return t > System.currentTimeMillis() ? t : 0;
    }

    private static PendingIntent pending(Context c, String action, int code) {
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getBroadcast(c, code, new Intent(c, SleepTimer.class).setAction(action), flags);
    }

    private static void at(AlarmManager am, long when, PendingIntent p) {
        if (Build.VERSION.SDK_INT >= 23) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, when, p);
        else am.setExact(AlarmManager.RTC_WAKEUP, when, p);
    }

    /** Start the timer for this many minutes, or turn it off with 0. Returns when it ends. */
    static long set(Context ctx, int minutes) {
        Context c = ctx.getApplicationContext();
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        PendingIntent sleep = pending(c, SLEEP, 41), warn = pending(c, WARN, 42);
        am.cancel(sleep); am.cancel(warn);
        if (minutes <= 0) { prefs(c).edit().remove(KEY).apply(); return 0; }
        long when = System.currentTimeMillis() + minutes * 60000L;
        prefs(c).edit().putLong(KEY, when).apply();
        at(am, when, sleep);
        if (minutes >= 2) at(am, when - 60000L, warn);
        return when;
    }

    @Override
    public void onReceive(Context ctx, Intent intent) {
        final Context c = ctx.getApplicationContext();
        String a = intent.getAction();
        if (WARN.equals(a)) {
            if (endsAt(c) > 0) Toast.makeText(c, "Sleep timer: the TV turns off in 1 minute", Toast.LENGTH_LONG).show();
            return;
        }
        if (SLEEP.equals(a) || "com.greener.aurora.SLEEP_NOW".equals(a)) {
            prefs(c).edit().remove(KEY).apply();
            goToSleep(c);
        }
    }

    static void goToSleep(final Context c) {
        android.util.Log.i("AuroraSleep", "sleep timer finished");
        // Pause whatever is playing, Aurora's radio included.
        MainActivity m = MainActivity.current;
        if (m != null) m.goodnight();
        try {
            AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
            long t = SystemClock.uptimeMillis();
            am.dispatchMediaKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PAUSE, 0));
            am.dispatchMediaKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PAUSE, 0));
        } catch (Exception ignored) { }
        // Back to Aurora, so waking up starts on Home rather than half way through a programme.
        try {
            c.startActivity(new Intent(c, MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT | Intent.FLAG_ACTIVITY_NO_ANIMATION)
                    .putExtra("sleep", true));
        } catch (Exception ignored) { }
        // Then sleep: the same as holding Home and choosing Sleep.
        new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
            @Override public void run() { if (!HomeWatcher.sleepNow()) android.util.Log.w("AuroraSleep", "watcher off: Fire TV will sleep on its own timer"); }
        }, 2500);
    }
}

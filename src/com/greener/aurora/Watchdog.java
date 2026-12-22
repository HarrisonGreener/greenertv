package com.greener.aurora;

import android.content.Context;
import android.content.pm.PackageManager;
import android.provider.Settings;

/**
 * Fire OS switches third-party accessibility services off after an app update or some restarts,
 * which would stop Aurora coming back over Amazon's home screen. If Aurora has been given
 * WRITE_SECURE_SETTINGS (granted once over ADB), it switches its own watcher back on.
 * It only ever adds Aurora's watcher; any other accessibility service already on is kept.
 */
final class Watchdog {
    private Watchdog() { }

    static void ensure(Context c) {
        try {
            if (!HomeWatcher.enabled(c)) return;                       // you chose Amazon's home screen
            if (c.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") != PackageManager.PERMISSION_GRANTED) return;
            String me = c.getPackageName() + "/" + HomeWatcher.class.getName();
            String on = Settings.Secure.getString(c.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (on != null && on.contains(c.getPackageName() + "/")) return;
            String value = (on == null || on.isEmpty() || on.equals("null")) ? me : on + ":" + me;
            Settings.Secure.putString(c.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, value);
            Settings.Secure.putInt(c.getContentResolver(), Settings.Secure.ACCESSIBILITY_ENABLED, 1);
        } catch (Exception ignored) { }
    }

    /**
     * Fire OS can also leave the watcher listed as on while no longer running it (seen after reinstalls),
     * so the Home button stops bringing Aurora back. A few seconds after Aurora starts, check that the
     * watcher really is running; if not, switch it off and on again, which makes Fire OS start it afresh.
     */
    static void check(Context ctx) {
        final Context c = ctx.getApplicationContext();
        final android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
        h.postDelayed(new Runnable() { @Override public void run() {
            try {
                if (HomeWatcher.alive || !HomeWatcher.enabled(c)) return;
                if (c.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") != PackageManager.PERMISSION_GRANTED) return;
                final String me = c.getPackageName() + "/" + HomeWatcher.class.getName();
                String on = Settings.Secure.getString(c.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
                StringBuilder others = new StringBuilder();
                if (on != null) for (String s : on.split(":")) if (!s.isEmpty() && !s.equals("null") && !s.startsWith(c.getPackageName() + "/")) { if (others.length() > 0) others.append(':'); others.append(s); }
                final String rest = others.toString();
                android.util.Log.i("AuroraHome", "Home watcher listed but not running: restarting it");
                if (rest.isEmpty()) Settings.Secure.putString(c.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, "");
                else Settings.Secure.putString(c.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, rest);
                h.postDelayed(new Runnable() { @Override public void run() {
                    try {
                        Settings.Secure.putString(c.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, rest.isEmpty() ? me : rest + ":" + me);
                        Settings.Secure.putInt(c.getContentResolver(), Settings.Secure.ACCESSIBILITY_ENABLED, 1);
                    } catch (Exception ignored) { }
                } }, 900);
            } catch (Exception ignored) { }
        } }, 4000);
    }
}

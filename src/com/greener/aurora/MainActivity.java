package com.greener.aurora;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Base64;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Aurora for Fire TV: a full-screen home screen. The interface is the web page in assets/,
 * shown in a WebView; this class gives it the list of installed apps and opens them.
 */
public class MainActivity extends Activity {

    private WebView web;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<String, String> artCache = new HashMap<>();

    // ---------- radio ----------
    // Live radio plays here, in Aurora itself, so it carries on over Home, the TV guide and the screensaver.
    // Another app wanting the sound (a video, Alexa) stops it.
    private android.media.MediaPlayer radio;
    private String radioUrl;
    private android.media.AudioFocusRequest radioFocus;

    private void radioState(final String s) {
        main.post(new Runnable() { @Override public void run() {
            if (web != null) web.evaluateJavascript("window.auroraRadio && auroraRadio('" + s + "')", null);
        } });
    }

    private void stopRadio(boolean tell) {
        if (radio != null) { try { radio.reset(); } catch (Exception ignored) { } try { radio.release(); } catch (Exception ignored) { } radio = null; }
        if (radioFocus != null && Build.VERSION.SDK_INT >= 26) {
            ((android.media.AudioManager) getSystemService(AUDIO_SERVICE)).abandonAudioFocusRequest(radioFocus);
            radioFocus = null;
        }
        if (radioUrl != null && tell) radioState("stopped");
        radioUrl = null;
    }

    private void startRadio(String url) {
        stopRadio(false);
        radioUrl = url;
        android.media.AudioAttributes attrs = new android.media.AudioAttributes.Builder()
                .setUsage(android.media.AudioAttributes.USAGE_MEDIA).setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC).build();
        if (Build.VERSION.SDK_INT >= 26) {
            radioFocus = new android.media.AudioFocusRequest.Builder(android.media.AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(attrs)
                    .setOnAudioFocusChangeListener(new android.media.AudioManager.OnAudioFocusChangeListener() {
                        @Override public void onAudioFocusChange(int change) {
                            if (change == android.media.AudioManager.AUDIOFOCUS_LOSS) main.post(new Runnable() { @Override public void run() { stopRadio(true); } });
                        }
                    }).build();
            ((android.media.AudioManager) getSystemService(AUDIO_SERVICE)).requestAudioFocus(radioFocus);
        }
        final android.media.MediaPlayer mp = new android.media.MediaPlayer();
        radio = mp;
        try {
            mp.setAudioAttributes(attrs);
            Map<String, String> h = new HashMap<>();
            h.put("User-Agent", "Mozilla/5.0 (Linux; Android 11; AFTKRT) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36");
            mp.setDataSource(this, Uri.parse(url), h);
        } catch (Exception e) { android.util.Log.w("AuroraRadio", "bad stream " + url + ": " + e); stopRadio(false); radioState("error"); return; }
        mp.setOnPreparedListener(new android.media.MediaPlayer.OnPreparedListener() {
            @Override public void onPrepared(android.media.MediaPlayer p) { if (radio != p) return; p.start(); radioState("playing"); }
        });
        mp.setOnInfoListener(new android.media.MediaPlayer.OnInfoListener() {
            @Override public boolean onInfo(android.media.MediaPlayer p, int what, int extra) {
                if (radio != p) return false;
                if (what == android.media.MediaPlayer.MEDIA_INFO_BUFFERING_START) radioState("loading");
                else if (what == android.media.MediaPlayer.MEDIA_INFO_BUFFERING_END) radioState("playing");
                return false;
            }
        });
        mp.setOnErrorListener(new android.media.MediaPlayer.OnErrorListener() {
            @Override public boolean onError(android.media.MediaPlayer p, int what, int extra) {
                if (radio != p) return true;
                android.util.Log.w("AuroraRadio", "error " + what + "/" + extra + " on " + radioUrl);
                stopRadio(false); radioState("error"); return true;
            }
        });
        // A live stream that ends has dropped: tune in again once.
        mp.setOnCompletionListener(new android.media.MediaPlayer.OnCompletionListener() {
            @Override public void onCompletion(android.media.MediaPlayer p) { if (radio == p && radioUrl != null) { final String u = radioUrl; main.postDelayed(new Runnable() { @Override public void run() { if (u.equals(radioUrl)) startRadio(u); } }, 1500); } }
        });
        mp.prepareAsync();
    }

    @Override
    protected void onDestroy() { stopRadio(false); if (current == this) current = null; super.onDestroy(); }

    /** The open Aurora screen, for the sleep timer. */
    static volatile MainActivity current = null;
    /** True from the sleep timer finishing until the next button press: lets the screen go off. */
    private boolean sleeping = false;

    /** Sleep timer finished: stop the radio, let the screen turn off, and show Goodnight. */
    void goodnight() {
        main.post(new Runnable() { @Override public void run() {
            sleeping = true;
            stopRadio(true);
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            if (web != null) web.evaluateJavascript("window.auroraGoodnight && auroraGoodnight()", null);
        } });
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        current = this;
        // Aurora has its own keyboard; Fire TV's never shows over it.
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON | WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM);
        if (Build.VERSION.SDK_INT >= 19) WebView.setWebContentsDebuggingEnabled(false);
        // The ad blocker lives in the website screen's own process (":site"), so its lists only use memory
        // while a website is open and Aurora's Home stays light.

        web = new WebView(this);
        web.setBackgroundColor(0xFF111215);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(true);
        if (Build.VERSION.SDK_INT >= 16) s.setAllowFileAccessFromFileURLs(true);
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, String url) {
                return !url.startsWith("file:///android_asset/");   // never navigate away from Aurora
            }
            // Fire OS took the page's memory back while Aurora was hidden: rebuild Home instead of crashing.
            @Override public boolean onRenderProcessGone(WebView v, android.webkit.RenderProcessGoneDetail d) {
                if (web != null) { ((android.view.ViewGroup) web.getParent()).removeView(web); web.destroy(); web = null; }
                recreate();
                return true;
            }
        });
        web.setWebChromeClient(new WebChromeClient());
        web.addJavascriptInterface(new Bridge(), "AuroraNative");
        web.setFocusable(true);
        web.setFocusableInTouchMode(true);
        setContentView(web);
        web.requestFocus();
        web.loadUrl("file:///android_asset/index.html");
        hideSystemUi();
    }

    private Bundle fade() {
        return android.app.ActivityOptions.makeCustomAnimation(this, android.R.anim.fade_in, android.R.anim.fade_out).toBundle();
    }

    private void hideSystemUi() {
        View d = getWindow().getDecorView();
        d.setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
    }

    /** Behind another app: stop all of Aurora's timers and animations (zero CPU), and let Fire OS
     *  reclaim the page's renderer memory first if the app in front needs it. */
    @Override
    protected void onPause() {
        super.onPause();
        // Pause as soon as anything covers Home, including the see-through website screen (which never
        // stops this activity): otherwise Home's clock, animations and idle gallery keep running behind a video.
        sleepWeb();
    }

    @Override
    protected void onStop() {
        super.onStop();
        sleepWeb();
    }

    private void sleepWeb() {
        if (web == null) return;
        web.onPause();
        web.pauseTimers();
        if (Build.VERSION.SDK_INT >= 26) web.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_WAIVED, true);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (web != null) {
            if (Build.VERSION.SDK_INT >= 26) web.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false);
            web.resumeTimers();
            web.onResume();
        }
        HomeWatcher.resetOnce(this);
        Watchdog.ensure(this);
        Watchdog.check(this);
        // Back on Home: nothing else is on screen, so close the apps left running behind (Netflix alone
        // keeps ~150 MB). A short wait lets the app you just left finish closing its own screen first.
        final android.content.Context app = getApplicationContext();
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(new Runnable() { @Override public void run() {
            new Thread(new Runnable() { @Override public void run() { SiteActivity.freeMemory(app, null); } }).start();
        } }, 2000);
        hideSystemUi();
        if (!sleeping) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (web != null) web.evaluateJavascript("window.auroraResume && auroraResume()", null);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (web == null) return;
        if (intent.getBooleanExtra("sleep", false)) { web.evaluateJavascript("window.auroraGoodnight && auroraGoodnight()", null); return; }
        // Words from the Search box: show the results row.
        String q = intent.getStringExtra("search");
        if (q != null) { web.evaluateJavascript("window.auroraSearch && auroraSearch(" + JSONObject.quote(q) + ")", null); return; }
        // Brought back over Amazon's home screen: back to Aurora's Home, keeping your place on it.
        if (intent.getBooleanExtra("home", false)) web.evaluateJavascript("window.auroraBackHome && auroraBackHome()", null);
        // Opened from the app icon: go back to Aurora's home screen.
        else web.evaluateJavascript("window.auroraHome && auroraHome()", null);
    }

    /** Back steps back inside Aurora; on Aurora's home screen it does nothing. */
    @Override
    public void onBackPressed() {
        web.evaluateJavascript("window.auroraBack ? auroraBack() : false", new ValueCallback<String>() {
            @Override public void onReceiveValue(String handled) { /* stay in Aurora either way */ }
        });
    }

    private boolean okHeld = false;
    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        if (sleeping && e.getAction() == KeyEvent.ACTION_DOWN) { sleeping = false; getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); }
        // Menu (three lines) opens Aurora's settings.
        if (web != null && e.getKeyCode() == KeyEvent.KEYCODE_MENU && e.getAction() == KeyEvent.ACTION_UP) {
            web.evaluateJavascript("window.auroraMenu && auroraMenu()", null);
            return true;
        }
        // OK held down (the remote starts repeating it): tell the page, for "hold OK for details".
        if (web != null && (e.getKeyCode() == KeyEvent.KEYCODE_DPAD_CENTER || e.getKeyCode() == KeyEvent.KEYCODE_ENTER)
                && e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 1) {
            android.util.Log.i("AuroraKeys", "OK held");
            okHeld = true;
            web.evaluateJavascript("window.auroraHold && auroraHold()", null);
            return true;
        }
        // Letting go after a hold: the page must not also see it as a press.
        if (okHeld && (e.getKeyCode() == KeyEvent.KEYCODE_DPAD_CENTER || e.getKeyCode() == KeyEvent.KEYCODE_ENTER) && e.getAction() == KeyEvent.ACTION_UP) {
            okHeld = false;
            if (web != null) web.evaluateJavascript("window.auroraHoldEnd && auroraHoldEnd()", null);
            return true;
        }
        if (web != null && (e.getKeyCode() == KeyEvent.KEYCODE_DPAD_CENTER || e.getKeyCode() == KeyEvent.KEYCODE_ENTER) && e.getRepeatCount() > 1) return true;
        return super.dispatchKeyEvent(e);
    }

    /** One day of the Freeview guide (every channel), from the given midnight. */
    static JSONArray fetchFreeviewDay(String nid, long startSec) throws Exception {
        java.net.HttpURLConnection h = (java.net.HttpURLConnection) new java.net.URL("https://www.freeview.co.uk/api/tv-guide?nid=" + nid + "&start=" + startSec).openConnection();
        h.setConnectTimeout(8000); h.setReadTimeout(20000);
        h.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 11; AFTKRT) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131 Safari/537.36");
        h.setRequestProperty("Accept", "application/json");
        h.setRequestProperty("Referer", "https://www.freeview.co.uk/tv-guide");
        h.setRequestProperty("Origin", "https://www.freeview.co.uk");
        java.io.InputStream in = h.getInputStream();
        ByteArrayOutputStream b = new ByteArrayOutputStream(); byte[] buf = new byte[16384]; int n;
        while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
        in.close();
        return new JSONObject(b.toString("UTF-8")).getJSONObject("data").getJSONArray("programs");
    }

    /** "PT1H30M" -> 90. */
    static long parseIsoMinutes(String d) {
        long m = 0; java.util.regex.Matcher x = java.util.regex.Pattern.compile("(\\d+)([HMS])").matcher(d == null ? "" : d);
        while (x.find()) { long v = Long.parseLong(x.group(1)); char u = x.group(2).charAt(0); m += u == 'H' ? v * 60 : u == 'M' ? v : 0; }
        return m;
    }

    private static String toDataUri(Drawable d, int maxW, int maxH) {
        if (d == null) return "";
        try {
            Bitmap bmp;
            int w = d.getIntrinsicWidth() > 0 ? d.getIntrinsicWidth() : maxW;
            int h = d.getIntrinsicHeight() > 0 ? d.getIntrinsicHeight() : maxH;
            float scale = Math.min(1f, Math.min((float) maxW / w, (float) maxH / h));
            w = Math.max(1, Math.round(w * scale)); h = Math.max(1, Math.round(h * scale));
            if (d instanceof BitmapDrawable && ((BitmapDrawable) d).getBitmap() != null && scale == 1f) {
                bmp = ((BitmapDrawable) d).getBitmap();
            } else {
                bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                Canvas c = new Canvas(bmp);
                d.setBounds(0, 0, w, h);
                d.draw(c);
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out);
            return "data:image/png;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
        } catch (Throwable t) {
            return "";
        }
    }

    /** Called from the page as AuroraNative.method(...). */
    private class Bridge {

        /** Checks whether each website answers, off the main thread, and reports each one back to the page as
            auroraSiteStatus(url, state) with state "up", "down" or "slow". */
        @JavascriptInterface
        public void checkSites(final String json) {
            try {
                final JSONArray urls = new JSONArray(json);
                for (int k = 0; k < urls.length(); k++) {
                    final String url = urls.getString(k);
                    new Thread(new Runnable() { public void run() {
                        String state = "down";
                        long t0 = System.currentTimeMillis();
                        java.net.HttpURLConnection c = null;
                        try {
                            String u = url.matches("(?i)^https?://.*") ? url : "https://" + url;
                            c = (java.net.HttpURLConnection) new java.net.URL(u).openConnection();
                            c.setConnectTimeout(6000); c.setReadTimeout(6000);
                            c.setInstanceFollowRedirects(true);
                            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 11; AFTKRT) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120 Safari/537.36");
                            int code = c.getResponseCode();
                            // 403/503 is often a "checking your browser" page that still opens in a browser: count it as up.
                            if (code < 500 || code == 503) state = System.currentTimeMillis() - t0 > 4000 ? "slow" : "up";
                        } catch (Exception ignored) {
                        } finally { if (c != null) c.disconnect(); }
                        final String js = "window.auroraSiteStatus && auroraSiteStatus(" + JSONObject.quote(url) + "," + JSONObject.quote(state) + ")";
                        new Handler(Looper.getMainLooper()).post(new Runnable() { public void run() { if (web != null) web.evaluateJavascript(js, null); } });
                    } }).start();
                }
            } catch (Exception ignored) { }
        }

        /** Every app that can be opened, as JSON: [{pkg, label, tv}] (tv = has a TV banner). */
        @JavascriptInterface
        public String listApps() {
            PackageManager pm = getPackageManager();
            Map<String, JSONObject> seen = new HashMap<>();
            JSONArray out = new JSONArray();
            String[] cats = { Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER };
            for (String cat : cats) {
                Intent i = new Intent(Intent.ACTION_MAIN).addCategory(cat);
                List<ResolveInfo> list = pm.queryIntentActivities(i, 0);
                for (ResolveInfo r : list) {
                    ActivityInfo a = r.activityInfo;
                    if (a == null || seen.containsKey(a.packageName) || a.packageName.equals(getPackageName())) continue;
                    try {
                        JSONObject o = new JSONObject();
                        o.put("pkg", a.packageName);
                        o.put("label", String.valueOf(r.loadLabel(pm)));
                        o.put("tv", cat.equals(Intent.CATEGORY_LEANBACK_LAUNCHER));
                        seen.put(a.packageName, o);
                        out.put(o);
                    } catch (Exception ignored) { }
                }
            }
            return out.toString();
        }

        /** The app's TV banner (or its icon if it has none), as a data: URI. */
        @JavascriptInterface
        public String appArt(String pkg) {
            synchronized (artCache) { if (artCache.containsKey(pkg)) return artCache.get(pkg); }
            PackageManager pm = getPackageManager();
            String uri = "";
            try {
                Intent i = pm.getLeanbackLaunchIntentForPackage(pkg);
                Drawable d = null;
                if (i != null && i.getComponent() != null) {
                    d = pm.getActivityBanner(i.getComponent());
                }
                if (d == null) d = pm.getApplicationBanner(pkg);
                if (d != null) uri = toDataUri(d, 640, 360);
                else uri = "icon:" + toDataUri(pm.getApplicationIcon(pkg), 256, 256);
            } catch (Exception ignored) { }
            synchronized (artCache) { artCache.put(pkg, uri); }
            return uri;
        }

        @JavascriptInterface
        public boolean launch(final String pkg) {
            PackageManager pm = getPackageManager();
            Intent i = pm.getLeanbackLaunchIntentForPackage(pkg);
            if (i == null) i = pm.getLaunchIntentForPackage(pkg);
            if (i == null) return false;
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            closeOthers(pkg);
            // Cross-fade into the app from Aurora's full-screen tile, instead of Fire TV's slide.
            try { startActivity(i, fade()); return true; } catch (ActivityNotFoundException e) { return false; }
        }

        /** Fire TV's own settings (Display & Sounds, Network, Controllers ...). */
        @JavascriptInterface
        public void openSystemSettings(String which) {
            String action = Settings.ACTION_SETTINGS;
            if ("display".equals(which)) action = Settings.ACTION_DISPLAY_SETTINGS;
            else if ("sound".equals(which)) action = Settings.ACTION_SOUND_SETTINGS;
            else if ("wifi".equals(which)) action = Settings.ACTION_WIFI_SETTINGS;
            else if ("bluetooth".equals(which)) action = Settings.ACTION_BLUETOOTH_SETTINGS;
            else if ("apps".equals(which)) action = Settings.ACTION_APPLICATION_SETTINGS;
            try { startActivity(new Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }
            catch (Exception e) {
                try { startActivity(new Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); } catch (Exception ignored) { }
            }
        }

        /** Fire TV's page for one app (to clear its data, force stop or uninstall it). */
        @JavascriptInterface
        public void openAppInfo(String pkg) {
            try {
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + pkg))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Exception ignored) { }
        }

        @JavascriptInterface
        public String platform() { return "firetv " + Build.MODEL + " android " + Build.VERSION.RELEASE; }

        /** "on", "off", or "needs-access" (the watcher isn't switched on in Fire TV's Accessibility settings). */
        @JavascriptInterface
        public String takeoverState() {
            String on = Settings.Secure.getString(getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (on == null || !on.contains(getPackageName() + "/")) return "needs-access";
            return HomeWatcher.enabled(MainActivity.this) ? "on" : "off";
        }

        @JavascriptInterface
        public void setTakeover(boolean on) { HomeWatcher.setEnabled(MainActivity.this, on); }

        @JavascriptInterface
        public void openAccessibilitySettings() {
            try { startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); } catch (Exception ignored) { }
        }

        /** Open a website from Home, full screen with the ad blocker. */
        @JavascriptInterface
        public void openSite(String url, String name) {
            // No animation: the website screen opens see-through over Aurora's grown tile and fades the page in itself.
            startActivity(new Intent(MainActivity.this, SiteActivity.class).putExtra("url", url).putExtra("name", name),
                    android.app.ActivityOptions.makeCustomAnimation(MainActivity.this, 0, 0).toBundle());
        }

        /** One app at a time: close whatever else is running in the background before an app opens. */
        private void closeOthers(final String keep) {
            new Thread(new Runnable() { @Override public void run() { SiteActivity.freeMemory(getApplicationContext(), keep); } }).start();
        }

        /** Open a website and run a search on it (sitenav.js finds the site's search box). */
        @JavascriptInterface
        public void openSiteSearch(String url, String name, String query) {
            startActivity(new Intent(MainActivity.this, SiteActivity.class).putExtra("url", url).putExtra("name", name).putExtra("search", query),
                    android.app.ActivityOptions.makeCustomAnimation(MainActivity.this, 0, 0).toBundle());
        }

        /** Open an app straight on its search results, via its own search link. False if it has none. */
        @JavascriptInterface
        public boolean searchIn(String pkg, String link) {
            Intent i = new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(link)).setPackage(pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (i.resolveActivity(getPackageManager()) == null) return false;
            closeOthers(pkg);
            try { startActivity(i, fade()); return true; } catch (Exception e) { return false; }
        }

        /** Live channels the broadcaster apps list in Fire TV's guide, each with what's on now (JSON). */
        @JavascriptInterface
        public String liveChannels() {
            JSONArray out = new JSONArray();
            android.database.Cursor c = null;
            try {
                c = getContentResolver().query(android.media.tv.TvContract.Channels.CONTENT_URI,
                    new String[]{ "_id", "display_name", "display_number", "input_id", "package_name", "browsable" }, null, null, null);
                while (c != null && c.moveToNext()) {
                    if ("com.amazon.firebat".equals(c.getString(4))) continue;   // Amazon's own ad-funded channels
                    JSONObject o = new JSONObject();
                    o.put("id", c.getLong(0)); o.put("name", c.getString(1)); o.put("num", c.getString(2));
                    o.put("input", c.getString(3)); o.put("pkg", c.getString(4));
                    out.put(o);
                }
            } catch (Exception e) {
                android.util.Log.w("Aurora", "liveChannels: " + e);
            } finally { if (c != null) c.close(); }
            return out.toString();
        }

        /** Today's Freeview TV guide (run by the UK broadcasters), trimmed to the next few hours,
            handed back as window.auroraGuide(json): { channel title: [[title, start ms, end ms, picture], ...] }. */
        @JavascriptInterface
        public void tvGuide(final String nid) {
            new Thread(new Runnable() { @Override public void run() {
                String js;
                try {
                    java.util.Calendar cal = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("Europe/London"));
                    cal.set(java.util.Calendar.HOUR_OF_DAY, 0); cal.set(java.util.Calendar.MINUTE, 0); cal.set(java.util.Calendar.SECOND, 0); cal.set(java.util.Calendar.MILLISECOND, 0);
                    java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", java.util.Locale.UK);
                    long now = System.currentTimeMillis();
                    // Today and tomorrow, merged per channel in channel-number order, from now on.
                    java.util.LinkedHashMap<String, JSONArray> merged = new java.util.LinkedHashMap<>();
                    java.util.HashMap<String, Long> lastStart = new java.util.HashMap<>();
                    for (int day = 0; day < 2; day++) {
                        JSONArray chans;
                        try { chans = fetchFreeviewDay(nid, cal.getTimeInMillis() / 1000 + day * 86400L); }
                        catch (Exception e) { if (day == 0) throw e; android.util.Log.w("AuroraLive", "guide tomorrow: " + e); break; }
                        for (int i = 0; i < chans.length(); i++) {
                            JSONObject ch = chans.getJSONObject(i); JSONArray ev = ch.optJSONArray("events"); if (ev == null) continue;
                            String title = ch.optString("title");
                            if (title.contains("+1")) continue;                       // repeats an hour later
                            JSONArray keep = merged.get(title); if (keep == null) { keep = new JSONArray(); merged.put(title, keep); }
                            Long last = lastStart.get(title);
                            for (int k = 0; k < ev.length(); k++) {
                                JSONObject e = ev.getJSONObject(k);
                                long st = f.parse(e.getString("start_time")).getTime();
                                long en = st + parseIsoMinutes(e.optString("duration")) * 60000L;
                                if (en <= now || (last != null && st <= last)) continue;   // gone, or already in from the day before
                                keep.put(new JSONArray().put(e.optString("main_title")).put(st).put(en).put(e.optString("image_url", "")));
                                last = st;
                            }
                            if (last != null) lastStart.put(title, last);
                        }
                    }
                    JSONArray out = new JSONArray();      // [[channel title, [[title, start, end, picture], ...]], ...]
                    for (java.util.Map.Entry<String, JSONArray> m : merged.entrySet()) if (m.getValue().length() > 0) out.put(new JSONArray().put(m.getKey()).put(m.getValue()));
                    js = "window.auroraGuide && auroraGuide(" + out.toString() + ")";
                } catch (Exception e) {
                    android.util.Log.w("AuroraLive", "guide: " + e);
                    js = "window.auroraGuide && auroraGuide(null)";
                }
                final String run = js;
                new Handler(Looper.getMainLooper()).post(new Runnable() { public void run() { if (web != null) web.evaluateJavascript(run, null); } });
            } }).start();
        }

        /** A channel's own logo from the guide, as a data URL (or empty). */
        @JavascriptInterface
        public String channelLogo(long id) {
            try (java.io.InputStream in = getContentResolver().openInputStream(android.media.tv.TvContract.buildChannelLogoUri(id))) {
                ByteArrayOutputStream b = new ByteArrayOutputStream(); byte[] buf = new byte[8192]; int n;
                while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
                return "data:image/png;base64," + Base64.encodeToString(b.toByteArray(), Base64.NO_WRAP);
            } catch (Exception e) { return ""; }
        }

        /** Tunes a channel in Fire TV's live player. */
        @JavascriptInterface
        public boolean tuneChannel(long id, String pkg) {
            Intent i = new Intent(Intent.ACTION_VIEW).setDataAndType(android.media.tv.TvContract.buildChannelUri(id), "vnd.android.cursor.item/channel").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (pkg != null && !pkg.isEmpty()) closeOthers(pkg);
            try { startActivity(i, fade()); return true; } catch (Exception e) { return false; }
        }

        /** Opens one film or series in its app from a link to its page (Netflix wants source=30 to accept it). */
        @JavascriptInterface
        public boolean openTitle(String pkg, String link) {
            Intent i = new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(link)).setPackage(pkg)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP).putExtra("source", "30");
            if (i.resolveActivity(getPackageManager()) == null) return false;
            closeOthers(pkg);
            try { startActivity(i, fade()); return true; } catch (Exception e) { return false; }
        }

        /** Play a live radio stream (stops any other). */
        @JavascriptInterface
        public void radioPlay(final String url) { main.post(new Runnable() { @Override public void run() { startRadio(url); } }); }

        /** Stop the radio. */
        @JavascriptInterface
        public void radioStop() { main.post(new Runnable() { @Override public void run() { stopRadio(false); } }); }

        /** The stream playing now, or "" (Aurora's page asks after it restarts). */
        @JavascriptInterface
        public String radioUrl() { return radioUrl == null ? "" : radioUrl; }

        /** The search box where the remote's mic button dictates (Fire TV's own voice typing). */
        @JavascriptInterface
        public void voiceSearch() {
            runOnUiThread(new Runnable() { @Override public void run() {
                startActivity(new Intent(MainActivity.this, SearchActivity.class), fade());
            } });
        }

        /** Whether Aurora is allowed to install apps; if not, opens the Fire TV page that allows it. */
        @JavascriptInterface
        public boolean canInstall(boolean openSettingsIfNot) {
            if (Build.VERSION.SDK_INT < 26) return true;
            boolean ok = getPackageManager().canRequestPackageInstalls();
            if (!ok && openSettingsIfNot) {
                try {
                    startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName()))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                } catch (Exception ignored) { }
            }
            return ok;
        }

        /** Sleep timer: minutes from now (0 turns it off). Returns when it ends, in ms since 1970. */
        @JavascriptInterface
        public String sleepSet(int minutes) { return String.valueOf(SleepTimer.set(MainActivity.this, minutes)); }

        @JavascriptInterface
        public String sleepAt() { return String.valueOf(SleepTimer.endsAt(MainActivity.this)); }

        /** This copy of Aurora's version, for updates. */
        @JavascriptInterface
        public String appVersion() {
            try {
                android.content.pm.PackageInfo p = getPackageManager().getPackageInfo(getPackageName(), 0);
                return new JSONObject().put("code", p.versionCode).put("name", p.versionName).toString();
            } catch (Exception e) { return "{}"; }
        }

        /** Reads the update notice (a small JSON file) at this address; answers with auroraUpdate(ok, text). */
        @JavascriptInterface
        public void checkUpdate(final String address) {
            new Thread(new Runnable() { @Override public void run() {
                String text = null, err = null;
                java.net.HttpURLConnection conn = null;
                try {
                    java.net.URL url = new java.net.URL(address.trim());
                    for (int hops = 0; hops < 6; hops++) {
                        conn = (java.net.HttpURLConnection) url.openConnection();
                        conn.setInstanceFollowRedirects(false);
                        conn.setConnectTimeout(15000); conn.setReadTimeout(20000);
                        conn.setUseCaches(false);
                        conn.setRequestProperty("Cache-Control", "no-cache");
                        conn.setRequestProperty("User-Agent", "Aurora/1.0 (Fire TV)");
                        int code = conn.getResponseCode();
                        if (code >= 300 && code < 400 && conn.getHeaderField("Location") != null) { url = new java.net.URL(url, conn.getHeaderField("Location")); conn.disconnect(); continue; }
                        if (code != 200) { err = "The update address answered " + code; break; }
                        java.io.InputStream in = conn.getInputStream();
                        ByteArrayOutputStream bo = new ByteArrayOutputStream(); byte[] b = new byte[8192]; int n;
                        while ((n = in.read(b)) > 0 && bo.size() < 65536) bo.write(b, 0, n);
                        in.close();
                        text = bo.toString("UTF-8");
                        break;
                    }
                } catch (Exception e) { err = "Couldn't reach the update address"; }
                finally { if (conn != null) conn.disconnect(); }
                final String js = "window.auroraUpdate && auroraUpdate(" + (text != null) + "," + JSONObject.quote(text != null ? text : (err != null ? err : "No answer")) + ")";
                main.post(new Runnable() { @Override public void run() { if (web != null) web.evaluateJavascript(js, null); } });
            } }).start();
        }

        /** Download an app (.apk) from a web address and hand it to Fire TV's installer. */
        @JavascriptInterface
        public void installFromUrl(final String url) {
            new Thread(new Runnable() { @Override public void run() { Installer.install(MainActivity.this, url); } }).start();
        }
    }

    /** Lets the installer report progress to the page: auroraInstall(state, detail). */
    void report(final String state, final String detail) {
        main.post(new Runnable() {
            @Override public void run() {
                if (web == null) return;
                web.evaluateJavascript("window.auroraInstall && auroraInstall(" + JSONObject.quote(state) + "," + JSONObject.quote(detail) + ")", null);
            }
        });
    }
}

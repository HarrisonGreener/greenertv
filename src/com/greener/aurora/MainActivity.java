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
        PhoneLink.start(this);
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
        PhoneLink.front(this, false);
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
        PhoneLink.front(this, true);
        if (web != null) {
            if (Build.VERSION.SDK_INT >= 26) web.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false);
            web.resumeTimers();
            web.onResume();
        }
        HomeWatcher.resetOnce(this);
        Watchdog.ensure(this);
        Watchdog.check(this);
        if (Watching.self == null && Build.VERSION.SDK_INT >= 24) try { android.service.notification.NotificationListenerService.requestRebind(new android.content.ComponentName(this, Watching.class)); } catch (Exception ignored) { }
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
    private volatile boolean keyHeld = false;       // a button is down: playGame waits for it to come up

    /** The Home album changed, or a phone asked to see it. */
    void photosNews() { if (web != null) web.evaluateJavascript("window.auroraPhotos && auroraPhotos()", null); }

    /** A press from the phone remote, while Greener TV is on screen. */
    void phone(JSONObject m) {
        if (web == null) return;
        String t = m.optString("t"), k = m.optString("k");
        if (t.equals("open")) startActivity(new Intent(this, SiteActivity.class).putExtra("url", m.optString("v")).putExtra("name", ""));
        else if (t.equals("key") && k.equals("home")) web.evaluateJavascript("window.auroraHome && auroraHome()", null);
        else if (t.equals("key")) PhoneLink.press(this, k);
        else if (t.equals("yours")) web.evaluateJavascript("window.auroraYours && auroraYours(" + JSONObject.quote(k) + "," + JSONObject.quote(m.optString("v")) + ")", null);
        else if (t.equals("text") || t.equals("enter") || t.equals("kb")) web.evaluateJavascript("window.auroraPhone && auroraPhone(" + JSONObject.quote(t) + "," + JSONObject.quote(m.optString("v")) + ")", null);
    }

    /** Whether Home itself is showing, with nothing open over it (for the small picture on the phone). */
    void homeShowing(ValueCallback<String> then) {
        if (web == null) then.onReceiveValue("false");
        else web.evaluateJavascript("typeof layer !== 'undefined' && layer === 'home'", then);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        keyHeld = e.getAction() == KeyEvent.ACTION_DOWN;
        if (sleeping && e.getAction() == KeyEvent.ACTION_DOWN) { sleeping = false; getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); }
        // Menu (three lines) opens Greener TV's menu.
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

    void toPage(final String js) {
        new Handler(Looper.getMainLooper()).post(new Runnable() { @Override public void run() { if (web != null) web.evaluateJavascript(js, null); } });
    }

    static String readText(String address, int max) throws Exception {
        java.net.HttpURLConnection h = (java.net.HttpURLConnection) new java.net.URL(address).openConnection();
        try {
            h.setConnectTimeout(8000); h.setReadTimeout(12000); h.setRequestProperty("User-Agent", "GreenerTV/6 (Fire TV)");
            java.io.InputStream in = h.getInputStream();
            ByteArrayOutputStream b = new ByteArrayOutputStream(); byte[] buf = new byte[16384]; int n;
            while ((n = in.read(buf)) > 0 && b.size() < max) b.write(buf, 0, n);
            return b.toString("UTF-8");
        } finally { h.disconnect(); }
    }

    static JSONArray iconsOf(String address) throws Exception {
        java.net.URL at = new java.net.URL(address); String html = "";
        for (int hop = 0; hop < 5; hop++) {
            java.net.HttpURLConnection h = (java.net.HttpURLConnection) at.openConnection();
            try {
                h.setConnectTimeout(8000); h.setReadTimeout(8000); h.setInstanceFollowRedirects(false);
                h.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 11; AFTKRT) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120 Safari/537.36");
                int code = h.getResponseCode(); String to = h.getHeaderField("Location");
                if (code >= 300 && code < 400 && to != null) { at = new java.net.URL(at, to); continue; }
                if (code == 200) {
                    java.io.InputStream in = h.getInputStream(); ByteArrayOutputStream b = new ByteArrayOutputStream(); byte[] buf = new byte[16384]; int n;
                    while (b.size() < 600000 && (n = in.read(buf)) > 0) b.write(buf, 0, n);
                    html = b.toString("UTF-8");
                }
                break;
            } finally { h.disconnect(); }
        }
        final java.util.TreeMap<Integer, String> found = new java.util.TreeMap<>(java.util.Collections.<Integer>reverseOrder());
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("<link\\b[^>]*>", java.util.regex.Pattern.CASE_INSENSITIVE).matcher(html); int order = 0;
        while (m.find() && order < 60) {
            String rel = attr(m.group(), "rel").toLowerCase(java.util.Locale.ROOT), href = attr(m.group(), "href").replace("&amp;", "&");
            if (href.isEmpty() || href.startsWith("data:") || !(rel.contains("apple-touch-icon") || rel.equals("icon") || rel.equals("shortcut icon"))) continue;
            java.util.regex.Matcher z = java.util.regex.Pattern.compile("(\\d+)x\\d+").matcher(attr(m.group(), "sizes")); int size = rel.contains("apple") ? 180 : 32;
            while (z.find()) size = Math.max(rel.contains("apple") ? 0 : size, Integer.parseInt(z.group(1).length() > 4 ? "32" : z.group(1)));
            // a home-screen icon fills its square, so it wins over a same-sized favicon
            found.put(size * 200 + (rel.contains("apple") ? 100 : 0) - order++, new java.net.URL(at, href).toString());
        }
        JSONArray out = new JSONArray();
        for (String s : found.values()) if (out.length() < 6) out.put(s);
        return out.put(new java.net.URL(at, "/apple-touch-icon.png").toString()).put(new java.net.URL(at, "/favicon.ico").toString());
    }

    static String attr(String tag, String name) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\b" + name + "\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]+))", java.util.regex.Pattern.CASE_INSENSITIVE).matcher(tag);
        return !m.find() ? "" : (m.group(1) != null ? m.group(1) : m.group(2) != null ? m.group(2) : m.group(3)).trim();
    }

    /** Reads a stream just as far as its first title, then hangs up. */
    static String streamTitle(String address) throws Exception {
        for (int hop = 0; hop < 4; hop++) {
            java.net.HttpURLConnection h = (java.net.HttpURLConnection) new java.net.URL(address).openConnection();
            try {
                h.setConnectTimeout(8000); h.setReadTimeout(8000); h.setInstanceFollowRedirects(false);
                h.setRequestProperty("Icy-MetaData", "1"); h.setRequestProperty("User-Agent", "GreenerTV/6 (Fire TV)");
                int code = h.getResponseCode();
                if (code >= 300 && code < 400 && h.getHeaderField("Location") != null) { address = new java.net.URL(new java.net.URL(address), h.getHeaderField("Location")).toString(); continue; }
                int gap = h.getHeaderFieldInt("icy-metaint", 0);
                if (code != 200 || gap <= 0 || gap > 262144) return "";
                java.io.DataInputStream in = new java.io.DataInputStream(new java.io.BufferedInputStream(h.getInputStream(), 16384));
                in.readFully(new byte[gap]);
                byte[] m = new byte[in.readUnsignedByte() * 16]; in.readFully(m);
                java.util.regex.Matcher x = java.util.regex.Pattern.compile("StreamTitle='(.*?)';").matcher(new String(m, "UTF-8"));
                return x.find() ? x.group(1).trim() : "";
            } finally { h.disconnect(); }
        }
        return "";
    }

    static String coverFor(String title) throws Exception {
        String q = title.replaceAll("(?i)\\b(feat|ft)\\.? .*? - ", " - ").replace(" - ", " ").replaceAll("[&,]", " ");
        JSONArray r = new JSONObject(readText("https://itunes.apple.com/search?country=GB&media=music&entity=song&limit=1&term=" + java.net.URLEncoder.encode(q, "UTF-8"), 1 << 18)).getJSONArray("results");
        return r.length() == 0 ? "" : r.getJSONObject(0).optString("artworkUrl100").replace("100x100bb", "800x800bb");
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

        /** The icons a website offers (biggest first), read from the site itself: auroraIcons(url, [addresses]), or null if it didn't answer. */
        @JavascriptInterface
        public void siteIcons(final String url) {
            new Thread(new Runnable() { @Override public void run() {
                String list = "null";
                try { list = iconsOf(url.matches("(?i)^https?://.*") ? url : "https://" + url).toString(); } catch (Exception e) { android.util.Log.w("AuroraSites", "icon: " + e); }
                toPage("window.auroraIcons && auroraIcons(" + JSONObject.quote(url) + "," + list + ")");
            } }).start();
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
                        String menu = menuName(pm, a.packageName);
                        if (menu != null) o.put("menu", menu).put("logo", menuLogo(pm, a.packageName));
                        seen.put(a.packageName, o);
                        out.put(o);
                    } catch (Exception ignored) { }
                }
            }
            return out.toString();
        }

        /** A companion app, signed with the same key as this one, can ask for a place in the menu by naming itself. */
        private String menuName(PackageManager pm, String pkg) {
            if (pm.checkSignatures(getPackageName(), pkg) != PackageManager.SIGNATURE_MATCH) return null;
            try {
                android.os.Bundle m = pm.getApplicationInfo(pkg, PackageManager.GET_META_DATA).metaData;
                return m == null ? null : m.getString("com.greener.aurora.MENU");
            } catch (Exception e) { return null; }
        }

        /** The companion app's own logo for the loading screen, or nothing. */
        private String menuLogo(PackageManager pm, String pkg) {
            try {
                int id = pm.getApplicationInfo(pkg, PackageManager.GET_META_DATA).metaData.getInt("com.greener.aurora.LOGO");
                if (id == 0) return "";
                try (java.io.InputStream in = pm.getResourcesForApplication(pkg).openRawResource(id)) {
                    java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
                    byte[] part = new byte[8192];
                    for (int n; (n = in.read(part)) > 0; ) b.write(part, 0, n);
                    return "data:image/png;base64," + Base64.encodeToString(b.toByteArray(), Base64.NO_WRAP);
                }
            } catch (Exception e) { return ""; }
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

        /** A companion app carries on from the loading screen already showing, in the same colours. */
        @JavascriptInterface
        public boolean launchCompanion(String pkg, String bg, String accent) {
            Intent i = getPackageManager().getLeanbackLaunchIntentForPackage(pkg);
            if (i == null) return false;
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("bg", bg).putExtra("accent", accent);
            closeOthers(pkg);
            try { startActivity(i, fade()); return true; } catch (ActivityNotFoundException e) { return false; }
        }

        /** Fire TV's own settings (Display & Sounds, Network, Controllers ...). */
        @JavascriptInterface
        public void openSystemSettings(String which) {
            HomeWatcher.openingSettings = android.os.SystemClock.uptimeMillis();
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

        private long idleWas = -1, idleAt;

        /** How the Fire TV is doing, for Settings: memory and storage in bytes, how busy the processor has been since the last call (%),
         *  and heat (0 normal, 1-2 warm, 3 and up hot). Anything Fire OS won't tell an app is left out: it hides the temperature itself. */
        @JavascriptInterface
        public String health() {
            JSONObject o = new JSONObject();
            try {
                android.app.ActivityManager.MemoryInfo m = new android.app.ActivityManager.MemoryInfo();
                ((android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE)).getMemoryInfo(m);
                o.put("ram", m.totalMem).put("ramFree", m.availMem);
                java.io.File d = getFilesDir();
                o.put("disk", d.getTotalSpace()).put("diskFree", d.getUsableSpace());
                if (Build.VERSION.SDK_INT >= 29) o.put("heat", ((android.os.PowerManager) getSystemService(POWER_SERVICE)).getCurrentThermalStatus());
            } catch (Exception ignored) { }
            try {                                                        // apps can't read /proc/stat, but each core's resting time is open
                long idle = 0, now = android.os.SystemClock.elapsedRealtimeNanos() / 1000; int cores = 0;
                for (int c = 0; c < 16; c++) {
                    java.io.File[] states = new java.io.File("/sys/devices/system/cpu/cpu" + c + "/cpuidle").listFiles();
                    if (states == null) continue;
                    cores++;
                    for (java.io.File s : states) {
                        java.io.File f = new java.io.File(s, "time");
                        if (!f.isFile()) continue;
                        java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader(f));
                        try { idle += Long.parseLong(r.readLine().trim()); } finally { r.close(); }
                    }
                }
                if (cores > 0 && idle > 0) {
                    if (idleWas >= 0 && now - idleAt > 200000) o.put("cpu", Math.max(0, Math.min(100, Math.round(100 - 100.0 * (idle - idleWas) / (now - idleAt) / cores))));
                    idleWas = idle; idleAt = now;
                }
            } catch (Exception ignored) { }
            return o.toString();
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

        /** Ambiance: a scene, full screen, over the still picture Home is showing. */
        @JavascriptInterface
        public void openScene(String video, int from, boolean silent) {
            startActivity(new Intent(MainActivity.this, AmbiActivity.class).putExtra("video", video).putExtra("from", from).putExtra("silent", silent),
                    android.app.ActivityOptions.makeCustomAnimation(MainActivity.this, 0, 0).toBundle());
        }

        /** The emulator Greener Games opens: RetroArch, whichever version this TV has. */
        private String retroArch() {
            for (String p : new String[]{ "com.retroarch.ra32", "com.retroarch", "com.retroarch.aarch64" }) {
                try { getPackageManager().getPackageInfo(p, 0); return p; } catch (PackageManager.NameNotFoundException ignored) { }
            }
            return null;
        }

        /** Greener TV's shared folder: it needs no permission here, and RetroArch can read it too. */
        private java.io.File gamesFolder() {
            java.io.File[] d = getExternalMediaDirs();
            if (d.length == 0 || d[0] == null) return null;
            java.io.File f = new java.io.File(d[0], "Games");
            f.mkdirs();
            return f;
        }

        /** The PlayStation games in the Games folder: { ready: RetroArch is here, games: [{ name, file }], free: bytes left }. */
        @JavascriptInterface
        public String games() {
            JSONObject out = new JSONObject();
            JSONArray list = new JSONArray();
            try {
                out.put("ready", retroArch() != null);
                java.io.File dir = gamesFolder();
                java.util.List<java.io.File> found = new java.util.ArrayList<>();
                java.io.File[] top = dir == null ? null : dir.listFiles();
                if (top != null) for (java.io.File f : top) {
                    java.io.File[] in = f.isDirectory() ? f.listFiles() : new java.io.File[]{ f };       // a game can have a folder of its own
                    if (in != null) for (java.io.File g : in) if (g.isFile()) found.add(g);
                }
                java.util.Set<String> parts = new java.util.HashSet<>();       // discs an .m3u lists are one game
                for (java.io.File f : found) if (f.getName().toLowerCase(java.util.Locale.ROOT).endsWith(".m3u")) {
                    try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader(f))) {
                        for (String l; (l = r.readLine()) != null; ) if (!l.trim().isEmpty()) parts.add(new java.io.File(f.getParentFile(), l.trim()).getPath());
                    } catch (java.io.IOException ignored) { }
                }
                java.util.Collections.sort(found, new java.util.Comparator<java.io.File>() { @Override public int compare(java.io.File a, java.io.File b) { return a.getName().compareToIgnoreCase(b.getName()); } });
                for (java.io.File f : found) {
                    String n = f.getName();
                    if (!n.toLowerCase(java.util.Locale.ROOT).matches(".+\\.(cue|chd|pbp|m3u|iso)") || parts.contains(f.getPath())) continue;
                    list.put(new JSONObject().put("name", n.substring(0, n.lastIndexOf('.'))).put("file", f.getPath()));
                }
                out.put("games", list);
                if (dir != null) out.put("free", dir.getUsableSpace());
            } catch (org.json.JSONException ignored) { }
            return out.toString();
        }

        /** RetroArch's settings for games opened here. gamepads.zip is its own controller list, with one change: Back on the
         *  Fire TV remote closes the game. Only the remote, as some Xbox controllers send the same code for their View button. */
        private String gameSettings(java.io.File games) {
            java.io.File home = games.getParentFile(), pads = new java.io.File(home, "gamepads"), f = new java.io.File(home, "retroarch.cfg");
            if (f.exists()) return padSettings(f, pads);
            try (java.util.zip.ZipInputStream z = new java.util.zip.ZipInputStream(getAssets().open("gamepads.zip"))) {
                byte[] buf = new byte[8192];
                for (java.util.zip.ZipEntry e; (e = z.getNextEntry()) != null; ) {
                    java.io.File to = new java.io.File(pads, e.getName());
                    if (e.isDirectory()) { to.mkdirs(); continue; }
                    to.getParentFile().mkdirs();
                    try (java.io.FileOutputStream o = new java.io.FileOutputStream(to)) { for (int n; (n = z.read(buf)) > 0; ) o.write(buf, 0, n); }
                }
                try (java.io.FileWriter w = new java.io.FileWriter(f)) {       // last, so a half-finished copy is done again
                    w.write("joypad_autoconfig_dir = \"" + pads.getPath() + "\"\nquit_press_twice = \"false\"\nautosave_interval = \"10\"\nconfig_save_on_exit = \"false\"\n");
                }
            } catch (java.io.IOException e) { return null; }
            return padSettings(f, pads);
        }

        /** Written fresh each time a game opens; RetroArch doesn't save over it.
         *  - RetroArch gives the Fire TV remote the first slot whenever it's pressed, which pushes a controller to the second. So with one
         *    controller, players 1 and 2 both play as the game's first player. With two, each has their own.
         *    Don't use RetroArch's "reserved device" for this: when player and slot differ, it reads the D-pad but not the buttons.
         *  - The left stick moves as the arrows do, in games from before the PlayStation had sticks.
         *  - LT and RT on an Xbox One controller: Fire TV reports them as axes 6 and 7, not 8 and 9. */
        private String padSettings(java.io.File f, java.io.File pads) {
            try {
                int n = 0;
                for (int id : android.view.InputDevice.getDeviceIds()) {
                    android.view.InputDevice d = android.view.InputDevice.getDevice(id);
                    if (d != null && !d.isVirtual() && (d.supportsSource(android.view.InputDevice.SOURCE_GAMEPAD) || d.supportsSource(android.view.InputDevice.SOURCE_JOYSTICK))) n++;
                }
                java.io.File maps = new java.io.File(f.getParentFile(), "remaps/PCSX-ReARMed"), pad = new java.io.File(pads, "android/Xbox One S Wireless Controller.cfg");
                maps.mkdirs();
                String sticks = "";
                for (int p = 1; p <= 3; p++) sticks += "input_player" + p + "_analog_dpad_mode = \"1\"\n";
                put(new java.io.File(maps, "PCSX-ReARMed.rmp"), "input_remap_port_p1 = \"0\"\ninput_remap_port_p2 = \"" + (n > 1 ? 1 : 0) + "\"\ninput_remap_port_p3 = \"" + (n > 1 ? 2 : 1) + "\"\n" + sticks);
                put(f, "joypad_autoconfig_dir = \"" + pads.getPath() + "\"\nquit_press_twice = \"false\"\nautosave_interval = \"10\"\nconfig_save_on_exit = \"false\"\nall_users_control_menu = \"true\"\n"
                        + "auto_remaps_enable = \"true\"\ninput_remapping_directory = \"" + maps.getParent() + "\"\n" + sticks);
                if (pad.isFile()) {
                    byte[] b = new byte[(int) pad.length()];
                    try (java.io.DataInputStream in = new java.io.DataInputStream(new java.io.FileInputStream(pad))) { in.readFully(b); }
                    String was = new String(b, "UTF-8"), now = was.replace("input_l2_axis = \"+8\"", "input_l2_axis = \"+6\"").replace("input_r2_axis = \"+9\"", "input_r2_axis = \"+7\"");
                    if (!now.equals(was)) put(pad, now);
                }
            } catch (java.io.IOException ignored) { }
            return f.getPath();
        }
        private void put(java.io.File f, String s) throws java.io.IOException { try (java.io.FileWriter w = new java.io.FileWriter(f)) { w.write(s); } }

        /** The web page for adding games from a phone or computer: its address, or "". */
        @JavascriptInterface
        public String dropStart() { return GameDrop.start(MainActivity.this, gamesFolder()); }

        @JavascriptInterface
        public void dropStop() { GameDrop.stop(); }

        /** The name of a connected game controller, or "" if there is none. The Fire TV remote doesn't count as one. */
        @JavascriptInterface
        public String controller() {
            for (int id : android.view.InputDevice.getDeviceIds()) {
                android.view.InputDevice d = android.view.InputDevice.getDevice(id);
                if (d == null || d.isVirtual()) continue;
                if (d.supportsSource(android.view.InputDevice.SOURCE_GAMEPAD) || d.supportsSource(android.view.InputDevice.SOURCE_JOYSTICK)) return d.getName();
            }
            return "";
        }

        /** Fire TV's own pairing screen: searching for a controller if this Fire TV has that, or else the nearest page to it. */
        @JavascriptInterface
        public boolean pairController() {
            for (String a : new String[]{ "com.amazon.device.settings.action.DISCOVER_GAMEPAD", "com.amazon.device.settings.action.GAMEPADS",
                    "com.amazon.device.settings.action.CONTROLLERS", Settings.ACTION_BLUETOOTH_SETTINGS }) {
                try { startActivity(new Intent(a).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return true; } catch (Exception ignored) { }
            }
            return false;
        }

        /** Open one game straight in RetroArch with its PlayStation player. */
        @JavascriptInterface
        public boolean playGame(String file) {
            String p = retroArch();
            java.io.File dir = gamesFolder(), f = new java.io.File(file);
            if (p == null || dir == null || !f.isFile() || !f.getPath().startsWith(dir.getPath() + "/")) return false;
            ((android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE)).killBackgroundProcesses(p);       // left open, it would carry on with the last game
            closeOthers(p);
            String cfg = gameSettings(dir), data = "/data/data/" + p, own = "/storage/emulated/0/Android/data/" + p + "/files";
            Intent i = new Intent().setClassName(p, "com.retroarch.browser.retroactivity.RetroActivityFuture")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK)
                    .putExtra("ROM", f.getPath()).putExtra("LIBRETRO", data + "/cores/pcsx_rearmed_libretro_android.so")
                    .putExtra("CONFIGFILE", cfg != null ? cfg : own + "/retroarch.cfg").putExtra("DATADIR", data)
                    .putExtra("SDCARD", "/storage/emulated/0").putExtra("EXTERNAL", own)
                    .putExtra("QUITFOCUS", "");       // closes itself when you leave: left running, it can't start another game
            final Intent go = i; final long since = android.os.SystemClock.uptimeMillis();
            main.post(new Runnable() { @Override public void run() {
                if (keyHeld && android.os.SystemClock.uptimeMillis() - since < 2000) { main.postDelayed(this, 40); return; }
                try { startActivity(go, fade()); } catch (Exception e) { android.util.Log.w("AuroraGame", "didn't open: " + e); }
            } });
            return i.resolveActivity(getPackageManager()) != null;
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

        /** Continue watching (see Watching): what has played, and the apps' own rows of titles. */
        @JavascriptInterface
        public boolean watchOn() { return Watching.self != null; }
        @JavascriptInterface
        public String watchLog() { return Watching.log(MainActivity.this); }
        @JavascriptInterface
        public void watchClear() { Watching.clear(MainActivity.this); }
        @JavascriptInterface
        public void appRows(final String pkgs) {
            new Thread(new Runnable() { @Override public void run() {
                final String js = "window.auroraRows && auroraRows(" + Watching.rows(new java.util.HashSet<String>(java.util.Arrays.asList(pkgs.split(",")))) + ")";
                main.post(new Runnable() { @Override public void run() { if (web != null) web.evaluateJavascript(js, null); } });
            } }).start();
        }
        @JavascriptInterface
        public boolean openRow(String key, String pkg) {
            closeOthers(pkg);
            return Watching.open(key);
        }

        /** Play a live radio stream (stops any other). */
        @JavascriptInterface
        public void radioPlay(final String url) { main.post(new Runnable() { @Override public void run() { startRadio(url); } }); }

        /** Stop the radio. */
        @JavascriptInterface
        public void radioStop() { main.post(new Runnable() { @Override public void run() { stopRadio(false); } }); }

        /** The song a station says it's playing (the title carried in its own stream), with the cover from Apple's music search:
            handed back as window.auroraTrack(stream, "Artist - Song", cover address). */
        @JavascriptInterface
        public void radioTrack(final String url) {
            new Thread(new Runnable() { @Override public void run() {
                String title = "", art = "";
                try {
                    title = streamTitle(url);
                    if (title.contains(" - ")) try { art = coverFor(title); } catch (Exception ignored) { }
                } catch (Exception e) { android.util.Log.w("AuroraRadio", "track: " + e); }
                toPage("window.auroraTrack && auroraTrack(" + JSONObject.quote(url) + "," + JSONObject.quote(title) + "," + JSONObject.quote(art) + ")");
            } }).start();
        }

        /** What Magic, KISS, Absolute, Planet Rock and Greatest Hits have on, from their own published list. */
        @JavascriptInterface
        public void radioShows() {
            new Thread(new Runnable() { @Override public void run() {
                try {
                    JSONArray in = new JSONArray(readText("https://listenapi.planetradio.co.uk/api9.2/stations/gb", 2 << 20)), out = new JSONArray();
                    for (int i = 0; i < in.length(); i++) {
                        JSONObject s = in.getJSONObject(i), n = s.optJSONObject("stationNowPlaying"), o = s.optJSONObject("stationOnAir");
                        JSONObject x = new JSONObject().put("n", s.optString("stationName"));
                        x.put("track", n == null ? "" : n.optString("nowPlayingTrack")).put("artist", n == null ? "" : n.optString("nowPlayingArtist"));
                        String art = n == null ? "" : n.optString("nowPlayingImage"), img = o == null ? "" : o.optString("episodeImageUrl");
                        x.put("img", img).put("art", art.isEmpty() || art.endsWith("/0.jpg") ? img : art).put("show", o == null ? "" : o.optString("episodeTitle"));
                        out.put(x);
                    }
                    toPage("window.auroraShows && auroraShows(" + out + ")");
                } catch (Exception e) { android.util.Log.w("AuroraRadio", "shows: " + e); }
            } }).start();
        }

        /** The stream playing now, or "" (Aurora's page asks after it restarts). */
        @JavascriptInterface
        public String radioUrl() { return radioUrl == null ? "" : radioUrl; }

        /** Phone remote: "off", or the address its code opens ("" without Wi-Fi). */
        @JavascriptInterface
        public String phoneAddress() { return PhoneLink.on(MainActivity.this) ? PhoneLink.address(MainActivity.this) : "off"; }
        /** An app's page in the Amazon Appstore. */
        @JavascriptInterface
        public void store(final String find) { main.post(new Runnable() { @Override public void run() {
            try { startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse("amzn://apps/android?p=" + android.net.Uri.encode(find)))); } catch (Exception e) { android.util.Log.w("AuroraStore", "no Appstore"); }
        } }); }
        @JavascriptInterface
        public int phoneCount() { return PhoneLink.connected(); }
        @JavascriptInterface
        public void phoneTurn(boolean on) { PhoneLink.turn(MainActivity.this, on); }
        @JavascriptInterface
        public void phoneForget() { PhoneLink.forget(MainActivity.this); }
        /** The Home album (PhoneLink.photos). */
        @JavascriptInterface
        public String photos() { return PhoneLink.photos(MainActivity.this); }
        @JavascriptInterface
        public void photosHome(boolean on) { PhoneLink.photosHome(MainActivity.this, on); }
        @JavascriptInterface
        public void photosClear() { PhoneLink.album(MainActivity.this).clear(); }
        /** How Home is set up now, for the phone's Customise tab. */
        @JavascriptInterface
        public void phoneLook(String look) { PhoneLink.look(look); }
        /** The on-screen keyboard opened ({ label, value }) or closed (""), so the phone can type into it. */
        @JavascriptInterface
        public void phoneKeyboard(String kb) { PhoneLink.keyboard(kb); }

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

        /** BBC headlines for the news widget ("news" or "sussex"): a web page can't read this feed itself. Answers with auroraFeed(which, xml). */
        @JavascriptInterface
        public void newsFeed(final String which) {
            final String address = "https://feeds.bbci.co.uk/news/" + ("sussex".equals(which) ? "england/sussex/" : "") + "rss.xml";
            new Thread(new Runnable() { @Override public void run() {
                java.net.HttpURLConnection conn = null;
                try {
                    conn = (java.net.HttpURLConnection) new java.net.URL(address).openConnection();
                    conn.setConnectTimeout(10000); conn.setReadTimeout(15000);
                    conn.setRequestProperty("User-Agent", "GreenerTV/5 (Fire TV)");
                    if (conn.getResponseCode() != 200) return;
                    java.io.InputStream in = conn.getInputStream();
                    ByteArrayOutputStream bo = new ByteArrayOutputStream(); byte[] b = new byte[8192]; int n;
                    while ((n = in.read(b)) > 0 && bo.size() < 512 * 1024) bo.write(b, 0, n);
                    in.close();
                    final String js = "window.auroraFeed && auroraFeed(" + JSONObject.quote("sussex".equals(which) ? "sussex" : "news") + "," + JSONObject.quote(bo.toString("UTF-8")) + ")";
                    main.post(new Runnable() { @Override public void run() { if (web != null) web.evaluateJavascript(js, null); } });
                } catch (Exception ignored) {
                } finally { if (conn != null) conn.disconnect(); }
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

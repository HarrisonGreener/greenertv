package com.greener.aurora;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.InputStreamReader;
import java.util.HashSet;
import java.util.Set;

/**
 * A website from your Home screen, full screen, with:
 *  - an ad blocker (requests to known ad, pop-up and tracking domains are dropped),
 *  - pop-up windows and new tabs blocked,
 *  - redirects of the whole page to another site blocked,
 *  - a pointer you move with the remote's arrows (OK clicks; Menu switches the arrows to the page,
 *    for video players that use them to skip).
 */
public class SiteActivity extends Activity {

    private WebView web;
    private Loading loading;
    private FrameLayout root;
    private Cursor cursor;
    private View fullscreenView;
    private WebChromeClient.CustomViewCallback fullscreenCallback;
    private String homeHost = "";
    // Off by default: the arrows jump between the site's posters and buttons (sitenav.js), like a TV app.
    // Menu switches to a pointer for the odd page where that doesn't reach something.
    private boolean pointerMode = false;
    private String navScript = "";
    private int blockedCount = 0;
    private boolean tvMode = false;
    /** A TV browser's identity, which youtube.com/tv answers with its full TV layout. */
    static final String TV_UA = "Mozilla/5.0 (Linux; Android 11; AFTKRT) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36 Cobalt/23.lts.4.308317-gold (unlike Gecko) v8/8.8.278.17-jit gles Starboard/14, Amazon_ATV_mediatek8695_2019/NS6297 (Amazon, AFTKRT, Wireless) com.amazon.firetv.youtube/23.0";
    private long lastRedirectToast = 0;

    private static boolean dirSet = false;
    private volatile boolean kbOpen = false, playerOn = false;
    // A player from another site is running Aurora's navigation inside it (innerNav), and its controls are up (innerCtl).
    private volatile boolean innerNav = false, innerCtl = false;
    private String pendingSearch = null;
    // Player controls: Down while a video plays puts a pointer on the player's control bar.
    private boolean controlsMode = false;
    private final android.graphics.RectF playerBox = new android.graphics.RectF();

    /* ---------- the phone remote (PhoneLink, in the app's main process) ---------- */
    private android.os.Messenger phoneDesk;
    private boolean phoneBound = false, phonePointer = false, phonePress = false, inFront = false;
    private String phoneKb = "";
    private final android.os.Messenger phoneMe = new android.os.Messenger(new android.os.Handler(android.os.Looper.getMainLooper()) {
        @Override public void handleMessage(android.os.Message m) {
            if (m.what == PhoneLink.DO && inFront && web != null) try { phone(new org.json.JSONObject(m.getData().getString("m"))); } catch (org.json.JSONException ignored) { }
        }
    });
    private final android.content.ServiceConnection phoneLine = new android.content.ServiceConnection() {
        @Override public void onServiceConnected(android.content.ComponentName n, android.os.IBinder b) { phoneDesk = new android.os.Messenger(b); tellPhone(); }
        @Override public void onServiceDisconnected(android.content.ComponentName n) { phoneDesk = null; }
    };
    private final Runnable phoneRest = new Runnable() { @Override public void run() { hidePhonePointer(); } };

    private void tellPhone() {
        if (phoneDesk == null || web == null) return;
        try {
            String host = Uri.parse(String.valueOf(web.getUrl())).getHost();
            org.json.JSONObject s = new org.json.JSONObject().put("at", "site").put("host", host == null ? "" : host.replaceFirst("^www\\.", "")).put("tv", tvMode);
            if (!phoneKb.isEmpty()) s.put("kb", new org.json.JSONObject(phoneKb));
            android.os.Message m = android.os.Message.obtain(null, PhoneLink.STATE); android.os.Bundle b = new android.os.Bundle(); b.putString("s", s.toString()); m.setData(b); phoneDesk.send(m);
            m = android.os.Message.obtain(null, PhoneLink.FRONT, inFront ? 1 : 0, 0); m.replyTo = phoneMe; phoneDesk.send(m);
        } catch (Exception ignored) { }
    }

    private void hidePhonePointer() {
        ui.removeCallbacks(phoneRest);
        if (!phonePointer) return;
        phonePointer = false; pointerMode = false; cursor.setVisibility(View.GONE);
    }

    private void phone(org.json.JSONObject m) {
        String t = m.optString("t"), k = m.optString("k");
        if (t.equals("move") || t.equals("click")) {
            if (tvMode || kbOpen) return;
            if (controlsMode) leaveControls();
            if (!pointerMode) { pointerMode = phonePointer = true; cursor.setVisibility(View.VISIBLE); }
            if (phonePointer) { ui.removeCallbacks(phoneRest); ui.postDelayed(phoneRest, 6000); }       // then the remote's arrows work as usual
            if (t.equals("move")) { float s = getResources().getDisplayMetrics().widthPixels / 960f; cursor.move((float) clampPhone(m.optDouble("x")) * s, (float) clampPhone(m.optDouble("y")) * s, web); return; }
            final float x = cursor.x, y = cursor.y;
            click(x, y, MotionEvent.ACTION_DOWN);
            ui.postDelayed(new Runnable() { @Override public void run() { if (web != null) click(x, y, MotionEvent.ACTION_UP); } }, 50);
        } else if (t.equals("scroll")) {
            float d = getResources().getDisplayMetrics().density;
            web.evaluateJavascript("window.__auroraPhone&&__auroraPhone.scroll(" + (int) (clampPhone(m.optDouble("y"))) + "," + (int) (cursor.x / d) + "," + (int) (cursor.y / d) + ")", null);
        } else if (t.equals("text") || t.equals("enter") || t.equals("kb")) {
            web.evaluateJavascript("window.__auroraPhone&&__auroraPhone." + t + "(" + org.json.JSONObject.quote(m.optString("v")) + ")", null);
        } else if (t.equals("open")) {
            startActivity(new android.content.Intent(this, SiteActivity.class).putExtra("url", m.optString("v")).putExtra("name", "")); finish();
        } else if (t.equals("key")) {
            if (k.equals("home")) finish();
            else if (k.equals("reload")) web.reload();
            else if (k.equals("in") || k.equals("out")) web.evaluateJavascript("window.__auroraPhone&&__auroraPhone.zoom(" + (k.equals("in") ? 1 : -1) + ")", null);
            else { phonePress = true; try { if (!k.equals("menu")) PhoneLink.press(this, k); } finally { phonePress = false; } }
        }
    }
    private static double clampPhone(double v) { return Double.isNaN(v) ? 0 : Math.max(-900, Math.min(900, v)); }

    static void freeMemory(Context c) { freeMemory(c, null); }
    /** One app at a time: close every app running in the background except the one about to open. */
    static void freeMemory(Context c, String keep) {
        android.app.ActivityManager am = (android.app.ActivityManager) c.getSystemService(ACTIVITY_SERVICE);
        android.content.pm.PackageManager pm = c.getPackageManager();
        android.content.Intent main = new android.content.Intent(android.content.Intent.ACTION_MAIN);
        java.util.HashSet<String> pkgs = new java.util.HashSet<>();
        for (android.content.pm.ResolveInfo r : pm.queryIntentActivities(new android.content.Intent(main).addCategory(android.content.Intent.CATEGORY_LEANBACK_LAUNCHER), 0)) pkgs.add(r.activityInfo.packageName);
        for (android.content.pm.ResolveInfo r : pm.queryIntentActivities(new android.content.Intent(main).addCategory(android.content.Intent.CATEGORY_LAUNCHER), 0)) pkgs.add(r.activityInfo.packageName);
        pkgs.remove(c.getPackageName()); if (keep != null) pkgs.remove(keep);
        int n = 0; for (String p : pkgs) { try { am.killBackgroundProcesses(p); n++; } catch (Exception e) { /* protected */ } }
        android.util.Log.i("AuroraMem", "asked Fire OS to close " + n + " background apps");
    }

    /** Send the same press as a different key (down and up both pass through). */
    private boolean sendAs(KeyEvent e, int code) {
        return web.dispatchKeyEvent(new KeyEvent(e.getDownTime(), e.getEventTime(), e.getAction(), code, e.getRepeatCount()));
    }

    @Override
    protected void onCreate(Bundle state) {
        // This screen runs in its own process (":site"); Android forbids two processes sharing one
        // WebView data folder, so the website screen keeps its own (its own cookies and logins too).
        ownFolder();
        super.onCreate(state);
        // FLAG_ALT_FOCUSABLE_IM: this window never connects to Fire TV's on-screen keyboard, so it can't
        // pop up over Aurora's own keyboard, whatever the website asks for.
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON | WindowManager.LayoutParams.FLAG_FULLSCREEN
                | WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        // Load the ad blocker off the main thread (requests wait for it), and refresh its lists weekly.
        final Context appCtx = getApplicationContext();
        new Thread(new Runnable() { @Override public void run() { AdBlock.load(appCtx); AdBlock.refreshIfDue(appCtx); } }).start();
        // Video in a web page needs the memory: close apps left running in the background (Netflix, Prime
        // and so on keep 100+ MB each, which pushes the stick into swap and makes playback stutter).
        // They simply start fresh next time. Fire OS refuses this for its own protected apps.
        new Thread(new Runnable() { @Override public void run() { freeMemory(appCtx); } }).start();

        String url = getIntent().getStringExtra("url");
        pendingSearch = getIntent().getStringExtra("search");   // from Aurora's Search: type it into the site's search box
        if (url == null) { finish(); return; }
        if (!url.startsWith("http://") && !url.startsWith("https://")) url = "https://" + url;
        homeHost = baseDomain(Uri.parse(url).getHost());

        root = new FrameLayout(this);
        // See-through until the page is ready: Aurora's full-screen tile shows behind, then the page fades in.
        root.setBackgroundColor(Color.TRANSPARENT);
        // Fire TV's own on-screen keyboard never opens here: text boxes use Aurora's keyboard (sitenav.js).
        web = new WebView(this) {
            @Override public android.view.inputmethod.InputConnection onCreateInputConnection(android.view.inputmethod.EditorInfo info) { return null; }
            @Override public boolean onCheckIsTextEditor() { return false; }
        };
        web.setBackgroundColor(Color.BLACK);
        web.setAlpha(0f);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setSupportMultipleWindows(true);               // so window.open() comes to onCreateWindow, where it is refused
        s.setJavaScriptCanOpenWindowsAutomatically(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        // A desktop browser identity gets the full site rather than a cut-down mobile one.
        s.setUserAgentString(s.getUserAgentString().replace("; wv", "").replace("Mobile ", ""));
        // YouTube's TV page (youtube.com/tv) is built for a remote: it gets a TV browser's identity, the remote's
        // buttons go straight to it, and a script strips the adverts out of its video data.
        Uri start = Uri.parse(url);
        tvMode = start.getHost() != null && start.getHost().endsWith("youtube.com") && start.getPath() != null && start.getPath().startsWith("/tv");
        if (tvMode) {
            String ua = getIntent().getStringExtra("ua");
            s.setUserAgentString(ua != null ? ua : TV_UA);
        }

        navScript = tvMode ? readAsset("yt-tv.js") : readAsset("sitenav.js");
        try {
            if (androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.DOCUMENT_START_SCRIPT)) {
                java.util.Set<String> everywhere = new java.util.HashSet<>(); everywhere.add("*");
                androidx.webkit.WebViewCompat.addDocumentStartJavaScript(web, navScript, everywhere);
                android.util.Log.i("AuroraNav", "navigation runs inside every frame");
            } else android.util.Log.i("AuroraNav", "this WebView can't run scripts inside frames");
        } catch (Throwable t) { android.util.Log.w("AuroraNav", "frame scripts unavailable: " + t); }
        web.addJavascriptInterface(new Object() {
            /** A real tap at a point in the page (CSS pixels), for players and buttons that ignore click(). */
            @android.webkit.JavascriptInterface
            public void tap(final float cssX, final float cssY, final float cssWidth) {
                runOnUiThread(new Runnable() { @Override public void run() {
                    float scale = cssWidth > 0 ? web.getWidth() / cssWidth : 1f;
                    float x = cssX * scale, y = cssY * scale;
                    click(x, y, MotionEvent.ACTION_DOWN);
                    click(x, y, MotionEvent.ACTION_UP);
                } });
            }
            /** The remote was handed to (or taken back from) a video player embedded in the page. */
            @android.webkit.JavascriptInterface
            public void player(final boolean on) {
                runOnUiThread(new Runnable() { @Override public void run() {
                    playerOn = on;
                    if (on) {
                        if (pointerMode) { pointerMode = false; cursor.setVisibility(View.GONE); }
                        Toast.makeText(SiteActivity.this, "Player: OK play/pause \u00b7 \u2190 \u2192 skip \u00b7 \u2191 full screen \u00b7 \u2193 controls (subtitles, settings) \u00b7 Back to leave", Toast.LENGTH_LONG).show();
                    }
                } });
            }
            /** Where the embedded player is (CSS pixels), for the player-controls pointer. */
            @android.webkit.JavascriptInterface
            public void playerRect(final float l, final float t, final float w, final float h, final float cssWidth) {
                runOnUiThread(new Runnable() { @Override public void run() {
                    float s = cssWidth > 0 ? web.getWidth() / cssWidth : 1f;
                    playerBox.set(l * s, t * s, (l + w) * s, (t + h) * s);
                } });
            }
            /** Down on a page that is mostly a player: open the player-controls pointer over it. */
            @android.webkit.JavascriptInterface
            public void controls(final float l, final float t, final float w, final float h, final float cssWidth) {
                runOnUiThread(new Runnable() { @Override public void run() {
                    if (controlsMode || pointerMode) return;
                    float s = cssWidth > 0 ? web.getWidth() / cssWidth : 1f;
                    playerBox.set(l * s, t * s, (l + w) * s, (t + h) * s);
                    enterControls();
                } });
            }
            /** A player frame (often from another site) is running Aurora's navigation inside it. */
            @android.webkit.JavascriptInterface
            public void frameNav() { innerNav = true; }
            /** That player's controls came up or went away. */
            @android.webkit.JavascriptInterface
            public void innerControls(boolean on) { innerCtl = on; }
            /** Aurora's keyboard opened or closed in the page. */
            @android.webkit.JavascriptInterface
            public void keyboard(final boolean open) {
                runOnUiThread(new Runnable() { @Override public void run() {
                    kbOpen = open;
                    if (!open) { phoneKb = ""; tellPhone(); }
                    else web.evaluateJavascript("window.__auroraKb&&__auroraKb.info?__auroraKb.info():''", new android.webkit.ValueCallback<String>() { @Override public void onReceiveValue(String v) {
                        try { phoneKb = kbOpen ? String.valueOf(new org.json.JSONTokener(v).nextValue()) : ""; } catch (Exception x) { phoneKb = ""; }
                        if (!phoneKb.startsWith("{")) phoneKb = "";
                        tellPhone();
                    } });
                    // Belt and braces: if Fire TV's keyboard is up for any reason, put it away.
                    android.view.inputmethod.InputMethodManager imm = (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
                    if (imm != null) imm.hideSoftInputFromWindow(web.getWindowToken(), 0);
                    if (open && pointerMode) { pointerMode = phonePointer = false; cursor.setVisibility(View.GONE); }
                } });
            }
        }, "AuroraSite");

        web.setWebViewClient(new WebViewClient() {
            @Override public void onPageStarted(WebView v, String u, android.graphics.Bitmap icon) { kbOpen = false; phoneKb = ""; playerOn = false; innerNav = false; innerCtl = false; if (controlsMode) leaveControls(); hideAds(v, u); }
            @Override public void onPageCommitVisible(WebView v, String u) { tellPhone(); hideAds(v, u); v.evaluateJavascript(navScript, null); }
            @Override public void onPageFinished(WebView v, String u) {
                hideAds(v, u); v.evaluateJavascript(navScript, null);
                if (tvMode) { web.requestFocus(); reveal(); }
                if (pendingSearch != null) {
                    final String q = pendingSearch; pendingSearch = null;
                    v.evaluateJavascript("window.__auroraFind && __auroraFind(" + org.json.JSONObject.quote(q) + ")", new android.webkit.ValueCallback<String>() {
                        @Override public void onReceiveValue(String found) {
                            if (!"true".equals(found)) Toast.makeText(SiteActivity.this, "Couldn't find this site's search box. Press OK on it to type.", Toast.LENGTH_LONG).show();
                        }
                    });
                }
            }
            // The page's renderer died (out of memory, or a site crashed it): close cleanly back to Aurora.
            @Override public boolean onRenderProcessGone(WebView v, android.webkit.RenderProcessGoneDetail d) {
                if (web != null) { root.removeView(web); web.destroy(); web = null; }
                Toast.makeText(SiteActivity.this, "The website stopped. Open it again from Home.", Toast.LENGTH_LONG).show();
                finish();
                return true;
            }
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest req) {
                // Video and audio chunks (hundreds a minute) go straight through: checking each one costs CPU mid-playback.
                String path = req.getUrl().getPath();
                if (!req.isForMainFrame() && path != null && (path.endsWith(".ts") || path.endsWith(".m4s") || path.endsWith(".mp4")
                        || path.endsWith(".m4a") || path.endsWith(".aac") || path.endsWith(".webm") || path.endsWith(".key")
                        || req.getRequestHeaders().containsKey("Range"))) return null;
                AdBlock.load(getApplicationContext());           // returns at once when ready; the first request waits for it
                if (AdBlock.blocks(req.getUrl(), req.isForMainFrame())) {
                    blockedCount++;
                    return new WebResourceResponse("text/plain", "utf-8", new ByteArrayInputStream(new byte[0]));
                }
                return null;
            }
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest req) {
                Uri u = req.getUrl();
                String scheme = u.getScheme() == null ? "" : u.getScheme();
                if (!scheme.startsWith("http")) return true;                       // intent:, market: and app links
                if (AdBlock.blocksHost(u.getHost())) return true;
                if (req.isForMainFrame() && !baseDomain(u.getHost()).equals(homeHost)) {
                    long now = SystemClock.uptimeMillis();
                    if (now - lastRedirectToast > 4000) {
                        lastRedirectToast = now;
                        Toast.makeText(SiteActivity.this, "Blocked a jump to " + u.getHost(), Toast.LENGTH_SHORT).show();
                    }
                    return true;
                }
                return false;
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override public boolean onCreateWindow(WebView v, boolean dialog, boolean userGesture, android.os.Message msg) { return false; }
            @Override public void onCloseWindow(WebView w) { finish(); }    // YouTube's own "Exit" button
            @Override public void onShowCustomView(View view, CustomViewCallback cb) {
                if (fullscreenView != null) { cb.onCustomViewHidden(); return; }
                fullscreenView = view; fullscreenCallback = cb;
                root.addView(view, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                web.setVisibility(View.GONE);
                cursor.bringToFront();
            }
            @Override public void onHideCustomView() { exitFullscreen(); }
            @Override public void onProgressChanged(WebView v, int p) { loading.progress(p, revealed); if (p >= 80) reveal(); }
        });

        root.addView(web, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        cursor = new Cursor(this);
        root.addView(cursor, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        cursor.setVisibility(View.GONE);
        String name = getIntent().getStringExtra("name");
        loading = new Loading(this, name == null || name.isEmpty() ? Uri.parse(url).getHost() : name);
        root.addView(loading, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        loading.setVisibility(View.GONE);
        setContentView(root);
        hideSystemUi();
        web.loadUrl(url);
        phoneBound = bindService(new android.content.Intent(this, PhoneLink.class), phoneLine, BIND_AUTO_CREATE);
        root.postDelayed(new Runnable() { @Override public void run() { reveal(); } }, 8000);   // a slow site: show what's there
    }

    private boolean revealed = false;

    /** Fade the page in over Aurora's opening screen, then go solid. */
    private void reveal() {
        if (revealed || web == null) return;
        revealed = true;
        web.animate().alpha(1f).setDuration(320).withEndAction(new Runnable() {
            @Override public void run() {
                root.setBackgroundColor(Color.BLACK);
                // The page now covers everything: become a solid window, so Fire OS stops drawing Aurora's Home
                // behind it every frame and lets it sleep (the see-through window was only for the fade-in).
                if (Build.VERSION.SDK_INT >= 30) { try { setTranslucent(false); } catch (Exception ignored) { } }
            }
        }).start();
    }

    private void hideSystemUi() {
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }

    private void exitFullscreen() {
        if (fullscreenView == null) return;
        root.removeView(fullscreenView);
        fullscreenView = null;
        web.setVisibility(View.VISIBLE);
        if (fullscreenCallback != null) fullscreenCallback.onCustomViewHidden();
        fullscreenCallback = null;
    }

    /** Leaving: fade back to Aurora rather than slide. */
    @Override public void finish() { super.finish(); overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out); }

    @Override protected void onResume() { super.onResume(); inFront = true; tellPhone(); hideSystemUi(); if (web != null) web.onResume(); }
    @Override protected void onPause() { super.onPause(); inFront = false; tellPhone(); if (web != null) web.onPause(); }
    @Override protected void onDestroy() { if (phoneBound) { phoneBound = false; try { unbindService(phoneLine); } catch (Exception ignored) { } } if (web != null) { web.stopLoading(); web.destroy(); } super.onDestroy(); }

    // ---------- the remote ----------
    private int repeat = 0;

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        if (web == null) return super.dispatchKeyEvent(e);
        int k = e.getKeyCode();
        if (phonePointer && k >= KeyEvent.KEYCODE_DPAD_UP && k <= KeyEvent.KEYCODE_DPAD_CENTER) hidePhonePointer();       // buttons again: put the phone's pointer away
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;

        // YouTube's TV page understands the remote itself: OK is Enter, Back is Escape (its own back, and
        // its exit question on the home row). Holding Back leaves straight away.
        if (tvMode) {
            if (k == KeyEvent.KEYCODE_BACK) {
                if (down && e.getRepeatCount() == 3) { finish(); return true; }
                if (e.getRepeatCount() > 0) return true;
                return web.dispatchKeyEvent(new KeyEvent(e.getDownTime(), e.getEventTime(), e.getAction(), KeyEvent.KEYCODE_ESCAPE, 0));
            }
            if (k == KeyEvent.KEYCODE_DPAD_CENTER) return web.dispatchKeyEvent(new KeyEvent(e.getDownTime(), e.getEventTime(), e.getAction(), KeyEvent.KEYCODE_ENTER, e.getRepeatCount()));
            if (k == KeyEvent.KEYCODE_MENU) return true;
            return super.dispatchKeyEvent(e);
        }

        // Aurora's keyboard is open in the page: Back closes it, Rewind/Fast-forward/Play type.
        if (kbOpen) {
            String key = null;
            if (k == KeyEvent.KEYCODE_BACK) key = "close";
            else if (k == KeyEvent.KEYCODE_MEDIA_REWIND) key = "DEL";
            else if (k == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) key = "SPACE";
            else if (k == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || k == KeyEvent.KEYCODE_MEDIA_PLAY || k == KeyEvent.KEYCODE_MEDIA_PAUSE) key = "DONE";
            else if (k == KeyEvent.KEYCODE_MENU) return true;
            if (key != null) {
                if (down && e.getRepeatCount() == 0) {
                    web.evaluateJavascript("close".equals(key) ? "window.__auroraKb&&__auroraKb.close()" : "window.__auroraKb&&__auroraKb.key('" + key + "')", null);
                }
                return true;
            }
            if (k == KeyEvent.KEYCODE_DPAD_CENTER) {
                return web.dispatchKeyEvent(new KeyEvent(e.getDownTime(), e.getEventTime(), e.getAction(), KeyEvent.KEYCODE_ENTER, e.getRepeatCount()));
            }
            return super.dispatchKeyEvent(e);
        }

        // Player controls: a pointer on the player's control bar. Left/Right jump a button at a time,
        // Up/Down move through menus that open (subtitles, settings cog), OK clicks, Back returns to the video.
        if (controlsMode) {
            ui.removeCallbacks(idleHide); ui.postDelayed(idleHide, 4000);      // hide again once you stop pressing
            if (k == KeyEvent.KEYCODE_BACK) { if (!down) leaveControls(); return true; }
            if (k == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || k == KeyEvent.KEYCODE_MEDIA_PLAY || k == KeyEvent.KEYCODE_MEDIA_PAUSE) return sendAs(e, KeyEvent.KEYCODE_SPACE);
            android.graphics.RectF r = controlsBox();
            float sx = Math.max(r.width() * 0.044f, 44f), sy = Math.max(r.height() * 0.05f, 36f);   // ~one player button per press
            int dx = 0, dy = 0;
            if (k == KeyEvent.KEYCODE_DPAD_LEFT) dx = -1; else if (k == KeyEvent.KEYCODE_DPAD_RIGHT) dx = 1;
            else if (k == KeyEvent.KEYCODE_DPAD_UP) dy = -1; else if (k == KeyEvent.KEYCODE_DPAD_DOWN) dy = 1;
            if (dx != 0 || dy != 0) {
                if (!down) return true;
                snap(dx, dy, sx, sy);
                return true;
            }
            if (k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER || k == KeyEvent.KEYCODE_NUMPAD_ENTER) {
                if (down && e.getRepeatCount() == 0) { click(cursor.x, cursor.y, MotionEvent.ACTION_DOWN); cursor.pulse(); }
                else if (!down) { click(cursor.x, cursor.y, MotionEvent.ACTION_UP); final float hx = cursor.x, hy = cursor.y; ui.postDelayed(new Runnable() { @Override public void run() { if (controlsMode) mouse(MotionEvent.ACTION_HOVER_MOVE, hx, hy); } }, 60); }
                return true;
            }
            return true;
        }

        // The remote is driving an embedded video player: turn remote buttons into the keyboard keys players know.
        if (playerOn && !pointerMode && innerNav) {
            if (k == KeyEvent.KEYCODE_BACK) {
                if (down) return true;
                if (innerCtl) { innerCtl = false; web.evaluateJavascript("window.__auroraPlayer&&__auroraPlayer.hide()", null); return true; }   // first Back hides the controls
                if (fullscreenView != null) { exitFullscreen(); return true; }
                playerOn = false;
                web.evaluateJavascript("window.__auroraPlayer&&__auroraPlayer.leave()", null);
                return true;
            }
            if (k == KeyEvent.KEYCODE_DPAD_CENTER) return web.dispatchKeyEvent(new KeyEvent(e.getDownTime(), e.getEventTime(), e.getAction(), KeyEvent.KEYCODE_ENTER, e.getRepeatCount()));
            if (k == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || k == KeyEvent.KEYCODE_MEDIA_PLAY || k == KeyEvent.KEYCODE_MEDIA_PAUSE) return sendAs(e, KeyEvent.KEYCODE_SPACE);
            if (k == KeyEvent.KEYCODE_MEDIA_REWIND) return sendAs(e, KeyEvent.KEYCODE_DPAD_LEFT);
            if (k == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) return sendAs(e, KeyEvent.KEYCODE_DPAD_RIGHT);
            if (k != KeyEvent.KEYCODE_MENU) return super.dispatchKeyEvent(e);
        }
        if (playerOn && !pointerMode) {
            if (k == KeyEvent.KEYCODE_DPAD_DOWN) { if (down && e.getRepeatCount() == 0) enterControls(); return true; }
            if (k == KeyEvent.KEYCODE_BACK) {
                if (!down) return true;
                if (fullscreenView != null) { exitFullscreen(); return true; }
                playerOn = false;
                web.evaluateJavascript("window.__auroraPlayer&&__auroraPlayer.leave()", null);
                return true;
            }
            if (k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER
                    || k == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || k == KeyEvent.KEYCODE_MEDIA_PLAY || k == KeyEvent.KEYCODE_MEDIA_PAUSE) return sendAs(e, KeyEvent.KEYCODE_SPACE);
            if (k == KeyEvent.KEYCODE_DPAD_UP) return sendAs(e, KeyEvent.KEYCODE_F);
            if (k == KeyEvent.KEYCODE_MEDIA_REWIND) return sendAs(e, KeyEvent.KEYCODE_DPAD_LEFT);
            if (k == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) return sendAs(e, KeyEvent.KEYCODE_DPAD_RIGHT);
            if (k != KeyEvent.KEYCODE_MENU) return super.dispatchKeyEvent(e);
            playerOn = false;
            web.evaluateJavascript("window.__auroraPlayer&&__auroraPlayer.leave()", null);
        }

        if (k == KeyEvent.KEYCODE_BACK) {
            if (!down) return true;
            if (fullscreenView != null) { exitFullscreen(); return true; }
            if (web.canGoBack()) { web.goBack(); return true; }
            finish();
            return true;
        }
        if (k == KeyEvent.KEYCODE_MENU) {
            if (down) return true;
            pointerMode = !pointerMode;
            cursor.setVisibility(pointerMode ? View.VISIBLE : View.GONE);
            Toast.makeText(this, pointerMode ? "Pointer on: arrows move the pointer (Menu to switch back)" : "Arrows jump between items again", Toast.LENGTH_SHORT).show();
            return true;
        }
        // Rewind / fast-forward buttons scroll the page.
        if (k == KeyEvent.KEYCODE_MEDIA_REWIND || k == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) {
            if (down) { int d = k == KeyEvent.KEYCODE_MEDIA_REWIND ? -600 : 600; web.evaluateJavascript("window.__auroraScroll?__auroraScroll(" + d + "):window.scrollBy(0," + d + ")", null); }
            return true;
        }
        if (k == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || k == KeyEvent.KEYCODE_MEDIA_PLAY || k == KeyEvent.KEYCODE_MEDIA_PAUSE) {
            if (down) web.evaluateJavascript("(function(){var v=[].slice.call(document.querySelectorAll('video')).sort(function(a,b){return b.clientWidth-a.clientWidth})[0];if(v){if(v.paused)v.play();else v.pause();}})()", null);
            return true;
        }
        // A video in full screen (opened with the site's own button): Down brings up its controls too.
        if (!pointerMode && fullscreenView != null && k == KeyEvent.KEYCODE_DPAD_DOWN) { if (down && e.getRepeatCount() == 0) enterControls(); return true; }
        if (!pointerMode) {
            // The remote's OK reaches the page as Enter, which sitenav.js acts on.
            if (k == KeyEvent.KEYCODE_DPAD_CENTER) {
                return web.dispatchKeyEvent(new KeyEvent(e.getDownTime(), e.getEventTime(), e.getAction(), KeyEvent.KEYCODE_ENTER, e.getRepeatCount()));
            }
            return super.dispatchKeyEvent(e);
        }

        int dx = 0, dy = 0;
        if (k == KeyEvent.KEYCODE_DPAD_LEFT) dx = -1; else if (k == KeyEvent.KEYCODE_DPAD_RIGHT) dx = 1;
        else if (k == KeyEvent.KEYCODE_DPAD_UP) dy = -1; else if (k == KeyEvent.KEYCODE_DPAD_DOWN) dy = 1;
        if (dx != 0 || dy != 0) {
            if (!down) { repeat = 0; return true; }
            repeat = e.getRepeatCount();
            float step = Math.min(70f, 14f + repeat * 4f) * getResources().getDisplayMetrics().density / 1.5f;
            cursor.move(dx * step, dy * step, web);
            return true;
        }
        if (k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER || k == KeyEvent.KEYCODE_NUMPAD_ENTER) {
            if (down && e.getRepeatCount() == 0) click(cursor.x, cursor.y, MotionEvent.ACTION_DOWN);
            else if (!down) click(cursor.x, cursor.y, MotionEvent.ACTION_UP);
            return true;
        }
        return super.dispatchKeyEvent(e);
    }

    /** The player's area on screen: the whole screen in full screen, else the embedded player's box. */
    private android.graphics.RectF controlsBox() {
        if (fullscreenView != null || playerBox.isEmpty()) return new android.graphics.RectF(0, 0, root.getWidth(), root.getHeight());
        return new android.graphics.RectF(playerBox);
    }

    private void enterControls() {
        web.evaluateJavascript("window.__auroraPlayer&&__auroraPlayer.rect&&__auroraPlayer.rect()", null);
        web.postDelayed(new Runnable() { @Override public void run() {
            android.graphics.RectF r = controlsBox();
            controlsMode = true;
            // Start on the control bar, near the left (play button); the bar sits along the player's bottom edge.
            cursor.x = r.left + r.width() * 0.06f;
            cursor.y = r.bottom - Math.max(r.height() * 0.037f, 30f);
            cursor.setVisibility(View.VISIBLE);
            cursor.bringToFront();
            cursor.invalidate();
            mouse(MotionEvent.ACTION_HOVER_ENTER, cursor.x, cursor.y);
            mouse(MotionEvent.ACTION_HOVER_MOVE, cursor.x, cursor.y);
            web.postDelayed(new Runnable() { @Override public void run() { if (controlsMode) snap(0, 0, 0, 0); } }, 350);
            ui.removeCallbacks(idleHide); ui.postDelayed(idleHide, 4000);
            Toast.makeText(SiteActivity.this, "Player controls: arrows move between buttons \u00b7 OK selects \u00b7 Back returns to the video", Toast.LENGTH_LONG).show();
        } }, 120);
    }

    /** Like the player's own bar: the highlight goes after a few seconds of no presses (OK or Down brings it back). */
    private final Runnable idleHide = new Runnable() { @Override public void run() { if (controlsMode) leaveControls(); } };

    private void leaveControls() {
        ui.removeCallbacks(idleHide);
        controlsMode = false;
        cursor.hl = null;
        mouse(MotionEvent.ACTION_HOVER_EXIT, cursor.x, cursor.y);
        if (!pointerMode) cursor.setVisibility(View.GONE);
    }

    /** A real mouse event (hover or left click), so players show their controls and menus react as with a mouse.
     *  Native input reaches players embedded from other sites, which page scripts can't. */
    private void mouse(int action, float x, float y) {
        View target = fullscreenView != null ? fullscreenView : web;
        long now = SystemClock.uptimeMillis();
        if (action == MotionEvent.ACTION_DOWN) downTime = now;
        MotionEvent.PointerProperties[] pp = { new MotionEvent.PointerProperties() };
        pp[0].id = 0; pp[0].toolType = MotionEvent.TOOL_TYPE_MOUSE;
        MotionEvent.PointerCoords[] pc = { new MotionEvent.PointerCoords() };
        pc[0].x = x; pc[0].y = y; pc[0].pressure = (action == MotionEvent.ACTION_DOWN) ? 1f : 0f; pc[0].size = 1f;
        boolean press = action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_UP;
        int buttons = action == MotionEvent.ACTION_DOWN ? MotionEvent.BUTTON_PRIMARY : 0;
        MotionEvent ev = MotionEvent.obtain(press ? downTime : now, now, action, 1, pp, pc, 0, buttons, 1f, 1f, 0, 0,
                android.view.InputDevice.SOURCE_MOUSE, 0);
        if (press) {
            target.dispatchTouchEvent(ev);

        } else {
            target.dispatchGenericMotionEvent(ev);
        }
        ev.recycle();
    }

    // ---------- snapping onto the player's real buttons ----------
    // Players embedded from other sites can't be read by Aurora, so it looks at the screen itself:
    // it copies the strip around the pointer, finds each white icon or label in it, and jumps to the next one.
    private final android.os.Handler ui = new android.os.Handler(android.os.Looper.getMainLooper());
    private boolean snapBusy = false;
    private float lastX = -1, lastY = -1;          // the last player button used, for when the controls come back
    private long lastPress = 0;

    private void snap(final int dx, final int dy, final float sx, final float sy) {
        if (snapBusy) return;
        // Keep the player's controls awake, then look once they're drawn.
        mouse(MotionEvent.ACTION_HOVER_MOVE, cursor.x + 1, cursor.y);
        snapBusy = true;
        long now = SystemClock.uptimeMillis(); boolean awake = cursor.hl != null && now - lastPress < 2500; lastPress = now;
        ui.postDelayed(new Runnable() { @Override public void run() { snapNow(dx, dy, sx, sy); } }, awake ? 40 : 140);
    }

    private void snapNow(final int dx, final int dy, final float sx, final float sy) {
        final android.graphics.RectF box = controlsBox();
        View target = fullscreenView != null ? fullscreenView : web;
        int[] loc = new int[2]; target.getLocationInWindow(loc);
        final int ox = loc[0], oy = loc[1];
        final boolean vertical = dy != 0;
        android.graphics.RectF area;
        if (dx == 0 && dy == 0) {               // just arrived: the bottom strip of the player
            area = new android.graphics.RectF(box.left, box.bottom - Math.max(box.height() * 0.16f, 70f), box.right, box.bottom);
            if (lastY >= 0 && lastY < area.top) lastX = -1;          // that button was in a menu that has since closed
        } else if (!vertical) {                 // along the bar: a strip at the pointer's height
            float half = Math.max(box.height() * 0.045f, 28f);
            area = new android.graphics.RectF(box.left, cursor.y - half, box.right, cursor.y + half);
        } else {                                // up and down: a column around the pointer (menus are lists)
            area = new android.graphics.RectF(box);
        }
        int W = getWindow().getDecorView().getWidth(), H = getWindow().getDecorView().getHeight();
        final android.graphics.Rect src = new android.graphics.Rect(
                Math.max(0, (int) area.left + ox), Math.max(0, (int) area.top + oy),
                Math.min(W, (int) area.right + ox), Math.min(H, (int) area.bottom + oy));
        if (src.width() < 8 || src.height() < 8 || Build.VERSION.SDK_INT < 26) { step(dx, dy, sx, sy); return; }
        final int sc = 2;
        final android.graphics.Bitmap bm = android.graphics.Bitmap.createBitmap(Math.max(1, src.width() / sc), Math.max(1, src.height() / sc), android.graphics.Bitmap.Config.ARGB_8888);
        try {
            android.view.PixelCopy.request(getWindow(), src, bm, new android.view.PixelCopy.OnPixelCopyFinishedListener() {
                @Override public void onPixelCopyFinished(int result) {
                    android.graphics.RectF hit = null;
                    boolean gapped = false; float spacing = 0; long sig = 0;
                    if (result == android.view.PixelCopy.SUCCESS && controlsMode) {
                        float px = (cursor.x + ox - src.left) / sc, py = (cursor.y + oy - src.top) / sc;
                        float want = (dx == 0 && dy == 0 && lastX >= 0) ? (lastX + ox - src.left) / sc : px;
                        hit = vertical ? findRow(bm, px, py, dy) : findIcon(bm, (dx == 0 && dy == 0) ? (lastX >= 0 ? want : -1) : px, dx);
                        if (vertical) {
                            gapped = rowGapped; spacing = rowSpacing * sc;
                            float half = Math.max(60f, rowSpacing * 1.6f), wide = 160f / sc;
                            sigBox = new android.graphics.Rect((int) (px - wide), (int) (py - half), (int) (px + wide), (int) (py + half));
                            sig = signature(bm);
                        }
                    }
                    bm.recycle();
                    if (hit != null) hit.set(hit.left * sc + src.left - ox, hit.top * sc + src.top - oy, hit.right * sc + src.left - ox, hit.bottom * sc + src.top - oy);
                    // The next item is further than a row away (or there's none): the list may carry on out of sight.
                    // Scroll it a row, like a mouse wheel, and keep the highlight where it is; jump on only if nothing moved.
                    if (vertical && gapped && controlsMode) { scrollList(dy, spacing > 0 ? spacing : 110f, src, ox, oy, sc, sig, hit, sx, sy); return; }
                    if (hit != null) { applyHit(hit, vertical); snapBusy = false; }
                    else step(dx, dy, sx, sy);
                }
            }, ui);
        } catch (Exception e) { bm.recycle(); step(dx, dy, sx, sy); }
    }

    /** Nothing to snap to (or the screen couldn't be read): move a fixed distance instead. */
    private void step(int dx, int dy, float sx, float sy) {
        snapBusy = false;
        if (dx == 0 && dy == 0) return;
        android.graphics.RectF r = controlsBox();
        cursor.hl = null;
        cursor.x = Math.max(r.left + 4, Math.min(r.right - 4, cursor.x + dx * sx));
        cursor.y = Math.max(r.top + 4, Math.min(r.bottom - 4, cursor.y + dy * sy));
        cursor.invalidate();
        mouse(MotionEvent.ACTION_HOVER_MOVE, cursor.x, cursor.y);
    }

    /** Player icons and labels are white or light grey. */
    private static boolean light(int c) {
        int r = (c >> 16) & 255, g = (c >> 8) & 255, b = c & 255;
        int mx = Math.max(r, Math.max(g, b)), mn = Math.min(r, Math.min(g, b));
        return mn > 165 && mx - mn < 70;
    }

    /** Along the bar: group light columns into buttons; return the next one left/right of px (dir 0 = the leftmost). */
    private static android.graphics.RectF findIcon(android.graphics.Bitmap bm, float px, int dir) {
        int w = bm.getWidth(), h = bm.getHeight();
        int[] p = new int[w * h]; bm.getPixels(p, 0, w, 0, 0, w, h);
        boolean[] lineRow = new boolean[h];
        for (int y = 0; y < h; y++) { int n = 0; for (int x = 0; x < w; x++) if (light(p[y * w + x])) n++; lineRow[y] = n > w * 0.5f; }   // progress bars
        int[] top = new int[w], bot = new int[w], cnt = new int[w];
        for (int x = 0; x < w; x++) { top[x] = h; bot[x] = -1;
            for (int y = 0; y < h; y++) if (!lineRow[y] && light(p[y * w + x])) { cnt[x]++; if (y < top[x]) top[x] = y; if (y > bot[x]) bot[x] = y; } }
        java.util.ArrayList<android.graphics.RectF> found = new java.util.ArrayList<>();
        int gap = Math.max(4, w / 160), x = 0;
        while (x < w) {
            if (cnt[x] == 0) { x++; continue; }
            int s = x, e = x, last = x, n = 0, t = h, b = -1;
            while (x < w && x - last <= gap) { if (cnt[x] > 0) { last = x; e = x; n += cnt[x]; t = Math.min(t, top[x]); b = Math.max(b, bot[x]); } x++; }
            int cw = e - s + 1;
            if (n >= 8 && cw >= 4 && cw < w * 0.3f && b - t >= 3) found.add(new android.graphics.RectF(s, t, e + 1, b + 1));
        }
        // One button, one stop: join the pieces of an icon (a speaker and its sound waves) when they sit closer
        // together than the gaps between buttons.
        for (int i = 0; i + 1 < found.size(); ) {
            android.graphics.RectF a = found.get(i), c2 = found.get(i + 1);
            float g = c2.left - a.right, hh = Math.max(a.height(), c2.height());
            boolean sameLine = Math.min(a.bottom, c2.bottom) - Math.max(a.top, c2.top) > hh * 0.3f;
            if (sameLine && g < hh * 0.32f && a.width() < hh * 1.6f && c2.width() < hh * 1.6f) { a.union(c2); found.remove(i + 1); }
            else i++;
        }
        // In a bar of icons, skip text labels like the running time: they do nothing when pressed.
        int icons = 0;
        for (android.graphics.RectF r : found) if (r.width() < r.height() * 1.9f) icons++;
        if (icons >= 3) for (int i = found.size() - 1; i >= 0; i--) { android.graphics.RectF r = found.get(i); if (r.width() > r.height() * 2.6f) found.remove(i); }
        android.graphics.RectF best = null;
        for (android.graphics.RectF r : found) {
            float c = r.centerX();
            if (dir == 0 && px >= 0) { if (best == null || Math.abs(c - px) < Math.abs(best.centerX() - px)) best = r; }   // back to the last button used
            else if (dir == 0) { if (best == null || c < best.centerX()) best = r; }
            else if (dir > 0 && c > px + 3 && (best == null || c < best.centerX())) best = r;
            else if (dir < 0 && c < px - 3 && (best == null || c > best.centerX())) best = r;
        }
        return best;
    }

    private static float score(android.graphics.RectF r, float px, float py) {
        float off = px < r.left ? r.left - px : (px > r.right ? px - r.right : 0);   // sideways distance to the row
        return Math.abs(r.centerY() - py) + off * 1.5f;
    }

    /** Put the highlight on a player button or list row (page coordinates). */
    private void applyHit(android.graphics.RectF hit, boolean vertical) {
        if (!vertical || cursor.x < hit.left || cursor.x > hit.right) cursor.x = hit.centerX();
        cursor.y = hit.centerY();
        float pad = 14f;
        cursor.hl = new android.graphics.RectF(hit.left - pad, hit.top - pad, hit.right + pad, hit.bottom + pad);
        lastX = cursor.x; lastY = cursor.y;
        cursor.invalidate();
        mouse(MotionEvent.ACTION_HOVER_MOVE, cursor.x, cursor.y);
    }

    /** A mouse-wheel turn at the pointer: scrolls whatever list is under it, even inside players from other sites. */
    private void wheel(int dy, float x, float y, float px) {
        View target = fullscreenView != null ? fullscreenView : web;
        long now = SystemClock.uptimeMillis();
        MotionEvent.PointerProperties[] pp = { new MotionEvent.PointerProperties() };
        pp[0].id = 0; pp[0].toolType = MotionEvent.TOOL_TYPE_MOUSE;
        MotionEvent.PointerCoords[] pc = { new MotionEvent.PointerCoords() };
        pc[0].x = x; pc[0].y = y;
        float factor = Build.VERSION.SDK_INT >= 26 ? android.view.ViewConfiguration.get(this).getScaledVerticalScrollFactor() : 64f * getResources().getDisplayMetrics().density;
        pc[0].setAxisValue(MotionEvent.AXIS_VSCROLL, (dy > 0 ? -1f : 1f) * px / Math.max(1f, factor));
        MotionEvent ev = MotionEvent.obtain(now, now, MotionEvent.ACTION_SCROLL, 1, pp, pc, 0, 0, 1f, 1f, 0, 0, android.view.InputDevice.SOURCE_MOUSE, 0);
        target.dispatchGenericMotionEvent(ev);
        ev.recycle();
    }

    private void scrollList(final int dy, final float spacing, final android.graphics.Rect src, final int ox, final int oy, final int sc,
                            final long before, final android.graphics.RectF jump, final float sx, final float sy) {
        wheel(dy, cursor.x, cursor.y, spacing);
        ui.postDelayed(new Runnable() { @Override public void run() {
            if (!controlsMode) { snapBusy = false; return; }
            final android.graphics.Bitmap bm = android.graphics.Bitmap.createBitmap(Math.max(1, src.width() / sc), Math.max(1, src.height() / sc), android.graphics.Bitmap.Config.ARGB_8888);
            try {
                android.view.PixelCopy.request(getWindow(), src, bm, new android.view.PixelCopy.OnPixelCopyFinishedListener() {
                    @Override public void onPixelCopyFinished(int result) {
                        android.graphics.RectF here = null; boolean moved = false;
                        if (result == android.view.PixelCopy.SUCCESS) {
                            moved = signature(bm) != before;
                            if (moved) here = findRow(bm, (cursor.x + ox - src.left) / sc, (cursor.y + oy - src.top) / sc, 0);
                        }
                        bm.recycle();
                        snapBusy = false;
                        if (moved) {
                            // The list scrolled: highlight the row now under the pointer.
                            if (here != null) { here.set(here.left * sc + src.left - ox, here.top * sc + src.top - oy, here.right * sc + src.left - ox, here.bottom * sc + src.top - oy); applyHit(here, true); }
                        } else if (jump != null) applyHit(jump, true);     // end of the list: on to the next thing (e.g. Close)
                        else step(0, dy, sx, sy);
                    }
                }, ui);
            } catch (Exception e) { bm.recycle(); snapBusy = false; }
        } }, 320);
    }

    /** A cheap fingerprint of a screen strip, to tell whether a list moved. */
    private static long signature(android.graphics.Bitmap bm) { return signature(bm, sigBox); }
    /** Only the patch round the highlighted row is compared, so a video playing behind a menu doesn't count as movement. */
    private static android.graphics.Rect sigBox = null;
    private static long signature(android.graphics.Bitmap bm, android.graphics.Rect b) {
        int w = bm.getWidth(), h = bm.getHeight(); long s = 0;
        int x0 = 0, y0 = 0, x1 = w, y1 = h;
        if (b != null) { x0 = Math.max(0, b.left); y0 = Math.max(0, b.top); x1 = Math.min(w, b.right); y1 = Math.min(h, b.bottom); }
        for (int y = y0; y < y1; y += 2) for (int x = x0; x < x1; x += 3) s = s * 31 + (bm.getPixel(x, y) & 0xF0F0F0);
        return s;
    }

    // Set by findRow: is the next row further than the list's row spacing (so more rows may be out of sight)?
    private static boolean rowGapped = false;
    private static float rowSpacing = 0;

    /** Up/down: group light rows (menu items, the bar's icons) and return the next row above/below py. */
    private static android.graphics.RectF findRow(android.graphics.Bitmap bm, float px, float py, int dir) {
        int w = bm.getWidth(), h = bm.getHeight();
        int[] p = new int[w * h]; bm.getPixels(p, 0, w, 0, 0, w, h);
        int[] cnt = new int[h], lft = new int[h], rgt = new int[h];
        for (int y = 0; y < h; y++) { lft[y] = w; rgt[y] = -1;
            for (int x = 0; x < w; x++) if (light(p[y * w + x])) { cnt[y]++; if (x < lft[y]) lft[y] = x; if (x > rgt[y]) rgt[y] = x; } }
        java.util.ArrayList<android.graphics.RectF> rows = new java.util.ArrayList<>();
        int gap = Math.max(3, h / 200), y = 0;
        while (y < h) {
            if (cnt[y] == 0) { y++; continue; }
            int s = y, e = y, last = y, n = 0, l = w, r = -1;
            while (y < h && y - last <= gap) { if (cnt[y] > 0) { last = y; e = y; n += cnt[y]; l = Math.min(l, lft[y]); r = Math.max(r, rgt[y]); } y++; }
            int rh = e - s + 1;
            boolean thinLine = rh <= 4 && (r - l) > w * 0.85f;          // a progress bar: never a target
            if (n >= 8 && rh >= 3 && rh < h * 0.15f && !thinLine) rows.add(new android.graphics.RectF(l, s, r + 1, e + 1));
        }
        // The row the highlight is on now, and its neighbour on the other side (for the list's row spacing).
        android.graphics.RectF cur = null;
        for (android.graphics.RectF r : rows) if (cur == null || score(r, px, py) < score(cur, px, py)) cur = r;
        if (dir == 0) { rowGapped = false; return cur != null && Math.abs(cur.centerY() - py) < h * 0.12f ? cur : null; }
        android.graphics.RectF best = null, prev = null;
        for (android.graphics.RectF r : rows) {
            float c = r.centerY();
            boolean ahead = dir > 0 ? c > py + 3 : c < py - 3, behind = dir > 0 ? c < py - 3 : c > py + 3;
            boolean sameCol = !(r.right < px - w * 0.25f || r.left > px + w * 0.25f) || (px >= r.left && px <= r.right);
            if (ahead && (best == null || score(r, px, py) < score(best, px, py))) best = r;
            if (behind && sameCol && (prev == null || Math.abs(c - py) < Math.abs(prev.centerY() - py))) prev = r;
        }
        rowSpacing = (cur != null && prev != null) ? Math.abs(cur.centerY() - prev.centerY()) : 0;
        rowGapped = rowSpacing > 0 && (best == null || Math.abs(best.centerY() - py) > rowSpacing * 1.45f);
        return best;
    }

    private long downTime;
    private void click(float x, float y, int action) {
        View target = fullscreenView != null ? fullscreenView : web;
        long now = SystemClock.uptimeMillis();
        if (action == MotionEvent.ACTION_DOWN) downTime = now;
        MotionEvent ev = MotionEvent.obtain(downTime, now, action, x, y, 0);
        ev.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
        target.dispatchTouchEvent(ev);
        ev.recycle();
        if (action == MotionEvent.ACTION_DOWN) cursor.pulse();
    }

    /** This process keeps its own web data folder (Android won't let two processes share one). */
    static void ownFolder() {
        if (!dirSet && Build.VERSION.SDK_INT >= 28) {
            try { WebView.setDataDirectorySuffix("site"); } catch (Exception ignored) { }
            dirSet = true;
        }
    }

    private String readAsset(String name) { return asset(this, name); }
    static String asset(Context c, String name) {
        try {
            BufferedReader r = new BufferedReader(new InputStreamReader(c.getAssets().open(name), "UTF-8"));
            StringBuilder sb = new StringBuilder(); String line;
            while ((line = r.readLine()) != null) sb.append(line).append('\n');
            r.close();
            return sb.toString();
        } catch (Exception e) { return ""; }
    }

    // ---------- ad blocking ----------
    private String hideHost = null, hideJs = null;

    /** Hides ad boxes and fake buttons on the page (the same on-page rules Chrome ad blockers use). */
    private void hideAds(WebView v, String url) {
        String host = url == null ? null : Uri.parse(url).getHost();
        if (host == null) return;
        if (!AdBlock.isLoaded()) return;                      // the next page event will catch it
        if (!host.equals(hideHost)) { hideHost = host; hideJs = AdBlock.hideScript(host); }
        v.evaluateJavascript(hideJs, null);
    }

    /** "www.example.co.uk" -> "example.co.uk", "player.example.com" -> "example.com". */
    static String baseDomain(String host) {
        if (host == null) return "";
        String[] p = host.toLowerCase().split("\\.");
        if (p.length <= 2) return host.toLowerCase();
        String last2 = p[p.length - 2] + "." + p[p.length - 1];
        boolean twoPartTld = p[p.length - 1].length() == 2 && (p[p.length - 2].length() <= 3);
        return twoPartTld && p.length >= 3 ? p[p.length - 3] + "." + last2 : last2;
    }

    // ---------- loading screen ----------
    /**
     * A thin green progress bar along the top as you move between pages. (The first load shows
     * Aurora's own opening screen through the see-through window instead.)
     */
    private static class Loading extends View {
        private final String title;
        private final Paint bg = new Paint(), name = new Paint(Paint.ANTI_ALIAS_FLAG), sub = new Paint(Paint.ANTI_ALIAS_FLAG),
                track = new Paint(Paint.ANTI_ALIAS_FLAG), bar = new Paint(Paint.ANTI_ALIAS_FLAG);
        private boolean first = false, fading = false;
        private int pct = 0;
        private long start = SystemClock.uptimeMillis(), fadeAt = 0;

        Loading(Context c, String title) {
            super(c);
            this.title = title == null ? "" : title;
            float d = c.getResources().getDisplayMetrics().widthPixels / 1920f;
            bg.setColor(0xFF111215);
            name.setColor(Color.WHITE); name.setTextSize(64 * d); name.setTextAlign(Paint.Align.CENTER);
            name.setTypeface(android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD));
            sub.setColor(0xFF949496); sub.setTextSize(26 * d); sub.setTextAlign(Paint.Align.CENTER);
            track.setColor(0x1FFFFFFF); bar.setColor(0xFF8FE3A0);
        }

        void progress(int p, boolean pageShowing) {
            pct = p;
            setVisibility(pageShowing && p < 100 ? VISIBLE : GONE);
            invalidate();
        }

        @Override protected void onDraw(Canvas c) {
            long now = SystemClock.uptimeMillis();
            float w = getWidth(), h = getHeight();
            if (first) {
                if (!fading && now - start > 8000) { fading = true; fadeAt = now; }   // a slow site: show what's there
                float a = fading ? Math.max(0f, 1f - (now - fadeAt) / 350f) : 1f;
                if (a <= 0f) { first = false; setVisibility(pct < 100 ? VISIBLE : GONE); invalidate(); return; }
                int al = (int) (255 * a);
                bg.setAlpha(al); name.setAlpha(al); sub.setAlpha((int) (al * .9f)); track.setAlpha((int) (31 * a)); bar.setAlpha(al);
                c.drawRect(0, 0, w, h, bg);
                c.drawText(title, w / 2, h * .46f, name);
                c.drawText("Ad blocker on", w / 2, h * .46f + sub.getTextSize() * 2f, sub);
                float bw = w * .14f, bx = (w - bw) / 2, by = h * .62f, bh = Math.max(4, h / 270);
                c.drawRoundRect(bx, by, bx + bw, by + bh, bh, bh, track);
                float t = ((now - start) % 1100) / 1100f, seg = bw * .4f, x = bx - seg + (bw + seg) * t;
                c.save(); c.clipRect(bx, by, bx + bw, by + bh);
                c.drawRoundRect(x, by, x + seg, by + bh, bh, bh, bar);
                c.restore();
                postInvalidateOnAnimation();
            } else {
                if (pct >= 100) { setVisibility(GONE); return; }
                bar.setAlpha(255);
                c.drawRect(0, 0, w * Math.max(.08f, pct / 100f), Math.max(4, h / 270), bar);
            }
        }
    }

    // ---------- the pointer ----------
    private static class Cursor extends View {
        float x, y;
        android.graphics.RectF hl;                       // the player button the pointer is on
        private final Paint box = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
        { box.setColor(0xFFFFFFFF); box.setStyle(Paint.Style.STROKE); box.setStrokeWidth(5f); box.setShadowLayer(14f, 0, 0, 0xFF8FE3A0);
          glow.setColor(0x2EFFFFFF); glow.setStyle(Paint.Style.FILL); setLayerType(LAYER_TYPE_SOFTWARE, null); }
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), edge = new Paint(Paint.ANTI_ALIAS_FLAG), ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path arrow = new Path();
        private long pulseAt = 0;

        Cursor(Context c) {
            super(c);
            fill.setColor(Color.WHITE);
            edge.setColor(Color.BLACK); edge.setStyle(Paint.Style.STROKE); edge.setStrokeWidth(3f);
            ring.setColor(0xFF8FE3A0); ring.setStyle(Paint.Style.STROKE); ring.setStrokeWidth(5f);
            float s = c.getResources().getDisplayMetrics().density * 1.4f;
            arrow.moveTo(0, 0); arrow.lineTo(0, 22 * s); arrow.lineTo(6 * s, 16.5f * s); arrow.lineTo(10 * s, 25 * s);
            arrow.lineTo(13.5f * s, 23.5f * s); arrow.lineTo(9.5f * s, 15 * s); arrow.lineTo(17 * s, 15 * s); arrow.close();
        }

        @Override protected void onSizeChanged(int w, int h, int ow, int oh) { if (x == 0 && y == 0) { x = w / 2f; y = h / 2f; } }

        void move(float dx, float dy, WebView web) {
            float nx = x + dx, ny = y + dy, w = getWidth(), h = getHeight(), margin = h * 0.04f;
            // At the top or bottom edge, scroll the page instead.
            if (ny > h - margin) { web.evaluateJavascript("window.scrollBy(0," + Math.round(dy * 3) + ")", null); ny = h - margin; }
            if (ny < margin) { web.evaluateJavascript("window.scrollBy(0," + Math.round(dy * 3) + ")", null); ny = margin; }
            x = Math.max(0, Math.min(w - 2, nx)); y = Math.max(0, Math.min(h - 2, ny));
            invalidate();
        }

        void pulse() { pulseAt = SystemClock.uptimeMillis(); invalidate(); }

        @Override protected void onDraw(Canvas c) {
            long age = SystemClock.uptimeMillis() - pulseAt;
            if (hl != null) {
                // Player buttons: a TV-style highlight round the button, no mouse arrow.
                float press = age < 220 ? 1f - age / 220f : 0f;          // a quick squeeze when OK is pressed
                float in = 4f * press;
                android.graphics.RectF r = new android.graphics.RectF(hl.left + in, hl.top + in, hl.right - in, hl.bottom - in);
                c.drawRoundRect(r, 14f, 14f, glow);
                c.drawRoundRect(r, 14f, 14f, box);
                if (press > 0) postInvalidateDelayed(16);
                return;
            }
            if (age < 300) {
                ring.setAlpha((int) (255 * (1 - age / 300f)));
                c.drawCircle(x, y, 10 + age / 8f, ring);
                postInvalidateDelayed(16);
            }
            c.save(); c.translate(x, y);
            c.drawPath(arrow, fill); c.drawPath(arrow, edge);
            c.restore();
        }
    }
}

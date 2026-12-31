package com.greener.aurora;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Collections;

/**
 * Ambiance: one scene, full screen. The window is see-through until the video is really moving, so the still
 * picture Home put up stays on screen and the video fades in over it. OK turns the sound on or off, Back leaves,
 * and nothing else does anything.
 */
public class AmbiActivity extends Activity {
    private static final String BASE = "https://com.greener.aurora/";     // YouTube wants to know which app is showing its player
    private WebView web;
    private FrameLayout root;
    private TextView note;
    private ImageView still;
    private View line;
    private boolean quiet = false, silent = false, playing = false;
    private int tries = 0;
    private String video;
    private int from;

    @Override
    protected void onCreate(Bundle state) {
        SiteActivity.ownFolder();
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON | WindowManager.LayoutParams.FLAG_FULLSCREEN);
        video = getIntent().getStringExtra("video");
        quiet = silent = getIntent().getBooleanExtra("silent", false);      // its sound is music: scenes only play natural sound
        from = getIntent().getIntExtra("from", 0);
        if (video == null || !video.matches("[A-Za-z0-9_-]{11}")) { finish(); return; }

        final Context app = getApplicationContext();
        new Thread(new Runnable() { @Override public void run() { AdBlock.load(app); SiteActivity.freeMemory(app); } }).start();

        root = new FrameLayout(this);
        web = new WebView(this);
        web.setBackgroundColor(Color.BLACK);
        web.setAlpha(.01f);                       // drawn, so the video runs, but not visible yet
        web.setFocusable(false);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        s.setUserAgentString(s.getUserAgentString().replace("; wv", "").replace("Mobile ", ""));
        try {
            String js = SiteActivity.asset(this, "yt-tv.js") + "\n" + SiteActivity.asset(this, "ambi.js");
            androidx.webkit.WebViewCompat.addDocumentStartJavaScript(web, js, Collections.singleton("*"));
        } catch (Throwable t) { android.util.Log.w("AuroraAmbi", "scripts unavailable: " + t); }
        web.addJavascriptInterface(new Object() {
            @JavascriptInterface public void playing() { runOnUiThread(new Runnable() { @Override public void run() { show(); } }); }
        }, "Ambi");
        web.setWebViewClient(new WebViewClient() {
            @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest req) {
                String host = req.getUrl().getHost();
                if ((host != null && host.endsWith("googlevideo.com"))) return null;
                AdBlock.load(app);
                if (AdBlock.blocks(req.getUrl(), req.isForMainFrame())) return new WebResourceResponse("text/plain", "utf-8", new ByteArrayInputStream(new byte[0]));
                return null;
            }
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest req) {
                Uri u = req.getUrl();
                return req.isForMainFrame() || u.getScheme() == null || !u.getScheme().startsWith("http");      // a scene never goes anywhere else
            }
            @Override public boolean onRenderProcessGone(WebView v, android.webkit.RenderProcessGoneDetail d) {
                if (web != null) { root.removeView(web); web.destroy(); web = null; }
                finish();
                return true;
            }
        });
        FrameLayout.LayoutParams full = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        still = new ImageView(this);              // Home sleeps behind this screen and can lose its picture, so keep one here too
        still.setScaleType(ImageView.ScaleType.CENTER_CROP);
        still.setAlpha(0f);
        root.addView(still, full);
        root.addView(web, full);
        line = new Line(this);
        int sw = getResources().getDisplayMetrics().widthPixels, sh = getResources().getDisplayMetrics().heightPixels;
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(sw / 10, Math.max(4, sh / 180), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        lp.bottomMargin = sh / 12;
        root.addView(line, lp);
        getStill();

        note = new TextView(this);
        note.setTextColor(Color.WHITE);
        note.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 18);
        try { note.setTypeface(android.graphics.Typeface.createFromAsset(getAssets(), "fonts/Archivo.ttf")); } catch (Exception ignored) { }
        note.setShadowLayer(16, 0, 1, 0xCC000000);
        note.setAlpha(0f);
        FrameLayout.LayoutParams np = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        np.bottomMargin = getResources().getDisplayMetrics().heightPixels / 14;
        root.addView(note, np);
        setContentView(root);
        fullScreen();
        load();
    }

    /** The scene's still picture: the same one Home shows, so there's nothing to see when this takes over. */
    private void getStill() {
        new Thread(new Runnable() { @Override public void run() {
            for (String size : new String[]{ "maxres2", "hq2" }) {
                HttpURLConnection c = null;
                try {
                    c = (HttpURLConnection) new URL("https://i.ytimg.com/vi/" + video + "/" + size + ".jpg").openConnection();
                    c.setConnectTimeout(6000); c.setReadTimeout(6000);
                    if (c.getResponseCode() != 200) continue;
                    final Bitmap b;
                    try (InputStream in = c.getInputStream()) { b = BitmapFactory.decodeStream(in); }
                    if (b == null) continue;
                    runOnUiThread(new Runnable() { @Override public void run() {
                        if (playing || isFinishing()) return;
                        still.setImageBitmap(b);
                        still.animate().alpha(1f).setDuration(300).start();
                    } });
                    return;
                } catch (Exception ignored) { } finally { if (c != null) c.disconnect(); }
            }
        } }).start();
    }

    /** A thin line with a brighter piece gliding along it: the scene is on its way. */
    private static class Line extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        Line(Context c) { super(c); }
        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), r = h / 2, seg = w * .35f;
            double t = (SystemClock.uptimeMillis() % 1800) / 1800.0;
            float x = (float) ((w - seg) * (1 - Math.cos(t * 2 * Math.PI)) / 2);
            p.setColor(0x73000000); c.drawRoundRect(0, 0, w, h, r, r, p);
            p.setColor(0x4DFFFFFF); c.drawRoundRect(0, 0, w, h, r, r, p);
            p.setColor(Color.WHITE); c.drawRoundRect(x, 0, x + seg, h, r, r, p);
            if (getVisibility() == VISIBLE) postInvalidateOnAnimation();
        }
    }

    private void hideLine() {
        line.animate().alpha(0f).setDuration(300).withEndAction(new Runnable() { @Override public void run() { line.setVisibility(View.GONE); } }).start();
    }

    private void load() {
        if (web == null) return;
        tries++;
        web.loadDataWithBaseURL(BASE, "<!doctype html><meta name=referrer content=strict-origin-when-cross-origin>"
                + "<style>html,body,iframe{margin:0;width:100%;height:100%;border:0;background:#000;overflow:hidden;display:block}</style>"
                + "<iframe id=f allow='autoplay; encrypted-media' src='https://www.youtube.com/embed/" + video
                + "?autoplay=1&controls=0&disablekb=1&fs=0&rel=0&iv_load_policy=3&playsinline=1&start=" + from + (silent ? "&mute=1" : "") + "'></iframe>"
                + "<script>addEventListener('message',function(e){if(e.data&&e.data.greenerPlaying)Ambi.playing()});"
                + "function greenerQuiet(q){document.getElementById('f').contentWindow.postMessage({greenerQuiet:q},'*')}</script>", "text/html", "utf-8", null);
        root.postDelayed(new Runnable() { @Override public void run() {
            if (playing || web == null) return;
            if (tries < 2) load(); else { hideLine(); say("This scene won\u2019t load at the moment", false); }       // the still picture stays up
        } }, 25000);
    }

    /** The picture is moving: fade it in, then go solid so Home isn't drawn behind it. */
    private void show() {
        if (web == null) return;
        if (playing) return;
        playing = true;
        note.animate().alpha(0f).setDuration(200).start();
        hideLine();
        web.animate().alpha(1f).setDuration(900).withEndAction(new Runnable() { @Override public void run() {
            root.setBackgroundColor(Color.BLACK);
            still.setImageDrawable(null);
            still.setVisibility(View.GONE);
            if (Build.VERSION.SDK_INT >= 30) { try { setTranslucent(false); } catch (Exception ignored) { } }
        } }).start();
    }

    private void say(String t, final boolean brief) {
        note.animate().cancel();
        note.setText(t);
        note.animate().alpha(1f).setStartDelay(0).setDuration(200).withEndAction(new Runnable() { @Override public void run() {
            if (brief) note.animate().alpha(0f).setStartDelay(1400).setDuration(500).start();
        } }).start();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        int k = e.getKeyCode();
        boolean press = e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0;
        switch (k) {
            case KeyEvent.KEYCODE_BACK:
                if (e.getAction() == KeyEvent.ACTION_UP) finish();
                return true;
            case KeyEvent.KEYCODE_DPAD_CENTER: case KeyEvent.KEYCODE_ENTER: case KeyEvent.KEYCODE_NUMPAD_ENTER:
                if (press && web != null && playing && !silent) {
                    quiet = !quiet;
                    web.evaluateJavascript("greenerQuiet(" + quiet + ")", null);
                    say(quiet ? "Sound off" : "Sound on", true);
                }
                return true;
            case KeyEvent.KEYCODE_VOLUME_UP: case KeyEvent.KEYCODE_VOLUME_DOWN: case KeyEvent.KEYCODE_VOLUME_MUTE:
                return super.dispatchKeyEvent(e);
            default:
                return true;                      // no pause, no skipping
        }
    }

    private void fullScreen() {
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }

    @Override public void finish() { super.finish(); overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out); }
    @Override protected void onResume() { super.onResume(); fullScreen(); if (web != null) web.onResume(); }
    @Override protected void onPause() { super.onPause(); if (web != null) web.onPause(); }
    @Override protected void onDestroy() { if (web != null) { web.stopLoading(); web.destroy(); web = null; } super.onDestroy(); }
}

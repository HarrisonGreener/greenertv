package com.greener.aurora;

import android.content.Context;
import android.net.Uri;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Aurora's ad blocker, built from the same public lists Chrome ad blockers use
 * (EasyList, EasyPrivacy, uBlock filters, Peter Lowe's list):
 *  - blocks requests to ~100,000 ad and tracking domains, and to ad file patterns wherever they're hosted;
 *  - hides ad boxes and fake buttons on the page itself (cosmetic rules);
 *  - refreshes the lists from the internet once a week.
 * The copy built into the app is used until the first refresh succeeds.
 */
final class AdBlock {
    private static final String[][] SOURCES = {
        { "https://easylist.to/easylist/easylist.txt" },
        { "https://easylist.to/easylist/easyprivacy.txt" },
        { "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/filters.txt" },
        { "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/badware.txt" },
        { "https://pgl.yoyo.org/adservers/serverlist.php?hostformat=nohtml&showintro=0&mimetype=plaintext" },
    };
    private static final long WEEK = 7L * 24 * 3600 * 1000;

    private static volatile boolean loaded = false;
    private static Set<String> domains = new HashSet<>(), allow = new HashSet<>();
    private static String[] paths = new String[0];
    private static String genericCss = "";
    private static Map<String, List<String>> siteHide = new HashMap<>();

    private AdBlock() { }

    static boolean isLoaded() { return loaded; }

    // ---------- loading ----------
    static synchronized void load(Context c) {
        if (loaded) return;
        File dir = new File(c.getFilesDir(), "adlists");
        Set<String> d = new HashSet<>(150000), a = new HashSet<>();
        List<String> p = new ArrayList<>(), hide = new ArrayList<>();
        boolean fromUpdate = new File(dir, "adblock-domains.txt").exists();
        readInto(c, dir, "adblock-domains.txt", fromUpdate, d);
        readInto(c, null, "adblock.txt", false, d);                 // Aurora's own extra list
        readInto(c, dir, "adblock-allow.txt", fromUpdate, a);
        readInto(c, dir, "adblock-paths.txt", fromUpdate, p);
        readInto(c, dir, "adblock-hide.txt", fromUpdate, hide);
        d.removeAll(a);

        StringBuilder css = new StringBuilder();
        Map<String, List<String>> site = new HashMap<>();
        for (String h : hide) {
            int i = h.indexOf("##");
            if (i < 0) { css.append(h).append("{display:none!important}\n"); continue; }
            String sel = h.substring(i + 2);
            for (String dom : h.substring(0, i).split(",")) {
                List<String> l = site.get(dom);
                if (l == null) site.put(dom, l = new ArrayList<>());
                l.add(sel);
            }
        }
        domains = d; allow = a; paths = p.toArray(new String[0]); genericCss = css.toString(); siteHide = site;
        loaded = true;
    }

    private static void readInto(Context c, File dir, String name, boolean fromDir, java.util.Collection<String> out) {
        try {
            InputStream in = fromDir ? new java.io.FileInputStream(new File(dir, name)) : c.getAssets().open(name);
            BufferedReader r = new BufferedReader(new InputStreamReader(in, "UTF-8"), 1 << 16);
            String line;
            while ((line = r.readLine()) != null) {
                // "!" starts a comment. A "#" line is a comment only in Aurora's own adblock.txt:
                // in the hiding rules it's an ID selector such as #ad_banner.
                if (line.isEmpty() || line.charAt(0) == '!' || line.charAt(0) == '#' && !name.equals("adblock-hide.txt")) continue;
                out.add(name.equals("adblock-hide.txt") ? line : line.trim().toLowerCase());
            }
            r.close();
        } catch (Exception ignored) { }
    }

    // ---------- matching ----------
    /** True if a request should be dropped. */
    static boolean blocks(Uri u, boolean mainFrame) {
        String host = u.getHost();
        if (host == null) return false;
        host = host.toLowerCase();
        if (listed(allow, host)) return false;
        if (listed(domains, host)) return true;
        if (mainFrame) return false;
        String rest = (u.getEncodedPath() == null ? "" : u.getEncodedPath()) + (u.getEncodedQuery() == null ? "" : "?" + u.getEncodedQuery());
        rest = rest.toLowerCase();
        for (String frag : paths) if (rest.indexOf(frag) >= 0) return true;
        return false;
    }

    static boolean blocksHost(String host) {
        if (host == null) return false;
        host = host.toLowerCase();
        return !listed(allow, host) && listed(domains, host);
    }

    private static boolean listed(Set<String> set, String host) {
        while (true) {
            if (set.contains(host)) return true;
            int dot = host.indexOf('.');
            if (dot < 0 || dot == host.length() - 1) return false;
            host = host.substring(dot + 1);
        }
    }

    /** The page script that hides ad boxes: the rules for every site, plus this site's own. */
    static String hideScript(String host) {
        StringBuilder css = new StringBuilder(genericCss.length() + 4096).append(genericCss);
        String h = host == null ? "" : host.toLowerCase();
        while (!h.isEmpty()) {
            List<String> l = siteHide.get(h);
            if (l != null) for (String s : l) css.append(s).append("{display:none!important}\n");
            int dot = h.indexOf('.');
            if (dot < 0) break;
            h = h.substring(dot + 1);
        }
        return "(function(){if(document.getElementById('aurora-hide'))return;var s=document.createElement('style');s.id='aurora-hide';s.textContent="
                + org.json.JSONObject.quote(css.toString())
                + ";(document.head||document.documentElement).appendChild(s);})()";
    }

    // ---------- weekly refresh ----------
    static void refreshIfDue(final Context c) {
        final File dir = new File(c.getFilesDir(), "adlists");
        File stamp = new File(dir, "built");
        if (stamp.exists() && System.currentTimeMillis() - stamp.lastModified() < WEEK) return;
        new Thread(new Runnable() { @Override public void run() {
            try { refresh(c, dir); } catch (Exception ignored) { }
        } }).start();
    }

    private static final Pattern HOST = Pattern.compile("^[a-z0-9.-]+\\.[a-z0-9-]{2,}$");
    private static final Pattern NET = Pattern.compile("^\\|\\|([a-z0-9.-]+)\\^?\\|?$");
    private static final Pattern OPT_BAD = Pattern.compile("domain=|from=|to=|redirect|removeparam|csp=|header=|permissions=|denyallow|method=|rewrite|replace=");
    private static final Pattern OPT_OK = Pattern.compile("^(third-party|3p|script|image|stylesheet|css|subdocument|frame|xmlhttprequest|xhr|media|object|ping|popup|other|font|websocket|all|important|document|doc)$");
    private static final Pattern EXT = Pattern.compile(":-abp-|:has-text|:xpath|:upward|:matches-|:remove\\(|:style\\(|:watch-attr|:min-text-length|:others|:if\\(|:if-not|:nth-ancestor|:contains\\(|\\+js\\(");
    private static final Pattern FRAG = Pattern.compile("^[a-z0-9/_.=?&-]+$");

    private static boolean optsOk(String o) {
        if (o.isEmpty()) return true;
        for (String x : o.split(",")) {
            if (x.equals("~third-party") || x.equals("~3p")) return false;
            if (!OPT_OK.matcher(x.startsWith("~") ? x.substring(1) : x).matches()) return false;
        }
        return true;
    }

    /** Same rules as tools/build-adlists.js, so the stick builds the same lists the PC does. */
    private static void refresh(Context c, File dir) throws Exception {
        Set<String> block = new HashSet<>(150000), allowS = new HashSet<>(), pathS = new HashSet<>(), seen = new HashSet<>();
        List<String> hide = new ArrayList<>();
        int ok = 0;
        for (String[] src : SOURCES) {
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(src[0]).openConnection();
                conn.setConnectTimeout(15000); conn.setReadTimeout(60000);
                if (conn.getResponseCode() != 200) continue;
                BufferedReader r = new BufferedReader(new InputStreamReader(conn.getInputStream(), "UTF-8"), 1 << 16);
                String line;
                while ((line = r.readLine()) != null) {
                    line = line.trim();
                    if (line.isEmpty() || line.charAt(0) == '!' || line.charAt(0) == '[' || line.charAt(0) == '#' && !line.startsWith("##")) continue;
                    String low = line.toLowerCase();
                    if (HOST.matcher(low).matches()) { block.add(low); continue; }
                    int ci = line.indexOf("##");
                    if (ci >= 0 && !line.contains("#@#")) {
                        String doms = line.substring(0, ci), sel = line.substring(ci + 2);
                        if (sel.isEmpty() || sel.length() > 300 || EXT.matcher(sel).find()) continue;
                        boolean bad = false;
                        if (!doms.isEmpty()) for (String dm : doms.split(",")) if (dm.startsWith("~") || !HOST.matcher(dm.replaceAll("\\.\\*$", ".com")).matches()) bad = true;
                        if (bad) continue;
                        String rule = doms.isEmpty() ? sel : doms + "##" + sel;
                        if (seen.add(rule)) hide.add(rule);
                        continue;
                    }
                    if (line.contains("#@#") || line.contains("#?#") || line.contains("#$#")) continue;
                    boolean isAllow = line.startsWith("@@");
                    if (isAllow) line = line.substring(2);
                    int di = line.lastIndexOf('$');
                    String body = di > 0 ? line.substring(0, di) : line, o = di > 0 ? line.substring(di + 1) : "";
                    if (OPT_BAD.matcher(o).find()) continue;
                    Matcher m = NET.matcher(body.toLowerCase());
                    if (m.matches() && HOST.matcher(m.group(1)).matches()) {
                        if (isAllow) allowS.add(m.group(1)); else if (optsOk(o)) block.add(m.group(1));
                        continue;
                    }
                    if (!isAllow && optsOk(o) && body.length() > 0 && "/_.-".indexOf(body.charAt(0)) >= 0) {
                        String frag = body.replaceAll("\\^$", "").replaceAll("\\*$", "").toLowerCase();
                        if (frag.length() >= 7 && FRAG.matcher(frag).matches()) pathS.add(frag);
                    }
                }
                r.close();
                ok++;
            } catch (Exception ignored) {
            } finally { if (conn != null) conn.disconnect(); }
        }
        if (ok < 3 || block.size() < 20000) return;      // a bad download: keep the lists we have
        block.removeAll(allowS);
        dir.mkdirs();
        write(new File(dir, "adblock-domains.txt"), block);
        write(new File(dir, "adblock-allow.txt"), allowS);
        write(new File(dir, "adblock-paths.txt"), pathS);
        write(new File(dir, "adblock-hide.txt"), hide);
        File stamp = new File(dir, "built");
        new FileOutputStream(stamp).close();
        stamp.setLastModified(System.currentTimeMillis());
        synchronized (AdBlock.class) { loaded = false; }
        load(c);
    }

    private static void write(File f, java.util.Collection<String> lines) throws Exception {
        File tmp = new File(f.getPath() + ".tmp");
        Writer w = new OutputStreamWriter(new FileOutputStream(tmp), "UTF-8");
        for (String s : lines) w.write(s + "\n");
        w.close();
        if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f); }
    }
}

package com.greener.aurora;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInstaller;
import android.os.Build;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Downloads an .apk from a web address and installs it with Android's PackageInstaller.
 * Fire TV shows its own "Install?" screen, so nothing installs without you pressing Install.
 */
final class Installer {
    private static final String ACTION = "com.greener.aurora.INSTALL_RESULT";
    private static boolean receiverRegistered = false;

    private Installer() { }

    static void install(final MainActivity act, String address) {
        HttpURLConnection conn = null;
        PackageInstaller.Session session = null;
        try {
            String u = address.trim();
            if (!u.startsWith("http://") && !u.startsWith("https://")) u = "https://" + u;

            // Follow redirects ourselves (HttpURLConnection won't go from http to https on its own).
            URL url = new URL(u);
            for (int hops = 0; hops < 8; hops++) {
                conn = (HttpURLConnection) url.openConnection();
                conn.setInstanceFollowRedirects(false);
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(30000);
                conn.setRequestProperty("User-Agent", "Aurora/1.0 (Fire TV)");
                int code = conn.getResponseCode();
                if (code >= 300 && code < 400 && conn.getHeaderField("Location") != null) {
                    url = new URL(url, conn.getHeaderField("Location"));
                    conn.disconnect();
                    continue;
                }
                if (code != 200) { act.report("error", "The server answered " + code + ". Check the address."); return; }
                break;
            }
            String type = conn.getContentType() == null ? "" : conn.getContentType().toLowerCase();
            if (type.startsWith("text/html")) { act.report("error", "That address is a web page, not an app file. It needs to end in .apk."); return; }

            long total = conn.getContentLengthLong();
            PackageInstaller pi = act.getPackageManager().getPackageInstaller();
            PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
            if (total > 0) params.setSize(total);
            int id = pi.createSession(params);
            session = pi.openSession(id);

            act.report("progress", "0");
            InputStream in = conn.getInputStream();
            OutputStream out = session.openWrite("app.apk", 0, total > 0 ? total : -1);
            byte[] buf = new byte[65536];
            long done = 0; int n, lastPct = -1;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                done += n;
                int pct = total > 0 ? (int) (done * 100 / total) : -1;
                if (pct != lastPct && (pct < 0 || pct % 5 == 0)) { lastPct = pct; act.report("progress", pct < 0 ? (done / 1048576) + " MB" : String.valueOf(pct)); }
            }
            session.fsync(out);
            out.close(); in.close();

            registerReceiver(act);
            Intent result = new Intent(ACTION).setPackage(act.getPackageName());
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 31) flags |= 0x02000000; // FLAG_MUTABLE: the installer adds the result to it
            PendingIntent pending = PendingIntent.getBroadcast(act, id, result, flags);
            act.report("installing", "");
            session.commit(pending.getIntentSender());
            session.close();
            session = null;
        } catch (Exception e) {
            act.report("error", "Download failed: " + e.getMessage());
            if (session != null) session.abandon();
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static synchronized void registerReceiver(final MainActivity act) {
        if (receiverRegistered) return;
        receiverRegistered = true;
        act.getApplicationContext().registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context ctx, Intent intent) {
                int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
                if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                    // Show Fire TV's own "Install?" confirmation.
                    Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
                    if (confirm != null) { confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); act.startActivity(confirm); }
                } else if (status == PackageInstaller.STATUS_SUCCESS) {
                    act.report("done", intent.getStringExtra(PackageInstaller.EXTRA_PACKAGE_NAME));
                } else {
                    String msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
                    act.report("error", status == PackageInstaller.STATUS_FAILURE_ABORTED ? "Install cancelled." : "Install failed" + (msg != null ? ": " + msg : "."));
                }
            }
        }, new IntentFilter(ACTION));
    }
}

package com.shield.app;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.os.Build;

import com.shield.app.ui.T;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * New versions of Shield App, published as Releases on GitHub (used by system-update).
 * Android only installs one signed with the same key, and always asks the person first.
 * The network calls block: call them outside the screen thread.
 */
public final class ApkUpdate {
    private static final String STATUS = "com.shield.app.INSTALL_STATUS";
    private static final long MAX = 256L * 1024 * 1024;

    private ApkUpdate() {}

    public interface Progress { void at(long done, long total); }

    /** Build of this Shield App. */
    @SuppressWarnings("deprecation")
    public static int installed(Context c) {
        try {
            return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionCode;
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            return 0;
        }
    }

    /** owner/name of the repository, from the address of the system stored in the APK. */
    private static String repo(Context c) throws IOException {
        String[] p = RootfsInstaller.readInfo(c).url.split("/");  // https://raw.githubusercontent.com/<owner>/<repo>/packages/...
        if (p.length < 5 || !p[2].equals("raw.githubusercontent.com")) throw new IOException(T.t("endereço de atualização inválido"));
        return p[3] + "/" + p[4];
    }

    /** Newest build published as a Release, or 0 when there is none. */
    public static int latest(Context c) throws IOException {
        HttpURLConnection h = (HttpURLConnection) new URL("https://github.com/" + repo(c) + "/releases/latest").openConnection();
        h.setConnectTimeout(20000);
        h.setReadTimeout(30000);
        h.setInstanceFollowRedirects(false);
        h.setRequestProperty("User-Agent", "ShieldApp/1.0");
        try {
            int code = h.getResponseCode();
            if (code == 404) return 0;
            String to = h.getHeaderField("Location");
            if (code / 100 != 3 || to == null) throw new IOException("HTTP " + code);
            Matcher m = Pattern.compile("/releases/tag/build-(\\d+)/?$").matcher(to);
            return m.find() ? Integer.parseInt(m.group(1)) : 0;
        } finally {
            h.disconnect();
        }
    }

    /** Downloads the APK of a build to the private cache of the app. */
    public static File download(Context c, int build, Progress p) throws IOException {
        String tag = "build-" + build;
        HttpURLConnection h = RootfsInstaller.connect("https://github.com/" + repo(c) + "/releases/download/" + tag + "/ShieldApp-" + tag + ".apk");
        File out = new File(c.getCacheDir(), "update.apk");
        long total = h.getContentLengthLong(), done = 0;
        try (InputStream in = h.getInputStream(); OutputStream o = new FileOutputStream(out)) {
            byte[] buf = new byte[65536];
            int r;
            while ((r = in.read(buf)) > 0) {
                o.write(buf, 0, r);
                done += r;
                if (done > MAX) throw new IOException(T.t("arquivo maior que o esperado"));
                if (p != null) p.at(done, total);
            }
        } catch (IOException e) {
            //noinspection ResultOfMethodCallIgnored
            out.delete();
            throw e;
        } finally {
            h.disconnect();
        }
        return out;
    }

    /** Hands the APK to the Android installer, which asks the person to confirm. */
    public static void install(Activity a, File apk) throws IOException {
        PackageInstaller pi = a.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams sp = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        sp.setAppPackageName(a.getPackageName());
        int id = pi.createSession(sp);
        try (PackageInstaller.Session s = pi.openSession(id)) {
            try (OutputStream o = s.openWrite("base.apk", 0, apk.length()); InputStream in = new FileInputStream(apk)) {
                byte[] buf = new byte[65536];
                int r;
                while ((r = in.read(buf)) > 0) o.write(buf, 0, r);
                s.fsync(o);
            }
            Intent back = new Intent(a, MainActivity.class).setAction(STATUS);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
            s.commit(PendingIntent.getActivity(a, 0, back, flags).getIntentSender());
        }
    }

    /** Answer of the installer: opens the confirmation, or returns a problem to show (null when there is none). */
    static String status(Activity a, Intent i) {
        if (i == null || !STATUS.equals(i.getAction())) return null;
        int st = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        if (st == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirm = i.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirm != null) a.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return null;
        }
        if (st == PackageInstaller.STATUS_SUCCESS) return null;
        if (st == PackageInstaller.STATUS_FAILURE_ABORTED) return T.t("Atualização cancelada");
        String msg = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
        return T.t("O Android não instalou a atualização: %s", msg == null ? String.valueOf(st) : msg);
    }
}

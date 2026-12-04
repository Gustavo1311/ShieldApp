package com.shield.app.hal;

import android.Manifest;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.location.Location;
import android.location.LocationManager;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.os.RemoteException;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;

import com.shield.app.ShieldNative;

import org.torproject.jni.TorService;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.SecureRandom;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

/**
 * Shield OS HAL: access to the Android hardware.
 * These static methods are called by the kernel through JNI (kernel threads).
 * The kernel already applied the privacy rules and the package permissions before
 * getting here; this layer only talks to Android.
 */
public final class Hal {
    public interface PermissionRequester {
        void refused(String permission);
    }

    private static Context ctx;
    private static volatile PermissionRequester requester;
    private static final SecureRandom rng = new SecureRandom();
    private static HandlerThread sensorThread;
    private static Handler sensorHandler;
    private static final ExecutorService locationExecutor = Executors.newSingleThreadExecutor();

    private Hal() {}

    public static synchronized void init(Context context) {
        if (ctx != null) return;
        ctx = context.getApplicationContext();
        sensorThread = new HandlerThread("shield-sensors");
        sensorThread.start();
        sensorHandler = new Handler(sensorThread.getLooper());
    }

    public static void setPermissionRequester(PermissionRequester r) {
        requester = r;
    }

    // ---------------- battery ----------------
    public static int[] battery() {
        Intent i = ctx.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (i == null) return null;
        int level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        int status = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
        int temp = i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0);
        boolean charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL;
        int pct = scale > 0 ? level * 100 / scale : level;
        return new int[] {pct, charging ? 1 : 0, temp};
    }

    // ---------------- sensors ----------------
    /** Reads one sample of the sensor and turns it off right after (nothing keeps listening in the background). */
    public static float[] sensor(int type) {
        int androidType;
        switch (type) {
            case 0: androidType = Sensor.TYPE_ACCELEROMETER; break;
            case 1: androidType = Sensor.TYPE_GYROSCOPE; break;
            case 2: androidType = Sensor.TYPE_LIGHT; break;
            case 3: androidType = Sensor.TYPE_MAGNETIC_FIELD; break;
            default: return null;
        }
        SensorManager sm = (SensorManager) ctx.getSystemService(Context.SENSOR_SERVICE);
        if (sm == null) return null;
        Sensor s = sm.getDefaultSensor(androidType);
        if (s == null) return null;
        final CountDownLatch latch = new CountDownLatch(1);
        final AtomicReference<float[]> result = new AtomicReference<>();
        SensorEventListener l = new SensorEventListener() {
            @Override
            public void onSensorChanged(SensorEvent e) {
                if (result.get() == null) {
                    float[] v = new float[3];
                    System.arraycopy(e.values, 0, v, 0, Math.min(3, e.values.length));
                    result.set(v);
                    latch.countDown();
                }
            }

            @Override
            public void onAccuracyChanged(Sensor sensor, int accuracy) {}
        };
        sm.registerListener(l, s, SensorManager.SENSOR_DELAY_FASTEST, sensorHandler);
        try {
            latch.await(1500, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ignored) {
        } finally {
            sm.unregisterListener(l);
        }
        return result.get();
    }

    // ---------------- location ----------------
    /** null = unavailable; empty array = Android permission not granted yet. */
    public static double[] location() {
        boolean fine = ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
        boolean coarse = ctx.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
        if (!fine && !coarse) {
            PermissionRequester r = requester;
            if (r != null) r.refused(Manifest.permission.ACCESS_COARSE_LOCATION);
            return new double[0];
        }
        LocationManager lm = (LocationManager) ctx.getSystemService(Context.LOCATION_SERVICE);
        if (lm == null) return null;
        Location best = null;
        try {
            for (String p : lm.getProviders(true)) {
                Location l = lm.getLastKnownLocation(p);
                if (l != null && (best == null || l.getTime() > best.getTime())) best = l;
            }
            if ((best == null || System.currentTimeMillis() - best.getTime() > 120000) && Build.VERSION.SDK_INT >= 30) {
                String provider = lm.isProviderEnabled(LocationManager.GPS_PROVIDER) ? LocationManager.GPS_PROVIDER : LocationManager.NETWORK_PROVIDER;
                final CountDownLatch latch = new CountDownLatch(1);
                final AtomicReference<Location> ref = new AtomicReference<>();
                lm.getCurrentLocation(provider, null, locationExecutor, loc -> {
                    ref.set(loc);
                    latch.countDown();
                });
                latch.await(15, TimeUnit.SECONDS);
                if (ref.get() != null) best = ref.get();
            }
        } catch (SecurityException | InterruptedException | IllegalArgumentException e) {
            return null;
        }
        if (best == null) return null;
        return new double[] {best.getLatitude(), best.getLongitude(), best.getAccuracy()};
    }

    // ---------------- vibration ----------------
    public static boolean vibrate(int ms) {
        Vibrator v = (Vibrator) ctx.getSystemService(Context.VIBRATOR_SERVICE);
        if (v == null || !v.hasVibrator()) return false;
        v.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE));
        return true;
    }

    // ---------------- device information ----------------
    public static String deviceInfo() {
        return "model=" + Build.MODEL + "\n"
                + "manufacturer=" + Build.MANUFACTURER + "\n"
                + "android=" + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")\n"
                + "abi=" + (Build.SUPPORTED_ABIS.length > 0 ? Build.SUPPORTED_ABIS[0] : "?") + "\n"
                + "hardware=" + Build.HARDWARE + "\n";
    }

    // ---------------- entropy ----------------
    public static byte[] random(int n) {
        byte[] b = new byte[n];
        rng.nextBytes(b);
        return b;
    }

    // ---------------- network ----------------
    /** Only called after the kernel firewall allowed the URL. type: of what is sent, or null to only read. */
    public static byte[] fetch(String url, String type, byte[] body) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(15000);
            c.setReadTimeout(20000);
            c.setInstanceFollowRedirects(false); // a redirect cannot get around the firewall
            c.setRequestProperty("User-Agent", "ShieldOS/1.0"); // no device data
            c.setRequestProperty("Accept", "*/*");
            if (type != null) {
                c.setDoOutput(true);
                c.setFixedLengthStreamingMode(body.length);
                c.setRequestProperty("Content-Type", type);
                c.getOutputStream().write(body);
            }
            int code = c.getResponseCode();
            InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            if (code >= 300 && code < 400) {
                out.write(("HTTP " + code + " redirecionado para: " + c.getHeaderField("Location") + "\n").getBytes());
                return out.toByteArray();
            }
            if (in != null) {
                byte[] buf = new byte[16384];
                int r;
                while ((r = in.read(buf)) > 0) {
                    out.write(buf, 0, r);
                    if (out.size() > 4 * 1024 * 1024) break;
                }
                in.close();
            }
            return out.toByteArray();
        } catch (Exception e) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    // ---------------- official packages and tools ----------------
    public interface Official {
        byte[] download(String name, int build) throws java.io.IOException;
        void openWindow(String path);
        void notice(String text);
    }

    private static volatile Official official;
    private static volatile String appKey = "";

    public static void setOfficial(String key, Official o) {
        appKey = key;
        official = o;
    }

    public static String appKey() { return appKey; }

    public static void openWindow(String path) { official.openWindow(path); }

    /** Package of a build, or the newest list of packages when build is 0. The installer checks the signature. */
    public static byte[] officialPackage(String name, int build) {
        try {
            return official.download(name, build);
        } catch (java.io.IOException e) {
            return null;
        }
    }

    public static void notice(byte[] text) { official.notice(new String(text, StandardCharsets.UTF_8)); }

    // ---------------- isolated programs ----------------

    private static final class Slot implements ServiceConnection, IBinder.DeathRecipient {
        IBinder binder;
        boolean busy;
        CountDownLatch open;

        @Override
        public void onServiceConnected(ComponentName n, IBinder b) {
            synchronized (slots) {
                if (binder != null) return;  // Android started it again after it ended
                binder = b;
            }
            try {
                b.linkToDeath(this, 0);
            } catch (RemoteException e) {
                binderDied();
            }
            open.countDown();
        }

        @Override public void onServiceDisconnected(ComponentName n) {}

        /** Only now the process can be used for another program. */
        @Override
        public void binderDied() {
            synchronized (slots) {
                dead = true;
                if (stopped) busy = false;
            }
        }

        boolean dead, stopped;
    }

    private static final Slot[] slots = new Slot[JavaService.ALL.length];

    /** Starts an isolated process. Answers its number and the descriptor of its channel, or a negative error. */
    public static long isolateStart() throws IOException, InterruptedException, RemoteException {
        Slot s = null;
        int i = 0;
        synchronized (slots) {
            while (i < slots.length && slots[i] != null && slots[i].busy) i++;
            if (i == slots.length) return -11;  // EAGAIN
            slots[i] = s = new Slot();
            s.busy = true;
            s.open = new CountDownLatch(1);
        }
        if (!ctx.bindService(new Intent(ctx, JavaService.ALL[i]), s, Context.BIND_AUTO_CREATE) || !s.open.await(20, TimeUnit.SECONDS)) {
            isolateStop(i);
            return -5;  // EIO
        }
        ParcelFileDescriptor[] p = ParcelFileDescriptor.createSocketPair();
        Parcel d = Parcel.obtain();
        try {
            p[1].writeToParcel(d, 0);
            s.binder.transact(JavaService.RUN, d, null, IBinder.FLAG_ONEWAY);
        } finally {
            d.recycle();
            p[1].close();
        }
        return (long) i << 32 | p[0].detachFd();
    }

    public static void isolateStop(int i) {
        Slot s = slots[i];
        try {
            ctx.unbindService(s);
        } catch (IllegalArgumentException e) {
            // it was never bound
        }
        synchronized (slots) {
            s.stopped = true;
            if (s.dead || s.binder == null) s.busy = false;
            if (!s.busy) return;
        }
        Parcel d = Parcel.obtain();
        try {
            s.binder.transact(JavaService.END, d, null, IBinder.FLAG_ONEWAY);
        } catch (RemoteException e) {
            // already ended
        }
        d.recycle();
    }

    // ---------------- hdownload ----------------
    private static final Object torLock = new Object();
    private static int torUsers;
    private static final ServiceConnection tor = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName n, IBinder b) {}
        @Override public void onServiceDisconnected(ComponentName n) {}
    };

    /** Starts Tor (compressed program of the signed package, already checked) and waits for it. Answers its port. */
    public static int torStart(byte[] gz) {
        synchronized (torLock) {
            if (torUsers++ == 0) {
                try {
                    File lib = TorService.library(ctx), part = new File(lib.getPath() + ".part");
                    Files.createDirectories(lib.getParentFile().toPath());
                    Files.deleteIfExists(TorService.log(ctx).toPath());
                    try (InputStream in = new GZIPInputStream(new ByteArrayInputStream(gz))) {
                        Files.copy(in, part.toPath(), StandardCopyOption.REPLACE_EXISTING);
                    }
                    // newer versions of Android only run code that nobody can change
                    if (!part.setReadOnly() || !part.renameTo(lib) || !ctx.bindService(new Intent(ctx, TorService.class), tor, Context.BIND_AUTO_CREATE))
                        throw new IOException("Tor");
                } catch (IOException e) {
                    torStop();
                    return -5;  // EIO
                }
            }
        }
        Pattern port = Pattern.compile("Socks listener listening on port (\\d+)"), done = Pattern.compile("Bootstrapped (\\d+)%");
        long moved = SystemClock.elapsedRealtime();
        for (int last = -1; SystemClock.elapsedRealtime() - moved < 90000; SystemClock.sleep(200)) {
            int p = 0, pct = 0;
            try {
                String log = new String(Files.readAllBytes(TorService.log(ctx).toPath()), StandardCharsets.UTF_8);
                for (Matcher m = port.matcher(log); m.find(); ) p = Integer.parseInt(m.group(1));
                for (Matcher m = done.matcher(log); m.find(); ) pct = Integer.parseInt(m.group(1));
            } catch (IOException ignored) {
                // Tor is still starting
            }
            if (pct != last) moved = SystemClock.elapsedRealtime();
            last = pct;
            if (!ShieldNative.step(pct, 100)) {
                torStop();
                return -4;  // EINTR
            }
            if (p > 0 && pct == 100) return p;
        }
        torStop();
        return -110;  // ETIMEDOUT
    }

    public static void torStop() {
        synchronized (torLock) {
            if (--torUsers > 0) return;
            torUsers = 0;
            try {
                ctx.unbindService(tor);  // Tor ends with the last download
            } catch (IllegalArgumentException ignored) {
                // it did not start
            }
        }
    }

    /** See Download.get. The kernel already checked the address. */
    public static String download(String url, int fd, int socks) {
        try (ParcelFileDescriptor f = ParcelFileDescriptor.adoptFd(fd); FileChannel in = new FileInputStream(f.getFileDescriptor()).getChannel();
             FileChannel out = new FileOutputStream(f.getFileDescriptor()).getChannel()) {
            return Download.get(url, in, out, socks, ShieldNative::step);
        } catch (IOException e) {
            return "disk";
        }
    }

    // ---------------- device secret ----------------
    public static byte[] deviceSecret() {
        try {
            return KeystoreSecret.get(ctx);
        } catch (Exception e) {
            return null;
        }
    }
}

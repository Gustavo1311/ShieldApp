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
import android.os.ParcelFileDescriptor;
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
import java.util.ArrayList;
import java.util.List;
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

    /** Called by the kernel for /sys/bus/usb/devices. */
    public static String usbDevices() { return Usb.list(ctx); }

    // real drives, spoken to directly (UsbDrive): partition tables and formats without Android's storage
    public static String rawList() { return UsbDrive.list(ctx); }

    public static long[] rawOpen(String name) { return UsbDrive.open(ctx, name); }

    public static byte[] rawRead(String name, long lba, int count) { return UsbDrive.read(name, lba, count); }

    public static int rawWrite(String name, long lba, byte[] data) { return UsbDrive.write(name, lba, data); }

    public static void rawClose(String name) { UsbDrive.close(name); }

    // ---------------- entropy ----------------
    public static byte[] random(int n) {
        byte[] b = new byte[n];
        rng.nextBytes(b);
        return b;
    }

    // ---------------- network ----------------
    /** Only called after the kernel firewall allowed the URL. */
    public static byte[] fetch(String url) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(15000);
            c.setReadTimeout(20000);
            c.setInstanceFollowRedirects(false); // a redirect cannot get around the firewall
            c.setRequestProperty("User-Agent", "ShieldOS/1.0"); // no device data
            c.setRequestProperty("Accept", "*/*");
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

    /** Runs a tool whose signature was already checked. It only sees Java itself, never the app or Android. */
    public static byte[] tool(byte[] dex, byte[] request) throws ReflectiveOperationException {
        Class<?> c = new dalvik.system.InMemoryDexClassLoader(java.nio.ByteBuffer.wrap(dex), Object.class.getClassLoader()).loadClass("Main");
        return (byte[]) c.getMethod("run", byte[].class).invoke(null, (Object) request);
    }

    // ---------------- Java programs ----------------
    private static final java.util.Map<Integer, Isolated> programs = new java.util.HashMap<>();
    private static int lastProgram;

    /** Connection to one isolated process. */
    private static final class Isolated implements ServiceConnection {
        final CountDownLatch ready = new CountDownLatch(1);
        volatile IBinder binder;

        @Override
        public void onServiceConnected(ComponentName n, IBinder b) {
            binder = b;
            ready.countDown();
        }

        @Override public void onServiceDisconnected(ComponentName n) {}
    }

    /** The memory of each process of Shield App, as Android counts it (PSS, in bytes): {the app (kernel, interface
     * and native programs), Tor (-1: not running), then each Java program}. Slow: not on the screen thread. */
    public static long[] memory() {
        List<Long> out = new ArrayList<>();
        out.add(android.os.Debug.getPss() * 1024);
        long tor = -1;
        android.app.ActivityManager am = (android.app.ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
        List<android.app.ActivityManager.RunningAppProcessInfo> running = am == null ? null : am.getRunningAppProcesses();
        if (running != null)
            for (android.app.ActivityManager.RunningAppProcessInfo p : running)
                if (p.processName.endsWith(":tor")) tor = pss(am, p.pid);
        out.add(tor);
        List<Isolated> now;
        synchronized (programs) {
            now = new ArrayList<>(programs.values());
        }
        for (Isolated c : now) {
            if (c.binder == null) continue;
            android.os.Parcel data = android.os.Parcel.obtain(), reply = android.os.Parcel.obtain();
            try {
                if (c.binder.transact(IBinder.FIRST_CALL_TRANSACTION + 1, data, reply, 0)) out.add(reply.readLong());
            } catch (android.os.RemoteException | RuntimeException e) {
                // gone meanwhile
            } finally {
                data.recycle();
                reply.recycle();
            }
        }
        long[] a = new long[out.size()];
        for (int i = 0; i < a.length; i++) a[i] = out.get(i);
        return a;
    }

    /** PSS of another process of this app: its own numbers in /proc, or Android's (slower, and kept for a while). */
    private static long pss(android.app.ActivityManager am, int pid) {
        try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader("/proc/" + pid + "/smaps_rollup"))) {
            for (String l; (l = r.readLine()) != null; )
                if (l.startsWith("Pss:")) return Long.parseLong(l.replaceAll("[^0-9]", "")) * 1024;
        } catch (IOException | NumberFormatException e) {
            // an older kernel
        }
        android.os.Debug.MemoryInfo[] m = am.getProcessMemoryInfo(new int[] {pid});
        return m.length == 0 ? -1 : m[0].getTotalPss() * 1024L;
    }

    /** Opens an isolated process and gives it the connection. Answers its number, to be used in javaStop. */
    public static int javaStart(int fd) {
        int id = 0;
        Isolated c = new Isolated();
        try (ParcelFileDescriptor sock = ParcelFileDescriptor.adoptFd(fd)) {
            synchronized (programs) {
                // older versions of Android have a single process, and programs never share one
                if (Build.VERSION.SDK_INT < 29 && !programs.isEmpty()) return -16;  // EBUSY
                programs.put(id = ++lastProgram, c);
            }
            Intent i = new Intent(ctx, JavaService.class);
            boolean ok = Build.VERSION.SDK_INT >= 29 ? ctx.bindIsolatedService(i, Context.BIND_AUTO_CREATE, "java" + id, Runnable::run, c)
                    : ctx.bindService(i, c, Context.BIND_AUTO_CREATE);
            android.os.Parcel data = android.os.Parcel.obtain();
            try {
                if (ok && c.ready.await(15, TimeUnit.SECONDS)) {
                    sock.writeToParcel(data, 0);
                    if (c.binder.transact(IBinder.FIRST_CALL_TRANSACTION, data, null, IBinder.FLAG_ONEWAY)) return id;
                }
            } finally {
                data.recycle();
            }
        } catch (IOException | InterruptedException | android.os.RemoteException e) {
            android.util.Log.w("ShieldOS", "Java program", e);
        }
        javaStop(id);
        return -5;  // EIO
    }

    /** Without the connection, Android ends the isolated process. */
    public static void javaStop(int id) {
        Isolated c;
        synchronized (programs) {
            c = programs.remove(id);
        }
        if (c == null) return;
        try {
            ctx.unbindService(c);
        } catch (IllegalArgumentException ignored) {
            // it did not start
        }
    }

    /** Browser connections (hal_conn_open): see Conn. */
    public static int connOpen(String host, int port, boolean tls, int socks, String isolation, int fd) {
        return Conn.open(host, port, tls, socks, isolation, fd);
    }

    // ---------------- hdownload ----------------
    private static final Object torLock = new Object();
    private static int torUsers;
    private static final ServiceConnection tor = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName n, IBinder b) {}
        @Override public void onServiceDisconnected(ComponentName n) {}
    };

    /** Starts Tor (compressed program of the signed package, already checked) and waits for it. Answers its port. */
    /**
     * A program library of a package, already checked by the system (signature of the APK key).
     * Android only runs code that nobody can change: read-only, in the private folder of the app,
     * named by its SHA-256 so a new version never mixes with the old one. Answers the path.
     */
    public static String nativeLibrary(byte[] so, String sha) throws IOException, java.security.NoSuchAlgorithmException {
        if (!sha.matches("[0-9a-f]{64}")) throw new IOException("sha");
        File dir = new File(ctx.getCodeCacheDir(), "native"), lib = new File(dir, sha + ".so");
        Files.createDirectories(dir.toPath());
        if (lib.exists() && sha.equals(sha256(Files.readAllBytes(lib.toPath())))) return lib.getPath();
        Files.deleteIfExists(lib.toPath());
        File part = File.createTempFile("lib", ".part", dir);
        Files.write(part.toPath(), so);
        if (!sha.equals(sha256(Files.readAllBytes(part.toPath()))) || !part.setReadOnly() || !part.renameTo(lib)) {
            Files.deleteIfExists(part.toPath());
            throw new IOException("library");
        }
        return lib.getPath();
    }

    private static String sha256(byte[] b) throws java.security.NoSuchAlgorithmException {
        StringBuilder s = new StringBuilder();
        for (byte x : java.security.MessageDigest.getInstance("SHA-256").digest(b)) s.append(String.format("%02x", x & 0xff));
        return s.toString();
    }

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

    /** Writes the torrc Tor reads when it starts (Shield OS made it and checked every line). Counts from the next start. */
    public static int torConfig(String text) {
        try {
            File dir = TorService.folder(ctx), rc = new File(dir, "torrc"), part = new File(dir, "torrc.part");
            Files.createDirectories(dir.toPath());
            Files.write(part.toPath(), text.getBytes(StandardCharsets.UTF_8));
            Files.move(part.toPath(), rc.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            return 0;
        } catch (IOException e) {
            return -5;  // EIO
        }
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

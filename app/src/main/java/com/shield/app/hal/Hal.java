package com.shield.app.hal;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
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
import android.os.VibrationEffect;
import android.os.Vibrator;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.SecureRandom;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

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

    // ---------------- device secret ----------------
    public static byte[] deviceSecret() {
        try {
            return KeystoreSecret.get(ctx);
        } catch (Exception e) {
            return null;
        }
    }
}

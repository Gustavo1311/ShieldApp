package com.shield.app.host;

import android.content.Context;
import android.util.Log;

import com.shield.app.ui.Session;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import dalvik.system.InMemoryDexClassLoader;

/**
 * Loads the interface (the Shell and the windows) from the package shield-shell, once the kernel runs: the
 * kernel hands over the code only if it is signed with the key of the APK. The classes of the package have the
 * same names as the copy inside the APK; a gate in front of the app makes the package find its own first, and
 * the apps of other packages, loaded below it, see the same ones. What stays shared, from the APK: everything
 * outside com.shield.app.ui, and T, Session, Media and Theme (state the app itself uses).
 * The package is read once for each process: a new one applies after restarting, like the kernel.
 */
public final class ShellLoader {
    /** Version of Desk and Platform. Raise it when removing or changing a method (adding is fine). */
    public static final int HOST = 1;
    private static final String PREFIX = "com.shield.app.ui.";
    private static final String[] SHARED = {"T", "Session", "Media", "Theme"};

    private static Class<?> shell;
    private static String origin = "reserva";

    private ShellLoader() {}

    public interface Done {
        /** desk: the interface of the package, or null (why says the reason) to keep the copy of the APK. */
        void done(Desk desk, String why);
    }

    /** "pacote" or "reserva <reason>": which interface runs, for Settings > About. */
    public static String origin() { return origin; }

    /** On the main thread, with the kernel running. */
    public static void load(Context activity, Platform platform, String key, Done cb) {
        if (shell != null) {
            make(activity, platform, cb);
            return;
        }
        Session.call(r -> {
            if (!r.ok()) {
                fail(cb, r.status == Session.EPERM ? "assinatura" : r.status == Session.ENOENT ? "ausente" : r.error());
                return;
            }
            int cut = 0;
            while (cut < r.data.length && r.data[cut] != 0) cut++;
            String desk = new String(r.data, 0, cut, StandardCharsets.UTF_8);
            String cls = value(desk, "module.class"), host = value(desk, "host");
            if (cls == null || !cls.startsWith(PREFIX) || !String.valueOf(HOST).equals(host)) {
                fail(cb, "incompativel");
                return;
            }
            try {
                ByteBuffer dex = ByteBuffer.wrap(Arrays.copyOfRange(r.data, cut + 1, r.data.length));
                shell = new InMemoryDexClassLoader(dex, new Gate(ShellLoader.class.getClassLoader())).loadClass(cls);
            } catch (ReflectiveOperationException | LinkageError e) {
                fail(cb, String.valueOf(e));
                return;
            }
            make(activity, platform, cb);
        }, "module", "shield-shell", key);
    }

    private static void make(Context activity, Platform platform, Done cb) {
        Desk d;
        try {
            d = (Desk) shell.getConstructor(Context.class, Platform.class).newInstance(activity, platform);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            Throwable c = e.getCause() != null ? e.getCause() : e;
            shell = null;
            fail(cb, String.valueOf(c));
            return;
        }
        origin = "pacote";
        Log.i("Shield", "interface: package shield-shell");
        cb.done(d, null);
    }

    private static void fail(Done cb, String why) {
        origin = "reserva " + why;
        Log.w("Shield", "interface: " + why + "; using the copy of the APK");
        cb.done(null, why);
    }

    private static String value(String desk, String key) {
        for (String l : desk.split("\n")) if (l.startsWith(key + "=")) return l.substring(key.length() + 1).trim();
        return null;
    }

    /** The classes of the interface are not taken from the APK: the package has its own. */
    static boolean ofPackage(String name) {
        if (!name.startsWith(PREFIX)) return false;
        String rest = name.substring(PREFIX.length());
        for (String s : SHARED) if (rest.equals(s) || rest.startsWith(s + "$")) return false;
        return true;
    }

    private static final class Gate extends ClassLoader {
        private final ClassLoader apk;

        Gate(ClassLoader apk) {
            super(null);
            this.apk = apk;
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (ofPackage(name)) throw new ClassNotFoundException(name);
            return apk.loadClass(name);
        }
    }
}

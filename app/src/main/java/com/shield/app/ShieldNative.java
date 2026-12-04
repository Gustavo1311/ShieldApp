package com.shield.app;

/**
 * Bridge to the Shield OS kernel (libshieldos.so, written in C/C++).
 * The kernel runs in its own threads; console output arrives through {@link #onOutput}.
 */
public final class ShieldNative {
    public static final int POWER_HALT = 1;
    public static final int POWER_REBOOT = 2;

    static {
        System.loadLibrary("shieldos");
    }

    public interface Listener {
        void onScreenChanged(int tab);
    }

    private static volatile Listener listener;
    private static volatile boolean booted;
    /** Tabs the Terminal can have: each one is a console of the kernel (KTTYS). */
    public static final int TABS = 8;
    private static final TerminalEmulator[] emulators = new TerminalEmulator[TABS];

    static {
        for (int i = 0; i < TABS; i++) emulators[i] = new TerminalEmulator(80, 24);
    }

    private ShieldNative() {}

    public static TerminalEmulator emulator(int tab) {
        return emulators[tab];
    }

    public static void setListener(Listener l) {
        listener = l;
    }

    public static boolean isBooted() {
        return booted;
    }

    /** Starts the kernel. Returns 0 on success. */
    public static synchronized int boot(String rootfs, String data) {
        if (booted) return 0;
        int r = nativeBoot(rootfs, data);
        if (r == 0) booted = true;
        return r;
    }

    /** Blocks until the system shuts down. */
    public static int waitForHalt() {
        return nativeWait();
    }

    public static void input(int tab, byte[] data) {
        if (booted && data.length > 0) nativeInput(tab, data);
    }

    public static void resize(int tab, int cols, int rows) {
        if (booted) nativeResize(tab, cols, rows);
    }

    public static void shutdown(int mode) {
        if (booted) nativeShutdown(mode);
    }

    // ---- called by the kernel (JNI) ----
    @SuppressWarnings("unused")
    static void onOutput(int tab, byte[] data) {
        emulators[tab].append(data);
        Listener l = listener;
        if (l != null) l.onScreenChanged(tab);
    }

    /** Progress of Tor and of hdownload, called by the thread that asked for it. False cancels. */
    public static native boolean step(long done, long total);

    /** Request from the interface. Use com.shield.app.ui.Session, which guarantees the right thread. */
    public static native byte[] nativeSession(byte[][] args);

    /** Next window content after version "seen"; empty on timeout, null when the program ended. */
    public static native byte[] windowPicture(long id, int n);
    public static native byte[] windowFrame(long id, int seen, int timeoutMs);
    public static native void windowEvent(long id, byte[] event);

    /** Package being installed now: percentage | seconds left << 8, or -1 when there is none. */
    public static native int installProgress();
    /** Progress of a download, reported by the thread the kernel called. */
    static native void downloaded(long done, long total);

    private static native int nativeBoot(String rootfs, String data);
    private static native int nativeWait();
    private static native void nativeInput(int tab, byte[] data);
    private static native void nativeResize(int tab, int cols, int rows);
    private static native void nativeShutdown(int mode);
}

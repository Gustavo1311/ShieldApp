package com.shield.app;

/**
 * Ponte com o nucleo do Shield OS (libshieldos.so, escrito em C/C++).
 * O nucleo roda em threads proprias; a saida do console chega por {@link #onOutput}.
 */
public final class ShieldNative {
    public static final int POWER_HALT = 1;
    public static final int POWER_REBOOT = 2;

    static {
        System.loadLibrary("shieldos");
    }

    public interface Listener {
        void onScreenChanged();
    }

    private static volatile Listener listener;
    private static volatile boolean booted;
    private static final TerminalEmulator emulator = new TerminalEmulator(80, 24);

    private ShieldNative() {}

    public static TerminalEmulator emulator() {
        return emulator;
    }

    public static void setListener(Listener l) {
        listener = l;
    }

    public static boolean isBooted() {
        return booted;
    }

    /** Inicia o nucleo. Retorna 0 em caso de sucesso. */
    public static synchronized int boot(String rootfs, String data) {
        if (booted) return 0;
        int r = nativeBoot(rootfs, data);
        if (r == 0) booted = true;
        return r;
    }

    /** Bloqueia ate o sistema desligar. */
    public static int waitForHalt() {
        return nativeWait();
    }

    public static void input(byte[] data) {
        if (booted && data.length > 0) nativeInput(data);
    }

    public static void resize(int cols, int rows) {
        if (booted) nativeResize(cols, rows);
    }

    public static void shutdown(int mode) {
        if (booted) nativeShutdown(mode);
    }

    // ---- chamado pelo nucleo (JNI) ----
    @SuppressWarnings("unused")
    static void onOutput(byte[] data) {
        emulator.append(data);
        Listener l = listener;
        if (l != null) l.onScreenChanged();
    }

    /** Pedido da interface. Use com.shield.app.ui.Session, que garante a thread certa. */
    public static native byte[] nativeSession(byte[][] args);

    /** Next window content after version "seen"; empty on timeout, null when the program ended. */
    public static native byte[] windowFrame(long id, int seen, int timeoutMs);
    public static native void windowEvent(long id, byte[] event);

    private static native int nativeBoot(String rootfs, String data);
    private static native int nativeWait();
    private static native void nativeInput(byte[] data);
    private static native void nativeResize(int cols, int rows);
    private static native void nativeShutdown(int mode);
}

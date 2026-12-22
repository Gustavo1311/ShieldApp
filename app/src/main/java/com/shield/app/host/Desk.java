package com.shield.app.host;

import android.view.KeyEvent;
import android.view.View;

/**
 * What the Activity asks of the interface (the Shell). The interface comes in the package shield-shell, loaded
 * by ShellLoader once the kernel runs; until then, and when the package cannot be used, the copy of the APK.
 * Part of the APK: it only grows, so an older package keeps working with a newer app.
 */
public interface Desk {
    /** The view to show (the Shell itself). */
    View view();
    /** Stops what the interface does by itself: another one took its place. */
    void close();

    void bootProgress(String text, int pct);
    void bootLanguage(Runnable next);
    void bootError(String text, Runnable retry);
    /** The key of the APK, that signs the code of the packages. */
    void appKey(String key);
    /** Shown once the system is up (for example: what changed in the update). */
    void notice(String text);
    /** The kernel runs: account creation or the lock screen. */
    void booted();
    /** Shield Boot, before the kernel: the screen of the boot loader; touched and held, it calls held. */
    default void bootLoader(String[] lines, Runnable held) {}
    /** Shield Boot: the boot menu; chosen gets "normal", "seguranca", "reserva", "reparar" or "apagar". */
    default void bootMenu(java.util.function.Consumer<String> chosen) {}
    /** Shield Boot: asks before erasing everything (the system has not started: no password). */
    default void bootReset() {}
    /** Shield Boot: the recovery screen, straight; why (not null): the system could not start, said in red, and
     * then it also offers "normal", "seguranca" and "reserva". */
    /** Only for the automated test: the side buttons ("abrir", "forcar", "soltar"). */
    default void sideTest(String what) {}
    default void bootRecovery(String why, java.util.function.Consumer<String> chosen) { bootMenu(chosen); }

    void openProgram(String path);
    void usbChanged(boolean attached, String[] device);
    void driveChanged(boolean on, String name);
    void lock();
    void away(boolean away);
    void background();
    void back();
    boolean keyShortcut(KeyEvent e);
    void toast(String text);
    /** Android refused a permission: explains it. */
    boolean permission(String name, String what);
    /** Tests only: pretends a new version of the system is available. */
    void pretendUpdate(int build, String news);
}

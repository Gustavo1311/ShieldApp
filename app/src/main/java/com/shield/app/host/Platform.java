package com.shield.app.host;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;

/** What only the Activity can do, offered to the interface (the Shell, in the package shield-shell or the copy of
 * the APK). Part of the APK: it only grows, so an older interface keeps working with a newer app. */
public interface Platform {
    void pickFile(Picked cb);
    /** Copies files from Android to Shield OS. folder: destination folder for each name. */
    void importFiles(String[] types, Function<String, String> folder, Consumer<List<String>> done);
    /** Copies files from Shield OS to Android. */
    void exportFiles(List<String> paths);
    /** Asks Android again when a permission was granted only once; false if it was refused. */
    boolean askAgain(String permission);
    void power(int mode);
    void factoryReset();
    void restartUi();
    /** Removable drives: id, name, total bytes, free bytes, "1" when Shield OS may already read it. */
    List<String[]> usbVolumes();
    /** Asks Android, the first time, for the drive; ok receives its folder access, or null. */
    void usbAccess(String id, Consumer<String> ok);
    /** Files of a folder of the drive (doc null: the top): id, name, "d" or "f", size, modified; null when it failed. */
    void usbList(String tree, String doc, Consumer<List<String[]>> done);
    /** Copies files of the drive into a folder of Shield OS. */
    void usbImport(String tree, List<String> docs, String folder, Consumer<List<String>> done);
    /** Copies files of Shield OS to a folder of the drive (doc null: the top). */
    void usbExport(String tree, String doc, List<String> paths, Runnable done);

    /** Restarts now: what "recuperacao" opens the recovery of Shield Boot; "" forces it (the side buttons). */
    default void restartTo(String what) {}

    /** The system got to the lock screen (or to the creation of the account): the start worked. */
    default void bootReached() {}
}

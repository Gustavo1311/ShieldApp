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

    // ---- the internal storage of Android (Shield Transfer): with "Acesso a todos os arquivos" ----

    /** True when Shield App may read and write the whole internal storage of Android. */
    default boolean androidAllowed() { return false; }
    /** Asks Android for it (its screen of the permission); ok receives whether it was given. */
    default void androidAsk(Consumer<Boolean> ok) { ok.accept(false); }
    /** The top of the internal storage (/storage/emulated/0), or null when this app cannot reach it. */
    default String androidRoot() { return null; }
    /** Total and free bytes of the internal storage. */
    default long[] androidSpace() { return new long[] {0, 0}; }
    /** Files of a folder of Android: name, "d" or "f", size, modified (ms); null when it failed. */
    default List<String[]> androidList(String path) { return null; }
    /** Copies files and folders (whole) of Android into a folder of Shield OS. progress: done, total files; cancel
     * stops between files; done gets null or the error. */
    default void androidImport(List<String> paths, String folder, java.util.function.BiConsumer<Integer, Integer> progress,
                               java.util.function.BooleanSupplier cancel, Consumer<String> done) { done.accept("indisponível"); }
    /** Copies files and folders (whole) of Shield OS into a folder of Android. */
    default void androidExport(List<String> paths, String folder, java.util.function.BiConsumer<Integer, Integer> progress,
                               java.util.function.BooleanSupplier cancel, Consumer<String> done) { done.accept("indisponível"); }
    /** Creates a folder inside a folder of a drive (doc null: the top); its id, or null. Runs outside the screen thread. */
    default String usbMkdir(String tree, String doc, String name) { return null; }

    /** Restarts now: what "recuperacao" opens the recovery of Shield Boot; "" forces it (the side buttons). */
    default void restartTo(String what) {}

    /** The system got to the lock screen (or to the creation of the account): the start worked. */
    default void bootReached() {}
}

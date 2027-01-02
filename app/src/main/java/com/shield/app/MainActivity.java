package com.shield.app;

import android.Manifest;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.os.storage.StorageVolume;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;

import com.shield.app.hal.Biometric;
import com.shield.app.hal.Hal;
import com.shield.app.hal.Usb;
import com.shield.app.ui.Media;
import com.shield.app.ui.Session;
import com.shield.app.host.Desk;
import com.shield.app.host.Picked;
import com.shield.app.host.Platform;
import com.shield.app.host.ShellLoader;
import com.shield.app.ui.Shell;
import com.shield.app.ui.T;
import com.shield.app.ui.Theme;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;

/** Installs and starts Shield OS and hosts the graphical interface. */
public final class MainActivity extends Activity implements Platform, Hal.PermissionRequester {
    private static final int REQ_FILE = 41, REQ_PERMS = 42, REQ_IMPORT = 43, REQ_EXPORT = 44, REQ_USB = 45, REQ_STORAGE = 46;
    /** Tests only (debug variant): pretends a USB device came or went. */
    private static final String TEST_USB = "com.shield.app.TEST_USB", TEST_UPDATE = "com.shield.app.TEST_UPDATE", TEST_DRIVE = "com.shield.app.TEST_DRIVE";
    private static final int MAX_IMPORT = 32 * 1024 * 1024;

    private static Thread bootThread;
    private static MainActivity self;
    private static boolean testing;  // the automated tests capture the screen: never secure

    /** No screenshots nor thumbnail (true), or the app in front lets the screen be captured (false). */
    public static void secure(boolean on) {
        MainActivity m = self;
        if (m == null || testing) return;
        if (on) m.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        else m.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
    }  // current screen: the boot may finish after it is recreated
    private static boolean resetOnHalt;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private Desk shell;  // the interface: the copy of the APK until the one of the package shield-shell takes its place
    private boolean fromPackage;
    private String key;
    private Picked picked;
    private Function<String, String> importFolder;
    private Consumer<List<String>> importDone;
    private String usbAsking;
    private Consumer<String> usbGranted;
    private List<String> exports;

    /** USB devices and removable drives, while the app is open. */
    private final BroadcastReceiver usbEvents = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            String a = String.valueOf(i.getAction());
            if (a.equals(UsbManager.ACTION_USB_DEVICE_ATTACHED) || a.equals(UsbManager.ACTION_USB_DEVICE_DETACHED)) {
                UsbDevice d = i.getParcelableExtra(UsbManager.EXTRA_DEVICE);
                if (d != null) shell.usbChanged(a.equals(UsbManager.ACTION_USB_DEVICE_ATTACHED), Usb.describe(d));
            } else if (a.equals(TEST_DRIVE)) {
                com.shield.app.hal.UsbDrive.test(c, !i.getBooleanExtra("gone", false));
            } else if (a.equals(TEST_UPDATE)) {
                shell.pretendUpdate(i.getIntExtra("build", 9999), "## build-9999\n### pt\n- Novidade de teste: modo escuro mais bonito\n- Outra novidade de teste\n### en\n- Test news: nicer dark mode\n- Another test news\n");
            } else if (a.equals(TEST_USB)) {
                String kind = i.getStringExtra("kind") != null ? i.getStringExtra("kind") : "storage", name = String.valueOf(i.getStringExtra("name"));
                boolean on = !i.getBooleanExtra("gone", false);
                if (kind.equals("drive")) shell.driveChanged(on, name);
                else shell.usbChanged(on, new String[] {"1234:5678", kind, "Shield", name});
            } else {
                StorageVolume v = i.getParcelableExtra(StorageVolume.EXTRA_STORAGE_VOLUME);
                if (v != null && !v.isRemovable()) return;
                shell.driveChanged(a.equals(Intent.ACTION_MEDIA_MOUNTED), v != null ? v.getDescription(c) : T.t("Pen drive"));
            }
        }
    };

    private final BroadcastReceiver screenOff = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) { shell.lock(); }
    };

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        self = this;
        failBase = baseDir();
        installCrashWatch();
        // privacy: no screenshots and no thumbnail in "recent apps".
        // Only the debug variant accepts turning this off, for the automated tests.
        boolean debug = (getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0;
        testing = debug && getIntent().getBooleanExtra("ui_test", false);
        if (!testing) getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        getWindow().setNavigationBarColor(0);
        if (Build.VERSION.SDK_INT >= 29) getWindow().setNavigationBarContrastEnforced(false);
        if (Build.VERSION.SDK_INT >= 28) {
            WindowManager.LayoutParams p = getWindow().getAttributes();
            p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            getWindow().setAttributes(p);
        }
        Hal.init(this);
        Hal.setPermissionRequester(this);
        Theme.init(this);
        boolean installed = RootfsInstaller.isInstalled(baseDir());
        T.init(this, installed);
        shell = new Shell(this, this);
        setContentView(shell.view());
        hideStatusBar();
        registerReceiver(screenOff, new IntentFilter(Intent.ACTION_SCREEN_OFF));
        IntentFilter devices = new IntentFilter(UsbManager.ACTION_USB_DEVICE_ATTACHED);
        devices.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED);
        registerReceiver(usbEvents, devices);
        IntentFilter drives = new IntentFilter(Intent.ACTION_MEDIA_MOUNTED);
        drives.addAction(Intent.ACTION_MEDIA_EJECT);
        drives.addDataScheme("file");
        registerReceiver(usbEvents, drives);
        if (debug && Build.VERSION.SDK_INT >= 33) {
            IntentFilter tests = new IntentFilter(TEST_USB);
            tests.addAction(TEST_UPDATE);
            tests.addAction(TEST_DRIVE);
            registerReceiver(usbEvents, tests, Context.RECEIVER_EXPORTED);
        }
        if (ShieldNative.isBooted()) useSystemShell(() -> shell.booted());
        else if (!installed && !T.chosen()) shell.bootLanguage(this::startSystem);
        else startSystem();
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        if (testing && i.hasExtra("side")) {  // the test: two fingers on the volume buttons cannot be sent by adb
            shell.sideTest(i.getStringExtra("side"));
            return;
        }
        String problem = ApkUpdate.status(this, i);  // answer of the Android installer
        if (problem != null) shell.toast(problem);
    }

    private void hideStatusBar() {
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            WindowInsetsController c = getWindow().getInsetsController();
            if (c == null) return;
            // the buttons of Android too: Shield OS has its own bar at the bottom; a swipe from the edge shows them
            // for a few seconds
            c.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
            c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        } else {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
    }

    @Override
    public void onWindowFocusChanged(boolean has) {
        super.onWindowFocusChanged(has);
        if (has) hideStatusBar();
    }

    private File baseDir() { return new File(getFilesDir(), "shieldos"); }

    // ---------------- Shield Boot ----------------
    private static final java.util.concurrent.LinkedBlockingQueue<String> bootChoice = new java.util.concurrent.LinkedBlockingQueue<>();
    private static volatile boolean bootMenuOpen;
    private static final long LOADER_MS = 1200;

    /** The lines of the screen of the boot loader, from what ShieldNative.prepare said. */
    private static String[] loaderLines(String info, boolean safe) {
        String[] f = info.split(" ", 3);
        String build = f.length > 1 ? f[1] : "-", why = f.length > 2 ? f[2] : "-";
        String kernel = f[0].equals("pacote") ? T.t("Núcleo: pacote build %s · assinatura conferida", build)
                : T.t("Núcleo: reserva do APK (build %s) · %s", build, reason(why));
        return new String[] {"Shield Boot 1.0", kernel, safe ? T.t("Modo: segurança") : T.t("Modo: normal"), T.t("Iniciando o núcleo…"),
            T.t("Toque e segure para abrir o menu de inicialização")};
    }

    private static String reason(String code) {
        switch (code) {
            case "ausente": return T.t("o pacote ainda não está instalado");
            case "assinatura": return T.t("assinatura inválida");
            case "danificado": return T.t("arquivo danificado");
            case "falhou": return T.t("não terminou de iniciar");
            case "incompativel": return T.t("não combina com este app");
            case "escolhido": return T.t("escolhido no menu");
            default: return code;
        }
    }

    /** Shows the boot loader and waits: "normal", "seguranca", "reserva" or "reparar". A touch and hold (or, in
     * the test, the extra boot_menu) opens the menu, and then it waits for the person. recovery not null: the
     * recovery screen at once ("" asked by the person, otherwise why the system could not start). */
    private static String askLoader(String info, boolean openMenu, long ms, String recovery) {
        bootChoice.clear();
        bootMenuOpen = false;
        java.util.function.Consumer<String> pick = c -> {
            if (c.equals("apagar")) onUi(a -> a.shell.bootReset());  // erasing restarts the app: nothing to wait for
            else bootChoice.offer(c);
        };
        Runnable menu = () -> {
            bootMenuOpen = true;
            onUi(a -> a.shell.bootMenu(pick));
        };
        onUi(a -> a.shell.bootLoader(loaderLines(info, false), menu));
        if (recovery != null) {
            bootMenuOpen = true;
            onUi(a -> a.shell.bootRecovery(recovery.isEmpty() ? null : recovery, pick));
        } else if (openMenu) menu.run();
        try {
            String c = bootChoice.poll(ms, java.util.concurrent.TimeUnit.MILLISECONDS);
            if (c == null && bootMenuOpen) c = bootChoice.take();
            return c == null ? "normal" : c;
        } catch (InterruptedException e) {
            return "normal";
        }
    }

    // ---------------- starts that did not work: recovery by itself ----------------
    private static final int FAILS_FOR_RECOVERY = 2;  // starts in a row that did not get to the lock screen
    private static volatile boolean reached;           // this start got to the lock screen
    private static File failBase;

    private static String readText(File f) {
        try {
            return new String(java.nio.file.Files.readAllBytes(f.toPath()), java.nio.charset.StandardCharsets.UTF_8).trim();
        } catch (IOException e) {
            return "";
        }
    }

    private static void writeText(File f, String s) {
        try (OutputStream o = new java.io.FileOutputStream(f)) {
            o.write(s.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (IOException e) {
            android.util.Log.e("Shield", "boot state", e);
        }
    }

    private static int failures(File base) {
        try {
            return Integer.parseInt(readText(new File(base, "boot.falhas")));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** Why the last starts failed, for the recovery screen (empty: not known). */
    private static void failed(File base, String why) {
        if (base != null && why != null) writeText(new File(base, "boot.motivo"), why);
    }

    /** The app is closing because of an error: before the lock screen, the start failed (it was already counted);
     * after it, three of them in ten minutes also send the next start to recovery. */
    private static void installCrashWatch() {
        Thread.UncaughtExceptionHandler before = Thread.getDefaultUncaughtExceptionHandler();
        if (before instanceof CrashWatch) return;
        Thread.setDefaultUncaughtExceptionHandler(new CrashWatch(before));
    }

    private static final class CrashWatch implements Thread.UncaughtExceptionHandler {
        private final Thread.UncaughtExceptionHandler next;

        CrashWatch(Thread.UncaughtExceptionHandler next) { this.next = next; }

        @Override
        public void uncaughtException(Thread t, Throwable e) {
            try {
                File base = failBase;
                if (base != null) {
                    String what = T.t("O app fechou com um erro: %s", String.valueOf(e.getClass().getSimpleName()));
                    if (!reached) failed(base, what);
                    else {
                        long now = System.currentTimeMillis();
                        StringBuilder keep = new StringBuilder();
                        int recent = 1;
                        for (String l : readText(new File(base, "boot.quedas")).split("\n")) {
                            try {
                                if (now - Long.parseLong(l.trim()) < 10 * 60_000L) {
                                    keep.append(l.trim()).append('\n');
                                    recent++;
                                }
                            } catch (NumberFormatException ignored) {
                            }
                        }
                        writeText(new File(base, "boot.quedas"), keep.toString() + now + "\n");
                        if (recent >= 3) {
                            writeText(new File(base, "boot.falhas"), String.valueOf(FAILS_FOR_RECOVERY));
                            failed(base, T.t("O Shield OS fechou com erro %s vezes em 10 minutos.", recent));
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
            if (next != null) next.uncaughtException(t, e);
        }
    }

    @Override
    public void bootReached() {
        if (reached) return;
        if (testing && getIntent().getBooleanExtra("boot_fail", false))  // the test: the interface breaks while starting
            throw new IllegalStateException("boot_fail (teste)");
        reached = true;
        File base = baseDir();
        //noinspection ResultOfMethodCallIgnored
        new File(base, "boot.falhas").delete();
        //noinspection ResultOfMethodCallIgnored
        new File(base, "boot.motivo").delete();
    }

    @Override
    public void restartTo(String what) {
        File base = baseDir();
        if (what.equals("recuperacao")) writeText(new File(base, "boot.proxima"), "recuperacao");
        if (ShieldNative.isBooted()) {
            power(ShieldNative.POWER_REBOOT);
            if (what.isEmpty()) ui.postDelayed(() -> halted(true), 3000);  // forced: the kernel did not stop in time
        } else halted(true);
    }

    /** Safe mode: /boot/modo tells the system (init and the interface) to start only what came with it. */
    private static void writeMode(File root, boolean safe) {
        File f = new File(root, "boot/modo");
        if (!safe) {
            //noinspection ResultOfMethodCallIgnored
            f.delete();
            return;
        }
        try (OutputStream o = new java.io.FileOutputStream(f)) {
            o.write("seguranca\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (IOException e) {
            android.util.Log.e("Shield", "boot mode", e);
        }
    }

    private void startSystem() {
        askPermissions();
        shell.bootProgress("", -1);
        if (bootThread != null && bootThread.isAlive()) return;
        File base = baseDir();
        Context app = getApplicationContext();
        boolean menuNow = testing && getIntent().getBooleanExtra("boot_menu", false);
        long loaderMs = testing ? getIntent().getIntExtra("boot_loader_ms", (int) LOADER_MS) : LOADER_MS;  // the test reads the screen
        bootThread = new Thread(() -> {
            String notice, key;
            boolean repaired = false;
            for (;;) {
                try {
                    key = RootfsInstaller.readInfo(app).appkey;
                    notice = RootfsInstaller.install(app, base, new RootfsInstaller.Log() {
                        private String last = "";

                        @Override
                        public void line(String s) {
                            last = s;
                            onUi(a -> a.shell.bootProgress(s, -1));
                        }

                        @Override
                        public void progress(int pct) {
                            String s = last;
                            onUi(a -> a.shell.bootProgress(s, pct));
                        }
                    });
                } catch (Exception e) {
                    String m = e instanceof java.net.UnknownHostException ? T.t("Sem conexão com a internet. O sistema precisa ser baixado na primeira vez.")
                            : T.t("Falha ao instalar: %s", e.getMessage());
                    onUi(a -> a.shell.bootError(m, a::startSystem));
                    return;
                }
                if (repaired && notice != null) notice = T.t("Não foi possível reparar o sistema: conecte à internet e tente de novo pelo menu de inicialização.");
                String said = notice, theKey = key;
                onUi(a -> {
                    a.key = theKey;
                    a.shell.appKey(theKey);
                    Hal.setOfficial(theKey, new Hal.Official() {
                        @Override
                        public byte[] download(String name, int build) throws IOException { return RootfsInstaller.fetchPackage(app, base, name, build); }

                        @Override
                        public void openWindow(String path) { onUi(m -> m.shell.openProgram(path)); }
                    });
                });
                File data = new File(base, "private");
                //noinspection ResultOfMethodCallIgnored
                data.mkdirs();
                String rootPath = RootfsInstaller.rootfs(base).getAbsolutePath();
                String info = ShieldNative.prepare(rootPath, data.getAbsolutePath(), key, false);
                // recovery at once: asked (the side buttons) or the last starts did not get to the lock screen
                File next = new File(base, "boot.proxima");
                String recovery = readText(next).equals("recuperacao") ? "" : null;
                //noinspection ResultOfMethodCallIgnored
                next.delete();
                if (!repaired && failures(base) >= FAILS_FOR_RECOVERY) {
                    String why = readText(new File(base, "boot.motivo"));
                    recovery = T.t("O Shield OS não conseguiu iniciar %s vezes seguidas.", failures(base)) + (why.isEmpty() ? "" : "\n" + why);
                }
                String choice = info.isEmpty() ? "normal" : askLoader(info, menuNow && !repaired, loaderMs, repaired ? null : recovery);
                if (choice.equals("reparar")) {  // installs the system again over itself, then the boot loader once more
                    onUi(a -> a.shell.bootProgress(T.t("Reparando o sistema…"), -1));
                    RootfsInstaller.markRepair(base);
                    repaired = true;
                    continue;
                }
                if (choice.equals("reserva")) ShieldNative.prepare(rootPath, data.getAbsolutePath(), key, true);
                writeMode(RootfsInstaller.rootfs(base), choice.equals("seguranca"));
                onUi(a -> a.shell.bootProgress("", -1));  // the animation, until the lock screen
                writeText(new File(base, "boot.falhas"), String.valueOf(failures(base) + 1));  // zeroed at the lock screen
                failed(base, T.t("O sistema não chegou à tela de bloqueio."));
                int r = ShieldNative.boot(rootPath, data.getAbsolutePath(), key);
                if (r != 0) {
                    failed(base, T.t("O núcleo não iniciou (código %s).", r));
                    onUi(a -> a.shell.bootError(T.t("O núcleo não iniciou (código %s).", r), a::startSystem));
                    return;
                }
                onUi(a -> a.useSystemShell(() -> {
                    a.shell.notice(said);
                    a.shell.booted();
                }));
                int mode = ShieldNative.waitForHalt();
                if (resetOnHalt) RootfsInstaller.factoryReset(base);
                onUi(a -> a.halted(mode == ShieldNative.POWER_REBOOT || resetOnHalt));
                return;
            }
        }, "shield-boot");
        bootThread.start();
    }

    /** With the kernel running: the interface of the package shield-shell in place of the copy of the APK, which
     * stays when the package cannot be used (missing, badly signed, made for another app). */
    private void useSystemShell(Runnable then) {
        if (fromPackage) {
            then.run();
            return;
        }
        if (key == null) key = RootfsInstaller.appKey(this);
        if (key == null) {
            then.run();
            return;
        }
        ShellLoader.load(this, this, key, (d, why) -> {
            if (d != null && self == this) {
                shell.close();
                shell = d;
                fromPackage = true;
                d.appKey(key);
                setContentView(d.view());
            }
            then.run();
        });
    }

    private interface OnUi { void run(MainActivity a); }

    private static void onUi(OnUi r) {
        new Handler(Looper.getMainLooper()).post(() -> {
            if (self != null) r.run(self);
        });
    }

    private void halted(boolean restart) {
        if (restart) {
            Intent again = Intent.makeRestartActivityTask(getComponentName());
            if (testing) again.putExtra("ui_test", true);  // the automated tests keep capturing the screen after restarting
            startActivity(again);
        }
        else finishAndRemoveTask();
        // the kernel does not restart inside the same process
        ui.postDelayed(() -> Runtime.getRuntime().exit(0), restart ? 0 : 300);
    }

    // ---------------- Platform ----------------

    @Override
    public void power(int mode) {
        shell.bootProgress(mode == ShieldNative.POWER_REBOOT ? "" : T.t("Desligando…"), -1);  // restarting: only the animation
        ShieldNative.shutdown(mode);
    }

    @Override
    public void factoryReset() {
        shell.bootProgress(T.t("Apagando tudo…"), -1);
        Biometric.forgetAll(this);
        if (ShieldNative.isBooted()) {
            resetOnHalt = true;
            ShieldNative.shutdown(ShieldNative.POWER_HALT);
            return;
        }
        RootfsInstaller.factoryReset(baseDir());
        halted(true);
    }

    @Override
    public void restartUi() { recreate(); }

    @Override
    public void pickFile(Picked cb) {
        picked = cb;
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        startActivityForResult(i, REQ_FILE);
    }

    @Override
    protected void onActivityResult(int req, int result, Intent data) {
        super.onActivityResult(req, result, data);
        if (result == RESULT_OK && data != null && req == REQ_IMPORT && importFolder != null) {
            List<Uri> uris = new ArrayList<>();
            if (data.getClipData() != null) for (int i = 0; i < data.getClipData().getItemCount(); i++) uris.add(data.getClipData().getItemAt(i).getUri());
            else if (data.getData() != null) uris.add(data.getData());
            importAll(uris, importFolder, importDone);
            return;
        }
        if (req == REQ_USB) {
            Consumer<String> cb = usbGranted;
            usbGranted = null;
            Uri tree = result == RESULT_OK && data != null ? data.getData() : null;
            if (tree != null) {
                try {
                    getContentResolver().takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                } catch (SecurityException e) {
                    tree = null;
                }
            }
            if (tree != null && usbAsking != null) getSharedPreferences("usb", MODE_PRIVATE).edit().putString(usbAsking, tree.toString()).apply();
            if (cb != null) cb.accept(tree == null ? null : tree.toString());
            return;
        }
        if (result == RESULT_OK && data != null && req == REQ_EXPORT && exports != null) {
            exportAll(exports, data.getData());
            return;
        }
        if (req != REQ_FILE || result != RESULT_OK || data == null || data.getData() == null || picked == null) return;
        Uri uri = data.getData();
        Picked cb = picked;
        new Thread(() -> {
            String name = nameOf(uri);
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[65536];
                int r;
                while ((r = in.read(buf)) > 0) {
                    out.write(buf, 0, r);
                    if (out.size() > MAX_IMPORT) throw new java.io.IOException(T.t("o limite é 32 MB"));
                }
                String n = name;
                ui.post(() -> cb.file(n, out.toByteArray()));
            } catch (Exception e) {
                ui.post(() -> shell.toast(T.t("Não foi possível importar: %s", e.getMessage())));
            }
        }).start();
    }

    private String nameOf(Uri uri) {
        try (Cursor c = getContentResolver().query(uri, new String[] {OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst() && c.getString(0) != null) return c.getString(0).replace('/', '_');
        } catch (RuntimeException ignored) {
        }
        return "arquivo";
    }

    @Override
    public void importFiles(String[] types, Function<String, String> folder, Consumer<List<String>> done) {
        importFolder = folder;
        importDone = done;
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType(types.length == 1 ? types[0] : "*/*");
        if (types.length > 1) i.putExtra(Intent.EXTRA_MIME_TYPES, types);
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        startActivityForResult(i, REQ_IMPORT);
    }

    private static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[262144];
        int r;
        while ((r = in.read(buf)) > 0) out.write(buf, 0, r);
    }

    private void importAll(List<Uri> uris, Function<String, String> folder, Consumer<List<String>> done) {
        shell.toast(uris.size() == 1 ? T.t("Importando…") : T.t("Importando %s arquivos…", uris.size()));
        new Thread(() -> {
            List<String> saved = new ArrayList<>();
            String error = null;
            for (Uri u : uris) {
                String n = nameOf(u), path = Media.unused(folder.apply(n), n);
                try (InputStream in = getContentResolver().openInputStream(u)) {
                    try (OutputStream out = new ParcelFileDescriptor.AutoCloseOutputStream(Session.open(path, true))) {
                        copy(in, out);
                    } catch (Session.OpenError e) {
                        if (e.status != Session.EXDEV) throw e;
                        // the vault and temporary folders stay in memory only: they go at once, with a limit
                        ByteArrayOutputStream all = new ByteArrayOutputStream();
                        byte[] buf = new byte[65536];
                        int r;
                        while ((r = in.read(buf)) > 0) {
                            all.write(buf, 0, r);
                            if (all.size() > MAX_IMPORT) throw new IOException(T.t("o limite é 32 MB"));
                        }
                        Session.Result w = Session.now("write", path, all.toByteArray());
                        if (!w.ok()) throw new IOException(w.error());
                    }
                    saved.add(path);
                } catch (Exception e) {
                    if (!(e instanceof Session.OpenError)) Session.now("run", "", "rm", "-f", "--", path);
                    error = e.getMessage();
                }
            }
            String err = error;
            ui.post(() -> {
                if (err != null) shell.toast(T.t("Não foi possível importar: %s", err));
                done.accept(saved);
            });
        }, "importar").start();
    }

    @Override
    public void exportFiles(List<String> paths) {
        if (Build.VERSION.SDK_INT >= 29) {
            exportAll(paths, null);
            return;
        }
        exports = paths;
        startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), REQ_EXPORT);
    }

    /** Without a chosen folder, each type goes to its public folder (Pictures, Movies, Music or Download). */
    private void exportAll(List<String> paths, Uri tree) { exportAll(paths, tree, null, null); }

    /** parent: folder of a drive (USB) inside tree; done then runs instead of the usual notice. */
    private void exportAll(List<String> paths, Uri tree, Uri parent, Runnable done) {
        new Thread(() -> {
            String error = null;
            for (String p : paths) {
                String name = p.substring(p.lastIndexOf('/') + 1), mime = Media.mime(name);
                Uri to = null;
                try (InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(Session.open(p, false))) {
                    to = tree != null ? DocumentsContract.createDocument(getContentResolver(), parent != null ? parent
                            : DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree)), mime, name) : publicFile(name, mime);
                    if (to == null) throw new IOException(name);
                    try (OutputStream out = getContentResolver().openOutputStream(to)) {
                        copy(in, out);
                    }
                    if (tree == null) {
                        ContentValues v = new ContentValues();
                        v.put(MediaStore.MediaColumns.IS_PENDING, 0);
                        getContentResolver().update(to, v, null, null);
                    }
                } catch (Exception e) {
                    error = e.getMessage();
                    if (to != null && tree == null) getContentResolver().delete(to, null, null);
                }
            }
            String err = error;
            ui.post(() -> {
                if (err != null) shell.toast(T.t("Não foi possível salvar: %s", err));
                else if (done == null) shell.toast(T.t("Salvo no celular, na pasta Shield OS"));
                if (done != null) done.run();
            });
        }, "exportar").start();
    }

    // ---------------- USB drives ----------------

    private String usbTree(String id) {
        String t = getSharedPreferences("usb", MODE_PRIVATE).getString(id, null);
        if (t == null) return null;
        for (android.content.UriPermission p : getContentResolver().getPersistedUriPermissions())
            if (p.getUri().toString().equals(t) && p.isReadPermission()) return t;
        return null;
    }

    @Override
    public List<String[]> usbVolumes() {
        List<String[]> out = new ArrayList<>();
        for (String[] v : Usb.volumes(this)) out.add(new String[] {v[0], v[1], v[2], v[3], usbTree(v[0]) != null ? "1" : "0"});
        return out;
    }

    @Override
    public void usbAccess(String id, Consumer<String> ok) {
        String t = usbTree(id);
        if (t != null) {
            ok.accept(t);
            return;
        }
        StorageVolume v = Usb.volume(this, id);
        if (v == null) {
            ok.accept(null);
            return;
        }
        usbAsking = id;
        usbGranted = ok;
        Intent i = Build.VERSION.SDK_INT >= 29 ? v.createOpenDocumentTreeIntent() : new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        try {
            startActivityForResult(i, REQ_USB);
        } catch (RuntimeException e) {
            usbGranted = null;
            ok.accept(null);
        }
    }

    @Override
    public void usbList(String tree, String doc, Consumer<List<String[]>> done) {
        new Thread(() -> {
            List<String[]> out = new ArrayList<>();
            boolean failed = false;
            try {
                Uri t = Uri.parse(tree);
                Uri kids = DocumentsContract.buildChildDocumentsUriUsingTree(t, doc != null ? doc : DocumentsContract.getTreeDocumentId(t));
                try (Cursor c = getContentResolver().query(kids, new String[] {DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                        DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE, DocumentsContract.Document.COLUMN_LAST_MODIFIED}, null, null, null)) {
                    while (c != null && c.moveToNext()) {
                        boolean dir = DocumentsContract.Document.MIME_TYPE_DIR.equals(c.getString(2));
                        out.add(new String[] {c.getString(0), String.valueOf(c.getString(1)), dir ? "d" : "f", String.valueOf(c.isNull(3) ? 0 : c.getLong(3)), String.valueOf(c.isNull(4) ? 0 : c.getLong(4))});
                    }
                }
            } catch (RuntimeException e) {
                failed = true;
            }
            boolean bad = failed;
            ui.post(() -> done.accept(bad ? null : out));
        }, "usb").start();
    }

    @Override
    public void usbImport(String tree, List<String> docs, String folder, Consumer<List<String>> done) {
        Uri t = Uri.parse(tree);
        List<Uri> uris = new ArrayList<>();
        for (String d : docs) uris.add(DocumentsContract.buildDocumentUriUsingTree(t, d));
        importAll(uris, n -> folder, done);
    }

    @Override
    public void usbExport(String tree, String doc, List<String> paths, Runnable done) {
        Uri t = Uri.parse(tree);
        exportAll(paths, t, DocumentsContract.buildDocumentUriUsingTree(t, doc != null ? doc : DocumentsContract.getTreeDocumentId(t)), done);
    }

    private Uri publicFile(String name, String mime) {
        Uri base;
        String dir;
        if (mime.startsWith("image/")) {
            base = MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
            dir = "Pictures";
        } else if (mime.startsWith("video/")) {
            base = MediaStore.Video.Media.EXTERNAL_CONTENT_URI;
            dir = "Movies";
        } else if (mime.startsWith("audio/")) {
            base = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
            dir = "Music";
        } else {
            if (Build.VERSION.SDK_INT < 29) return null;
            base = MediaStore.Downloads.EXTERNAL_CONTENT_URI;
            dir = "Download";
        }
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        v.put(MediaStore.MediaColumns.MIME_TYPE, mime);
        v.put(MediaStore.MediaColumns.RELATIVE_PATH, dir + "/Shield OS");
        v.put(MediaStore.MediaColumns.IS_PENDING, 1);
        return getContentResolver().insert(base, v);
    }

    // ---------------- the internal storage of Android (Shield Transfer) ----------------

    private Consumer<Boolean> storageAsked;

    @Override
    public boolean androidAllowed() {
        if (Build.VERSION.SDK_INT >= 30) return android.os.Environment.isExternalStorageManager();
        return checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }

    @Override
    public void androidAsk(Consumer<Boolean> ok) {
        if (androidAllowed()) {
            ok.accept(true);
            return;
        }
        storageAsked = ok;
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + getPackageName())));
            } catch (RuntimeException e) {  // some phones only have the list of all the apps
                try {
                    startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
                } catch (RuntimeException e2) {
                    storageAsked = null;
                    ok.accept(false);
                }
            }
        } else requestPermissions(new String[] {Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQ_STORAGE);
    }

    private void storageAnswered() {
        Consumer<Boolean> ok = storageAsked;
        if (ok == null) return;
        storageAsked = null;
        ok.accept(androidAllowed());
    }

    @Override
    public String androidRoot() {
        return androidAllowed() ? android.os.Environment.getExternalStorageDirectory().getAbsolutePath() : null;
    }

    @Override
    public long[] androidSpace() {
        File r = android.os.Environment.getExternalStorageDirectory();
        return new long[] {r.getTotalSpace(), r.getUsableSpace()};
    }

    /** Only inside the internal storage: nothing of the app itself nor of the system. */
    private File inStorage(String path) throws IOException {
        File root = android.os.Environment.getExternalStorageDirectory().getCanonicalFile(), f = new File(path).getCanonicalFile();
        if (!f.getPath().equals(root.getPath()) && !f.getPath().startsWith(root.getPath() + "/")) throw new IOException(T.t("fora do armazenamento interno"));
        return f;
    }

    @Override
    public List<String[]> androidList(String path) {
        if (!androidAllowed()) return null;
        try {
            File[] all = inStorage(path).listFiles();
            if (all == null) return null;
            List<String[]> out = new ArrayList<>();
            for (File f : all)
                out.add(new String[] {f.getName(), f.isDirectory() ? "d" : "f", String.valueOf(f.isDirectory() ? 0 : f.length()), String.valueOf(f.lastModified())});
            return out;
        } catch (IOException e) {
            return null;
        }
    }

    private static int countFiles(File f) {
        if (!f.isDirectory()) return 1;
        int n = 0;
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) n += countFiles(k);
        return n;
    }

    @Override
    public void androidImport(List<String> paths, String folder, java.util.function.BiConsumer<Integer, Integer> progress,
                              java.util.function.BooleanSupplier cancel, Consumer<String> done) {
        new Thread(() -> {
            String error = null;
            try {
                List<File> from = new ArrayList<>();
                int total = 0;
                for (String p : paths) {
                    File f = inStorage(p);
                    from.add(f);
                    total += countFiles(f);
                }
                int[] count = {0};
                for (File f : from) {
                    if (cancel.getAsBoolean()) break;
                    importOne(f, folder, count, total, progress, cancel);
                }
            } catch (Exception e) {
                error = e.getMessage() == null ? e.toString() : e.getMessage();
            }
            String err = error;
            ui.post(() -> done.accept(err));
        }, "android-importar").start();
    }

    private void importOne(File f, String folder, int[] count, int total, java.util.function.BiConsumer<Integer, Integer> progress,
                           java.util.function.BooleanSupplier cancel) throws IOException {
        if (cancel.getAsBoolean()) return;
        if (f.isDirectory()) {
            String to = Media.unused(folder, f.getName());
            Session.Result r = Session.now("run", "", "mkdir", "-p", "--", to);
            if (!r.ok()) throw new IOException(r.error());
            File[] kids = f.listFiles();
            if (kids != null) for (File k : kids) importOne(k, to, count, total, progress, cancel);
            return;
        }
        String path = Media.unused(folder, f.getName());
        try (InputStream in = new java.io.FileInputStream(f);
             OutputStream out = new ParcelFileDescriptor.AutoCloseOutputStream(Session.open(path, true))) {
            copy(in, out);
        } catch (IOException e) {
            Session.now("run", "", "rm", "-f", "--", path);
            throw e;
        }
        count[0]++;
        int n = count[0];
        ui.post(() -> progress.accept(n, total));
    }

    @Override
    public void androidExport(List<String> paths, String folder, java.util.function.BiConsumer<Integer, Integer> progress,
                              java.util.function.BooleanSupplier cancel, Consumer<String> done) {
        new Thread(() -> {
            String error = null;
            try {
                File to = inStorage(folder);
                int total = 0;
                for (String p : paths) total += countShield(p);
                int[] count = {0};
                for (String p : paths) {
                    if (cancel.getAsBoolean()) break;
                    exportOne(p, to, count, total, progress, cancel);
                }
            } catch (Exception e) {
                error = e.getMessage() == null ? e.toString() : e.getMessage();
            }
            String err = error;
            ui.post(() -> done.accept(err));
        }, "android-exportar").start();
    }

    /** A folder of Shield OS: its rows (name, type, size, modified, mode); null for a file. */
    private static List<String[]> shieldDir(String path) {
        Session.Result r = Session.now("ls", path);
        return r.ok() ? r.rows(5) : null;
    }

    private static int countShield(String path) {
        List<String[]> kids = shieldDir(path);
        if (kids == null) return 1;
        int n = 0;
        for (String[] k : kids) if (!k[1].equals("c")) n += k[1].equals("d") ? countShield(path + "/" + k[0]) : 1;
        return n;
    }

    private static File unusedFile(File dir, String name) {
        File f = new File(dir, name);
        int dot = name.lastIndexOf('.'), i = 1;
        String stem = dot > 0 ? name.substring(0, dot) : name, ext = dot > 0 ? name.substring(dot) : "";
        while (f.exists()) f = new File(dir, stem + " (" + i++ + ")" + ext);
        return f;
    }

    private void exportOne(String path, File dir, int[] count, int total, java.util.function.BiConsumer<Integer, Integer> progress,
                           java.util.function.BooleanSupplier cancel) throws IOException {
        if (cancel.getAsBoolean()) return;
        String name = path.substring(path.lastIndexOf('/') + 1);
        List<String[]> kids = shieldDir(path);
        if (kids != null) {
            File to = unusedFile(dir, name);
            if (!to.mkdirs()) throw new IOException(T.t("não foi possível criar %s", to.getName()));
            for (String[] k : kids) if (!k[1].equals("c")) exportOne(path + "/" + k[0], to, count, total, progress, cancel);
            return;
        }
        File to = unusedFile(dir, name);
        try (InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(Session.open(path, false)); OutputStream out = new java.io.FileOutputStream(to)) {
            copy(in, out);
        } catch (IOException e) {
            to.delete();
            throw e;
        }
        android.media.MediaScannerConnection.scanFile(this, new String[] {to.getPath()}, null, null);  // shows up in the Gallery of Android
        count[0]++;
        int n = count[0];
        ui.post(() -> progress.accept(n, total));
    }

    @Override
    public String usbMkdir(String tree, String doc, String name) {
        try {
            Uri t = Uri.parse(tree);
            Uri parent = DocumentsContract.buildDocumentUriUsingTree(t, doc != null ? doc : DocumentsContract.getTreeDocumentId(t));
            Uri made = DocumentsContract.createDocument(getContentResolver(), parent, DocumentsContract.Document.MIME_TYPE_DIR, name);
            return made == null ? null : DocumentsContract.getDocumentId(made);
        } catch (Exception e) {
            return null;
        }
    }

    // ---------------- life cycle ----------------

    @Override
    protected void onPause() {
        shell.away(true);
        super.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        shell.away(false);
        storageAnswered();  // back from the screen of Android where "Acesso a todos os arquivos" is turned on
    }

    @Override
    public void onBackPressed() { shell.back(); }

    @Override
    public boolean dispatchKeyEvent(android.view.KeyEvent e) {
        if (shell != null && shell.keyShortcut(e)) return true;  // keyboard shortcuts of the system
        return super.dispatchKeyEvent(e);
    }

    @Override
    protected void onStop() {
        super.onStop();
        shell.background();
    }

    @Override
    public void refused(String permission) { ui.post(() -> shell.permission(permission, T.t("localização"))); }

    private android.content.SharedPreferences granted() { return getSharedPreferences("permissions", MODE_PRIVATE); }

    /** Asked once, when the app opens for the first time. */
    private void askPermissions() {
        if (granted().getBoolean("asked", false)) {
            askFiles();  // installed before this question existed: asked once after the update
            return;
        }
        granted().edit().putBoolean("asked", true).apply();
        requestPermissions(new String[] {Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO,
                Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION}, REQ_PERMS);
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] names, int[] results) {
        if (req == REQ_STORAGE) {
            storageAnswered();
            return;
        }
        android.content.SharedPreferences.Editor e = granted().edit();
        for (int i = 0; i < names.length; i++) e.putBoolean(names[i], results[i] == PackageManager.PERMISSION_GRANTED);
        e.apply();
        askFiles();
    }

    /** Once (at the first start, or once after an update): the access to all the files, for Transferência. */
    private void askFiles() {
        if (granted().getBoolean("asked_files", false) || isFinishing()) return;
        granted().edit().putBoolean("asked_files", true).apply();
        if (androidAllowed()) return;
        new android.app.AlertDialog.Builder(this)
                .setTitle(T.t("Acesso aos arquivos"))
                .setMessage(T.t("O Shield App precisa de acesso a todos os arquivos para copiar entre o Android e o Shield OS (Transferência)."))
                .setNegativeButton(T.t("Agora não"), null)
                .setPositiveButton(T.t("Permitir"), (d, w) -> androidAsk(ok -> {}))
                .show();
    }

    @Override
    public boolean askAgain(String permission) {
        if (!granted().getBoolean(permission, false)) return false;
        granted().edit().remove(permission).apply();
        requestPermissions(new String[] {permission}, REQ_PERMS);
        return true;
    }

    @Override
    protected void onDestroy() {
        unregisterReceiver(screenOff);
        unregisterReceiver(usbEvents);
        if (self == this) {
            self = null;
            Hal.setPermissionRequester(null);
        }
        super.onDestroy();
    }
}

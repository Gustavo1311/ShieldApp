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
import com.shield.app.ui.Media;
import com.shield.app.ui.Session;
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
public final class MainActivity extends Activity implements Shell.Platform, Hal.PermissionRequester {
    private static final int REQ_FILE = 41, REQ_PERMS = 42, REQ_IMPORT = 43, REQ_EXPORT = 44;
    private static final int MAX_IMPORT = 32 * 1024 * 1024;

    private static Thread bootThread;
    private static MainActivity self;  // current screen: the boot may finish after it is recreated
    private static boolean resetOnHalt;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private Shell shell;
    private Shell.Picked picked;
    private Function<String, String> importFolder;
    private Consumer<List<String>> importDone;
    private List<String> exports;

    private final BroadcastReceiver screenOff = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) { shell.lock(); }
    };

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        self = this;
        // privacy: no screenshots and no thumbnail in "recent apps".
        // Only the debug variant accepts turning this off, for the automated tests.
        boolean debug = (getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0;
        if (!(debug && getIntent().getBooleanExtra("ui_test", false)))
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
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
        setContentView(shell);
        hideStatusBar();
        registerReceiver(screenOff, new IntentFilter(Intent.ACTION_SCREEN_OFF));
        com.shield.app.hal.Reminders.restore(this);
        noticeTapped(getIntent());
        if (ShieldNative.isBooted()) shell.booted();
        else if (!installed && !T.chosen()) shell.bootLanguage(this::startSystem);
        else startSystem();
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        noticeTapped(i);
    }

    /** A notification of a reminder was tapped: opens the app of it after unlocking. */
    private void noticeTapped(Intent i) {
        if (i != null && i.hasExtra(com.shield.app.hal.Reminders.OPEN))
            shell.openFromNotice(i.getStringExtra(com.shield.app.hal.Reminders.OPEN), i.getStringExtra(com.shield.app.hal.Reminders.ARG));
    }

    private void hideStatusBar() {
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            WindowInsetsController c = getWindow().getInsetsController();
            if (c == null) return;
            c.hide(WindowInsets.Type.statusBars());
            c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        } else {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
    }

    @Override
    public void onWindowFocusChanged(boolean has) {
        super.onWindowFocusChanged(has);
        if (has) hideStatusBar();
    }

    private File baseDir() { return new File(getFilesDir(), "shieldos"); }

    private void startSystem() {
        askPermissions();
        shell.bootProgress(T.t("Iniciando…"), -1);
        if (bootThread != null && bootThread.isAlive()) return;
        File base = baseDir();
        Context app = getApplicationContext();
        bootThread = new Thread(() -> {
            String notice, key;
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
            onUi(a -> {
                a.shell.appKey(key);
                Hal.setOfficial(key, new Hal.Official() {
                    @Override
                    public byte[] download(String name, int build) throws IOException { return RootfsInstaller.fetchPackage(app, base, name, build); }

                    @Override
                    public void openWindow(String path) { onUi(m -> m.shell.openProgram(path)); }
                });
                a.shell.bootProgress(T.t("Iniciando serviços…"), -1);
            });
            File data = new File(base, "private");
            //noinspection ResultOfMethodCallIgnored
            data.mkdirs();
            int r = ShieldNative.boot(RootfsInstaller.rootfs(base).getAbsolutePath(), data.getAbsolutePath());
            if (r != 0) {
                onUi(a -> a.shell.bootError(T.t("O núcleo não iniciou (código %s).", r), a::startSystem));
                return;
            }
            onUi(a -> {
                a.shell.notice(notice);
                a.shell.booted();
            });
            int mode = ShieldNative.waitForHalt();
            if (resetOnHalt) RootfsInstaller.factoryReset(base);
            onUi(a -> a.halted(mode == ShieldNative.POWER_REBOOT || resetOnHalt));
        }, "shield-boot");
        bootThread.start();
    }

    private interface OnUi { void run(MainActivity a); }

    private static void onUi(OnUi r) {
        new Handler(Looper.getMainLooper()).post(() -> {
            if (self != null) r.run(self);
        });
    }

    private void halted(boolean restart) {
        if (restart) startActivity(Intent.makeRestartActivityTask(getComponentName()));
        else finishAndRemoveTask();
        // the kernel does not restart inside the same process
        ui.postDelayed(() -> Runtime.getRuntime().exit(0), restart ? 0 : 300);
    }

    // ---------------- Shell.Platform ----------------

    @Override
    public void power(int mode) {
        shell.bootProgress(mode == ShieldNative.POWER_REBOOT ? T.t("Reiniciando…") : T.t("Desligando…"), -1);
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
    public void pickFile(Shell.Picked cb) {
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
        if (result == RESULT_OK && data != null && req == REQ_EXPORT && exports != null) {
            exportAll(exports, data.getData());
            return;
        }
        if (req != REQ_FILE || result != RESULT_OK || data == null || data.getData() == null || picked == null) return;
        Uri uri = data.getData();
        Shell.Picked cb = picked;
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
    private void exportAll(List<String> paths, Uri tree) {
        new Thread(() -> {
            String error = null;
            for (String p : paths) {
                String name = p.substring(p.lastIndexOf('/') + 1), mime = Media.mime(name);
                Uri to = null;
                try (InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(Session.open(p, false))) {
                    to = tree != null ? DocumentsContract.createDocument(getContentResolver(),
                            DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree)), mime, name) : publicFile(name, mime);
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
            ui.post(() -> shell.toast(err != null ? T.t("Não foi possível salvar: %s", err) : T.t("Salvo no celular, na pasta Shield OS")));
        }, "exportar").start();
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
    }

    @Override
    public void onBackPressed() { shell.back(); }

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
        if (granted().getBoolean("asked", false)) return;
        granted().edit().putBoolean("asked", true).apply();
        requestPermissions(new String[] {Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO,
                Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION}, REQ_PERMS);
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] names, int[] results) {
        android.content.SharedPreferences.Editor e = granted().edit();
        for (int i = 0; i < names.length; i++) e.putBoolean(names[i], results[i] == PackageManager.PERMISSION_GRANTED);
        e.apply();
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
        if (self == this) {
            self = null;
            Hal.setPermissionRequester(null);
        }
        super.onDestroy();
    }
}

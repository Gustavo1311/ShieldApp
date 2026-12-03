package com.shield.app;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;

import com.shield.app.hal.Biometric;
import com.shield.app.hal.Hal;
import com.shield.app.ui.Shell;
import com.shield.app.ui.T;
import com.shield.app.ui.Theme;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;

/** Instala e inicia o Shield OS e hospeda a interface grafica. */
public final class MainActivity extends Activity implements Shell.Platform, Hal.PermissionRequester {
    private static final int REQ_FILE = 41, REQ_PERMS = 42;
    private static final int MAX_IMPORT = 32 * 1024 * 1024;

    private static Thread bootThread;
    private static MainActivity self;  // tela atual: o boot pode terminar depois de ela ser recriada
    private static boolean resetOnHalt;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private Shell shell;
    private Shell.Picked picked;

    private final BroadcastReceiver screenOff = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) { shell.lock(); }
    };

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        self = this;
        // privacidade: sem capturas de tela nem miniatura em "apps recentes".
        // So a variante de debug aceita desligar isso, para os testes automaticos.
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
        if (ShieldNative.isBooted()) shell.booted();
        else if (!installed && !T.chosen()) shell.bootLanguage(this::startSystem);
        else startSystem();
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
        // o nucleo nao reinicia dentro do mesmo processo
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
        if (req != REQ_FILE || result != RESULT_OK || data == null || data.getData() == null || picked == null) return;
        Uri uri = data.getData();
        Shell.Picked cb = picked;
        new Thread(() -> {
            String name = "arquivo";
            try (Cursor c = getContentResolver().query(uri, new String[] {OpenableColumns.DISPLAY_NAME}, null, null, null)) {
                if (c != null && c.moveToFirst() && c.getString(0) != null) name = c.getString(0).replace('/', '_');
            } catch (RuntimeException ignored) {
            }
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

    // ---------------- ciclo de vida ----------------

    @Override
    public void onBackPressed() { shell.back(); }

    @Override
    protected void onStop() {
        super.onStop();
        shell.background();
    }

    @Override
    public void requestPermissions(String[] perms) { ui.post(() -> requestPermissions(perms, REQ_PERMS)); }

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

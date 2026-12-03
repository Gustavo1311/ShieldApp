package com.shield.app;

import android.app.Activity;
import android.app.AlarmManager;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;

import com.shield.app.hal.Hal;

import java.io.File;
import java.io.InputStream;

/**
 * Shield App: tela unica que instala, inicia e mostra o Shield OS.
 */
public final class MainActivity extends Activity implements ShieldNative.Listener, TerminalView.Callbacks, Hal.PermissionRequester {
    private static final int REQ_IMPORT = 41;
    private static final int REQ_PERMS = 42;
    private static Thread bootThread;

    private TerminalView term;
    private Button ctrlButton;
    private final Handler ui = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // privacidade: bloqueia capturas de tela e a miniatura em "apps recentes"
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE);
        getWindow().setStatusBarColor(0xFF101418);
        getWindow().setNavigationBarColor(0xFF101418);
        // de borda a borda em todas as versoes: o espacamento das barras e do teclado e aplicado abaixo
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
        } else {
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }

        Hal.init(this);
        Hal.setPermissionRequester(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF101418);
        term = new TerminalView(this);
        term.setCallbacks(this);
        root.addView(term, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        root.addView(buildExtraKeys());
        // Android 15+ desenha de borda a borda: respeita barras do sistema, recorte da tela e teclado
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets s = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.ime() | WindowInsets.Type.displayCutout());
                v.setPadding(s.left, s.top, s.right, s.bottom);
            } else {
                v.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                        insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            }
            return insets;
        });
        setContentView(root);

        ShieldNative.setListener(this);
        startSystem();
        term.requestFocus();
    }

    private View buildExtraKeys() {
        HorizontalScrollView sv = new HorizontalScrollView(this);
        sv.setHorizontalScrollBarEnabled(false);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setBackgroundColor(0xFF1B2128);
        String[][] keys = {
                {"ESC", "\u001b"}, {"CTRL", null}, {"TAB", "\t"}, {"←", "\u001b[D"}, {"↑", "\u001b[A"},
                {"↓", "\u001b[B"}, {"→", "\u001b[C"}, {"|", "|"}, {"/", "/"}, {"-", "-"}, {"~", "~"},
                {"$", "$"}, {"&", "&"}, {">", ">"}, {"^C", "\u0003"}, {"^D", "\u0004"},
        };
        for (String[] k : keys) {
            Button b = new Button(this, null, android.R.attr.borderlessButtonStyle);
            b.setText(k[0]);
            b.setTextColor(Color.WHITE);
            b.setAllCaps(false);
            b.setMinWidth(0);
            b.setMinimumWidth(0);
            b.setPadding(28, 0, 28, 0);
            b.setGravity(Gravity.CENTER);
            final String seq = k[1];
            if (seq == null) {
                ctrlButton = b;
                b.setOnClickListener(v -> {
                    term.setCtrlArmed(!term.isCtrlArmed());
                    b.setTextColor(term.isCtrlArmed() ? 0xFFF0A45D : Color.WHITE);
                    term.invalidate();
                });
            } else {
                b.setOnClickListener(v -> {
                    ShieldNative.input(seq.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    term.showKeyboard();
                });
            }
            row.addView(b, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(42)));
        }
        sv.addView(row);
        return sv;
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    private File baseDir() {
        return new File(getFilesDir(), "shieldos");
    }

    private synchronized void startSystem() {
        if (ShieldNative.isBooted() || (bootThread != null && bootThread.isAlive())) return;
        bootThread = new Thread(() -> {
            File base = baseDir();
            try {
                ShieldNative.print("Shield App " + appVersion() + " - iniciando o Shield OS\n");
                RootfsInstaller.install(this, base, ShieldNative::print);
            } catch (Exception e) {
                ShieldNative.print("\nERRO ao instalar o sistema: " + e.getMessage()
                        + "\nConfira a conexao e use 'Tentar instalar de novo' no menu (toque longo na tela).\n");
                return;
            }
            File data = new File(base, "private");
            //noinspection ResultOfMethodCallIgnored
            data.mkdirs();
            int r = ShieldNative.boot(RootfsInstaller.rootfs(base).getAbsolutePath(), data.getAbsolutePath());
            if (r != 0) {
                ShieldNative.print("\nERRO: o nucleo nao iniciou (codigo " + r + ").\n");
                return;
            }
            ui.post(() -> ShieldNative.resize(ShieldNative.emulator().cols(), ShieldNative.emulator().rows()));
            int mode = ShieldNative.waitForHalt();
            ui.post(() -> onHalted(mode));
        }, "shield-boot");
        bootThread.start();
    }

    private String appVersion() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "?";
        }
    }

    private void onHalted(int mode) {
        if (mode == ShieldNative.POWER_REBOOT) {
            restartApp();
        } else {
            finishAndRemoveTask();
            ui.postDelayed(() -> System.exit(0), 300);
        }
    }

    private void restartApp() {
        Intent i = new Intent(this, MainActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        PendingIntent pi = PendingIntent.getActivity(this, 1, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_CANCEL_CURRENT);
        AlarmManager am = (AlarmManager) getSystemService(Context.ALARM_SERVICE);
        if (am != null) am.set(AlarmManager.RTC, System.currentTimeMillis() + 400, pi);
        finishAffinity();
        System.exit(0);
    }

    // ---------------- callbacks ----------------

    @Override
    public void onScreenChanged() {
        if (term != null) term.onScreenChanged();
    }

    @Override
    public void onTerminalResized(int cols, int rows) {
        ShieldNative.resize(cols, rows);
    }

    @Override
    public void onCtrlConsumed() {
        if (ctrlButton != null) ui.post(() -> ctrlButton.setTextColor(Color.WHITE));
    }

    @Override
    public void onLongPressMenu() {
        String[] items = {"Colar", "Copiar todo o texto", "Fonte maior", "Fonte menor",
                "Importar arquivo (.spi etc.) para /mnt/import", "Desligar o Shield OS", "Reset de fabrica (apaga tudo)",
                "Tentar instalar de novo"};
        new AlertDialog.Builder(this)
                .setTitle("Shield App")
                .setItems(items, (d, which) -> {
                    switch (which) {
                        case 0: paste(); break;
                        case 1: copyAll(); break;
                        case 2: term.setTextSize(term.getTextSizePx() * 1.15f); break;
                        case 3: term.setTextSize(term.getTextSizePx() / 1.15f); break;
                        case 4: pickImport(); break;
                        case 5: confirmShutdown(); break;
                        case 6: confirmReset(); break;
                        case 7: startSystem(); break;
                    }
                })
                .show();
    }

    private void paste() {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm == null || !cm.hasPrimaryClip() || cm.getPrimaryClip() == null) return;
        CharSequence t = cm.getPrimaryClip().getItemAt(0).coerceToText(this);
        if (t != null) term.send(t.toString());
    }

    private void copyAll() {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            ClipData clip = ClipData.newPlainText("Shield OS", ShieldNative.emulator().text());
            // marca como sensivel: o Android 13+ nao mostra a previa
            android.os.PersistableBundle extras = new android.os.PersistableBundle();
            extras.putBoolean("android.content.extra.IS_SENSITIVE", true);
            clip.getDescription().setExtras(extras);
            cm.setPrimaryClip(clip);
        }
    }

    private void pickImport() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        startActivityForResult(i, REQ_IMPORT);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_IMPORT || resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        String name = "arquivo";
        try (Cursor c = getContentResolver().query(uri, new String[] {OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) name = c.getString(0);
        } catch (Exception ignored) {
        }
        final String fname = name;
        new Thread(() -> {
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                String path = RootfsInstaller.importFile(baseDir(), fname, in);
                ShieldNative.print("\r\n[Shield App] arquivo importado para " + path
                        + (fname.endsWith(".spi") ? "  (instale com: sudo spi install " + path + ")" : "") + "\n");
            } catch (Exception e) {
                ShieldNative.print("\r\n[Shield App] falha ao importar: " + e.getMessage() + "\n");
            }
        }).start();
    }

    private void confirmShutdown() {
        new AlertDialog.Builder(this)
                .setMessage("Desligar o Shield OS? Cofres abertos serao trancados.")
                .setPositiveButton("Desligar", (d, w) -> ShieldNative.shutdown(ShieldNative.POWER_HALT))
                .setNegativeButton("Cancelar", null)
                .show();
    }

    private void confirmReset() {
        new AlertDialog.Builder(this)
                .setTitle("Reset de fabrica")
                .setMessage("Isto apaga TODO o Shield OS (usuarios, arquivos, cofres e pacotes) e reinstala o sistema do zero. Continuar?")
                .setPositiveButton("Apagar tudo", (d, w) -> {
                    ShieldNative.shutdown(ShieldNative.POWER_HALT);
                    new Thread(() -> {
                        try {
                            Thread.sleep(1500);
                        } catch (InterruptedException ignored) {
                        }
                        RootfsInstaller.factoryReset(baseDir());
                        ui.post(this::restartApp);
                    }).start();
                })
                .setNegativeButton("Cancelar", null)
                .show();
    }

    @Override
    public void onBackPressed() {
        confirmShutdown();
    }

    @Override
    public void requestPermissions(String[] perms) {
        ui.post(() -> requestPermissions(perms, REQ_PERMS));
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_PERMS)
            ShieldNative.print("\r\n[Shield App] permissao do Android atualizada; repita o comando.\n");
    }

    @Override
    protected void onDestroy() {
        ShieldNative.setListener(null);
        Hal.setPermissionRequester(null);
        super.onDestroy();
    }
}

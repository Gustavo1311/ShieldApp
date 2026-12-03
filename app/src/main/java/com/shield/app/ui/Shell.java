package com.shield.app.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Rect;
import android.os.Build;
import android.view.DisplayCutout;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.shield.app.R;
import com.shield.app.hal.Hal;
import com.shield.app.ui.apps.InstallerApp;
import com.shield.app.ui.apps.SettingsApp;
import com.shield.app.ui.apps.SoftwareApp;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;

/** Ambiente grafico do Shield OS: janelas, barra superior, visao geral e bloqueio. */
public final class Shell extends FrameLayout {
    /** O que so a Activity pode fazer. */
    public interface Platform {
        void pickFile(Picked cb);
        /** Copia arquivos do Android para o Shield OS. folder: pasta de destino para cada nome. */
        void importFiles(String[] types, Function<String, String> folder, Consumer<List<String>> done);
        /** Copia arquivos do Shield OS para o Android. */
        void exportFiles(List<String> paths);
        /** Asks Android again when a permission was granted only once; false if it was refused. */
        boolean askAgain(String permission);
        void power(int mode);
        void factoryReset();
        void restartUi();
    }

    public interface Picked { void file(String name, byte[] data); }

    public static final class Entry {
        final String id, name, command;
        final int icon, color, order;
        boolean hidden;
        String pkg;  // pacote dono, quando pode ser desinstalado
        final Function<Shell, ShellApp> make;

        Entry(String id, String name, int icon, int color, Function<Shell, ShellApp> make, String command, int order) {
            this.id = id;
            this.name = name;
            this.icon = icon;
            this.color = color;
            this.make = make;
            this.command = command;
            this.order = order;
        }
    }

    static final class Window {
        Entry entry;
        ShellApp app;
        Bitmap thumb;
        Window from;  // aplicativo que abriu este; null se foi a tela inicial ou o menu
        int mode = Overview.HOME;
    }

    public final Platform platform;
    final List<Entry> entries = new ArrayList<>();
    final List<Window> windows = new ArrayList<>();
    final FrameLayout windowHost;
    Window current, last;
    private ShellApp active;  // quem esta na tela, desbloqueado e em primeiro plano
    private boolean away, full;
    boolean loggedIn;
    private String user = "";
    private final Overview overview;
    private final FrameLayout bar;
    private final TextView clock, battery;
    private final LinearLayout indicators;
    private final View handle;
    private final List<View> overlays = new ArrayList<>();
    private LockScreen lock;
    private BootScreen boot;
    private Bitmap wall;
    private int barHeight;
    private boolean resetAsked, administrator;
    private static String nextUser;  // conta escolhida antes de a tela ser recriada
    private String notice;

    public Shell(Context c, Platform p) {
        super(c);
        platform = p;
        setWillNotDraw(false);
        setFocusableInTouchMode(true);
        setDefaultFocusHighlightEnabled(false);  // senao um teclado fisico clareia a tela inteira
        barHeight = Ui.dp(36);
        baseEntries();

        overview = new Overview(this);
        addView(overview);
        windowHost = new FrameLayout(c);
        windowHost.setVisibility(GONE);
        addView(windowHost);

        bar = new FrameLayout(c);
        clock = Ui.bold(Ui.text(c, "", 14, Color.WHITE));
        clock.setGravity(Gravity.CENTER);
        bar.addView(clock, new LayoutParams(-2, -1, Gravity.CENTER));
        indicators = new LinearLayout(c);
        indicators.setGravity(Gravity.CENTER_VERTICAL);
        battery = Ui.bold(Ui.text(c, "", 13, Color.WHITE));
        bar.addView(indicators, new LayoutParams(-2, -1, Gravity.END));
        bar.setPadding(Ui.dp(16), 0, Ui.dp(16), 0);
        bar.setOnTouchListener(new OnTouchListener() {
            float y;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                if (e.getActionMasked() == MotionEvent.ACTION_DOWN) y = e.getRawY();
                if (e.getActionMasked() == MotionEvent.ACTION_UP && e.getRawY() - y > -Ui.dp(8)) v.performClick();
                return true;
            }
        });
        bar.setOnClickListener(v -> {
            if (lock == null && boot == null) quickSettings();
        });
        addView(bar);

        handle = new FrameLayout(c);
        View pill = new View(c);
        pill.setBackground(Ui.round(0xCCFFFFFF, 3));
        ((FrameLayout) handle).addView(pill, new LayoutParams(Ui.dp(110), Ui.dp(5), Gravity.CENTER));
        handle.setOnClickListener(v -> showOverview());
        handle.setOnTouchListener(this::dragHandle);
        addView(handle);
        place();
        tick();
    }

    private void baseEntries() {
        entries.clear();
        // sem estes dois nao haveria como reinstalar os demais, por isso ficam no APK
        entries.add(new Entry("software", T.t("Programas"), R.drawable.ic_package, 0xFF9141AC, SoftwareApp::new, null, 3));
        entries.add(new Entry("settings", T.t("Configurações"), R.drawable.ic_settings, 0xFF6F8396, SettingsApp::new, null, 4));
        Entry installer = new Entry("installer", T.t("Instalador"), R.drawable.ic_package, 0xFF26A269, InstallerApp::new, null, 4);
        installer.hidden = true;
        entries.add(installer);
    }

    /** Monta a grade com o que esta instalado: aplicativos com janela e comandos de pacotes. */
    public void refreshApps() { refreshApps(null); }

    public void refreshApps(Runnable then) {
        // refeito aqui porque o idioma pode ter mudado
        bar.setContentDescription(T.t("Barra superior"));
        handle.setContentDescription(T.t("Visão geral"));
        Session.call(apps -> Session.call(cmds -> {
            baseEntries();
            for (String[] x : apps.rows(2)) {
                if (x[0].equals("software") || x[0].equals("settings")) continue;
                Map<String, String> d = AppLoader.parse(x[1]);
                int icon = getResources().getIdentifier("ic_" + d.get("icon"), "drawable", getContext().getPackageName());
                String name = d.get(T.lang().equals("en") && d.containsKey("name.en") ? "name.en" : "name");
                Entry a = new Entry(x[0], name == null ? x[0] : name, icon != 0 ? icon : R.drawable.ic_package,
                        0xFF000000 | AppLoader.number(d.get("color"), 16, 0x6F8396), "program".equals(d.get("type")) ? s -> new ScriptApp(s, x[0], name) : null, null, AppLoader.number(d.get("order"), 10, 50));
                a.pkg = "app-" + x[0];
                entries.add(a);
            }
            for (String[] x : cmds.rows(3)) {
                Entry a = new Entry("cmd:" + x[0], x[0], R.drawable.ic_terminal, 0xFF2190A4, null, x[1], 100);
                a.pkg = x[2];
                a.hidden = true;  // command-line tools only show up in the Terminal
                entries.add(a);
            }
            entries.sort((p, q) -> p.order != q.order ? p.order - q.order : p.name.compareToIgnoreCase(q.name));
            overview.rebuild();
            if (then != null) then.run();
        }, "commands"), "apps");
    }

    /** Opens a program that is still being made ("shield-tools run"), replacing its previous window. */
    public void openProgram(String path) {
        if (!loggedIn || lock != null) return;
        String name = path.replaceFirst("/build/run$", "");
        String title = name.substring(name.lastIndexOf('/') + 1);
        closeThen("run:" + path, () -> launch(new Entry("run:" + path, title, R.drawable.ic_package, 0xFF6F8396, s -> new ScriptApp(s, path, title), null, 100), null));
    }

    Entry entry(String id) {
        for (Entry e : entries) if (e.id.equals(id)) return e;
        return null;
    }

    /** Abre o que um pacote instalou; false se ele nao tem nada para abrir. */
    public boolean openPackage(String pkg) {
        for (Entry e : entries) if (pkg.equals(e.pkg)) {
            launch(e, null);
            return true;
        }
        return false;
    }

    /** Opcoes ao segurar um icone na barra ou no menu. */
    void entryMenu(Entry e) {
        boolean atHome = overview.home.has(e.id), atDock = overview.dock.shelf.has(e.id);
        List<String> labels = new ArrayList<>();
        List<Runnable> acts = new ArrayList<>();
        labels.add(atHome ? T.t("Remover da tela inicial") : T.t("Adicionar à tela inicial"));
        acts.add(() -> pin(overview.home, e.id, atHome));
        labels.add(atDock ? T.t("Remover da barra") : T.t("Adicionar à barra"));
        acts.add(() -> pin(overview.dock.shelf, e.id, atDock));
        if (e.pkg != null && administrator) {
            labels.add(T.t("Desinstalar"));
            acts.add(() -> uninstall(e.pkg, e.command == null ? e.name : e.pkg, null));
        }
        int[] icons = {atHome ? R.drawable.ic_close : R.drawable.ic_home, atDock ? R.drawable.ic_close : R.drawable.ic_plus, R.drawable.ic_trash};
        menu(e.name, labels.toArray(new String[0]), icons, acts.toArray(new Runnable[0]));
    }

    private static void pin(Shelf s, String id, boolean there) {
        if (there) s.remove(id);
        else s.add(id);
    }

    /** Pergunta, fecha a janela aberta e remove o pacote. */
    public void uninstall(String pkg, String name, Runnable done) {
        dialog(T.t("Remover %s?", name), T.t("Seus arquivos não são apagados."), null)
                .button(T.t("Remover"), Ui.DESTRUCTIVE, () -> Session.call(f -> {
                    // o que veio com o sistema pede a senha sempre
                    boolean factory = ("\n" + f.text() + "\n").contains("\n" + pkg + "\n");
                    closeThen(pkg.startsWith("app-") ? pkg.substring(4) : pkg, () ->
                            admin(factory ? T.t("Este programa faz parte do sistema.") : T.t("Para remover o programa."), factory, "", r -> {
                                if (r.ok()) toast(T.t("Programa removido"));
                                else if (r.status != Session.EACCES) toast(r.error());
                                refreshApps();
                                if (done != null) done.run();
                            }, "spi", "remove", pkg));
                }, "read", "/etc/spi/preinstall"))
                .button(T.t("Cancelar"), Ui.FLAT, null);
    }

    /** Aplicativo ausente: oferece instalar o que ja veio com o sistema. */
    private void offerInstall(String id, Object arg) {
        Session.call(r -> {
            for (String[] x : r.rows(9)) {
                if (!x[0].equals("app-" + id) || x[7].equals("installed")) continue;
                dialog(T.t("Instalar %s?", x[5]), T.t("Este aplicativo é necessário e não está instalado."), null)
                        .button(T.t("Instalar"), Ui.SUGGESTED, () -> admin(T.t("Para instalar o aplicativo."), q -> {
                            if (!q.ok()) {
                                if (q.status != Session.EACCES) toast(q.error());
                                return;
                            }
                            refreshApps(() -> launch(id, arg));
                        }, "spi", "install", x[0]))
                        .button(T.t("Cancelar"), Ui.FLAT, null);
                return;
            }
            toast(T.t("Este aplicativo não está instalado"));
        }, "packages");
    }

    // ---------------- disposicao ----------------

    private void place() {
        LayoutParams main = new LayoutParams(-1, -1);
        main.topMargin = full ? 0 : barHeight;
        main.bottomMargin = handle.getVisibility() == VISIBLE ? Ui.dp(26) : 0;
        overview.setLayoutParams(main);
        windowHost.setLayoutParams(new LayoutParams(main));
        bar.setLayoutParams(new LayoutParams(-1, barHeight, Gravity.TOP));
        handle.setLayoutParams(new LayoutParams(-1, Ui.dp(26), Gravity.BOTTOM));
    }

    @Override
    public WindowInsets onApplyWindowInsets(WindowInsets in) {
        int l, r, b, top = 0;
        boolean ime;
        if (Build.VERSION.SDK_INT >= 30) {
            android.graphics.Insets s = in.getInsets(WindowInsets.Type.navigationBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
            l = s.left;
            r = s.right;
            b = s.bottom;
            ime = in.isVisible(WindowInsets.Type.ime());
        } else {
            l = in.getSystemWindowInsetLeft();
            r = in.getSystemWindowInsetRight();
            b = in.getSystemWindowInsetBottom();
            ime = b > Ui.dp(120);
        }
        boolean centered = false;
        if (Build.VERSION.SDK_INT >= 28) {
            DisplayCutout cut = in.getDisplayCutout();
            if (cut != null) {
                top = cut.getSafeInsetTop();
                int mid = getResources().getDisplayMetrics().widthPixels / 2;
                for (Rect q : cut.getBoundingRects()) if (q.top == 0 && q.left < mid + Ui.dp(40) && q.right > mid - Ui.dp(40)) centered = true;
            }
        }
        if (full && !ime) l = r = b = 0;
        setPadding(l, 0, r, b);
        barHeight = Math.max(Ui.dp(36), top);
        // furo da camera no meio: o relogio vai para a esquerda
        clock.setLayoutParams(new LayoutParams(-2, -1, centered ? Gravity.START : Gravity.CENTER));
        handle.setVisibility(ime || full || lock != null || boot != null ? GONE : VISIBLE);
        place();
        return in;
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        if (w > 0 && h > 0 && w != ow) wall = Wallpaper.render(Theme.wallpaper, w, Math.max(h, getResources().getDisplayMetrics().heightPixels));
    }

    @Override
    protected void onDraw(Canvas c) {
        if (wall != null) c.drawBitmap(wall, null, new Rect(0, 0, getWidth(), Math.max(getHeight(), wall.getHeight() * 2)), null);
        if (boot != null) c.drawColor(Theme.window());
        else c.drawColor(current != null && lock == null ? 0xFF000000 : 0x38000000);
    }

    /** Aplica tema, cor e papel de parede em tudo que esta aberto. */
    public void restyle() {
        Theme.save();
        wall = Wallpaper.render(Theme.wallpaper, getWidth(), Math.max(getHeight(), getResources().getDisplayMetrics().heightPixels));
        for (Window w : windows) w.app.restyle();
        refreshApps();
        invalidate();
    }

    private final Runnable ticker = this::tick;

    private void tick() {
        clock.setText(android.text.format.DateFormat.getTimeFormat(getContext()).format(new Date()));
        if (lock != null) lock.tick();
        if (overview != null) overview.tick();
        int[] b = Hal.battery();
        battery.setText(b == null ? "" : b[0] + "%" + (b[1] == 1 ? " ⚡" : ""));
        removeCallbacks(ticker);
        postDelayed(ticker, 60000 - System.currentTimeMillis() % 60000 + 50);
    }

    /** Mostra na barra o que esta exposto: localizacao ligada e cofre aberto. */
    public void refreshStatus() {
        Session.call(p -> Session.call(v -> {
            indicators.removeAllViews();
            List<String[]> vs = v.rows(2);
            if (p.text().contains("location=on")) addIndicator(R.drawable.ic_location, T.t("Localização ligada"));
            if (!vs.isEmpty() && vs.get(0)[1].equals("1")) addIndicator(R.drawable.ic_unlock, T.t("Cofre aberto"));
            indicators.addView(battery);
        }, "vault"), "read", "/sys/kernel/privacy");
    }

    private void addIndicator(int icon, String desc) {
        View i = Ui.icon(getContext(), icon, 0xFFFFA348, 16);
        i.setContentDescription(desc);
        ((LinearLayout.LayoutParams) i.getLayoutParams()).rightMargin = Ui.dp(8);
        indicators.addView(i);
    }

    // ---------------- inicio, bloqueio e sessao ----------------

    private BootScreen bootScreen() {
        if (boot == null) {
            boot = new BootScreen(this);
            addView(boot, new LayoutParams(-1, -1));
            invalidate();
        }
        return boot;
    }

    public void bootProgress(String text, int pct) { bootScreen().progress(text, pct); }

    public void bootLanguage(Runnable next) { bootScreen().language(next); }

    public void bootError(String text, Runnable retry) { bootScreen().error(text, retry); }

    /** Chave publica que assina os aplicativos com janela. */
    public void appKey(String k) { AppLoader.key = k; }

    /** Aviso mostrado depois do primeiro desbloqueio. */
    public void notice(String s) { notice = s; }

    /** Nucleo no ar: espera os servicos e decide entre criar conta e bloquear. */
    public void booted() {
        Session.call(r -> {
            String[] f = r.text().split("\0");
            if (!f[0].equals("1")) postDelayed(this::booted, 300);
            else if (f.length < 2) bootScreen().setup();
            else {
                showLock(nextUser != null && java.util.Arrays.asList(f).subList(1, f.length).contains(nextUser) ? nextUser : f[1]);
                nextUser = null;
            }
        }, "state");
    }

    /** Escolhe outra conta na tela de bloqueio. A sessao aberta e encerrada e a tela recriada do zero. */
    void switchAccount() {
        Session.call(r -> {
            String[] f = r.text().split("\0");
            List<String> names = new ArrayList<>();
            List<Runnable> acts = new ArrayList<>();
            for (int i = 1; i < f.length; i++) {
                String n = f[i];
                if (n.equals(user)) continue;
                names.add(n);
                acts.add(() -> {
                    if (!loggedIn) enter(n);
                    else dialog(T.t("Sair da conta %s?", user), T.t("Os aplicativos abertos serão fechados. O que não foi salvo será perdido."), null)
                            .button(T.t("Sair"), Ui.DESTRUCTIVE, () -> enter(n))
                            .button(T.t("Cancelar"), Ui.FLAT, null);
                });
            }
            int[] icons = new int[names.size()];
            java.util.Arrays.fill(icons, R.drawable.ic_user);
            menu(T.t("Trocar de conta"), names.toArray(new String[0]), icons, acts.toArray(new Runnable[0]));
        }, "state");
    }

    private void enter(String who) {
        nextUser = who;
        for (Window w : windows) w.app.closed();
        windows.clear();
        Media.forget();
        Session.call(r -> {
            com.shield.app.ShieldNative.emulator().clear();
            platform.restartUi();
        }, "logout");
    }

    public boolean isAdmin() { return administrator; }

    void showLock(String who) {
        user = who;
        if (boot != null) removeView(boot);
        boot = null;
        if (lock != null) return;
        dismissAll();
        hideKeyboard();
        lock = new LockScreen(this, who);
        addView(lock, new LayoutParams(-1, -1));
        // o conteudo fica invisivel (e inacessivel) enquanto bloqueado
        windowHost.setVisibility(GONE);
        overview.setVisibility(GONE);
        handle.setVisibility(GONE);
        clock.setVisibility(GONE);
        invalidate();
        sync();
    }

    public void lock() {
        if (loggedIn && lock == null) showLock(user);
    }

    void unlocked(String who) {
        user = who;
        boolean first = !loggedIn;
        loggedIn = true;
        if (boot != null) removeView(boot);
        if (lock != null) removeView(lock);
        boot = null;
        lock = null;
        handle.setVisibility(VISIBLE);
        clock.setVisibility(VISIBLE);
        place();
        windowHost.setVisibility(current != null ? VISIBLE : GONE);
        overview.setVisibility(current != null ? GONE : VISIBLE);
        invalidate();
        if (first) {
            overview.show(Overview.HOME);
            overview.dock.shelf.load();
            overview.home.load();
            Session.call(r -> administrator = r.ok(), "isadmin");
            refreshApps();
            if (notice != null) toast(notice);
            notice = null;
        }
        refreshStatus();
        sync();
    }

    /** O Android escondeu ou mostrou o Shield App. */
    public void away(boolean v) {
        away = v;
        sync();
    }

    /** Avisa o aplicativo que saiu da tela e o que entrou. */
    private void sync() {
        ShellApp want = current != null && lock == null && boot == null && !away ? current.app : null;
        if (want == active) return;
        ShellApp old = active;
        active = want;
        if (full) fullscreen(false, false);
        if (old != null) old.paused();
        Window t = find("terminal");
        if (t != null && t.app == old) refreshApps();  // something may have been installed there
        if (want != null) want.resumed();
    }

    /** Esconde as barras enquanto o aplicativo atual estiver na tela. */
    public void fullscreen(boolean on, boolean landscape) {
        if (full == on) return;
        full = on;
        bar.setVisibility(on ? GONE : VISIBLE);
        handle.setVisibility(on || lock != null ? GONE : VISIBLE);
        ((android.app.Activity) getContext()).setRequestedOrientation(on && landscape
                ? android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE : android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
        if (Build.VERSION.SDK_INT >= 30 && getWindowInsetsController() != null) {
            if (on) getWindowInsetsController().hide(WindowInsets.Type.navigationBars());
            else getWindowInsetsController().show(WindowInsets.Type.navigationBars());
        }
        place();
        requestApplyInsets();
    }

    public String user() { return user; }

    public String home() { return "/home/" + user; }

    /** O Android pode encerrar o app em segundo plano: grava o cofre aberto antes. */
    public void background() {
        if (loggedIn) Session.call(v -> {
            List<String[]> s = v.rows(2);
            if (!s.isEmpty() && s.get(0)[1].equals("1")) Session.call(null, "run", "", "vault", "save");
        }, "vault");
    }

    // ---------------- janelas ----------------

    public void launch(String id, Object arg) {
        Entry e = entry(id);
        if (e != null) launch(e, arg);
        else offerInstall(id, arg);
    }

    private Window find(String id) {
        for (Window x : windows) if (x.entry.id.equals(id)) return x;
        return null;
    }

    void launch(Entry e, Object arg) {
        hideKeyboard();
        if (e.command != null) {
            launch("terminal", e.command);
            return;
        }
        if (find(e.id) != null) present(e, null, arg);
        else if (e.make != null) present(e, e.make.apply(this), arg);
        else AppLoader.load(this, e.id, app -> present(e, app, arg));
    }

    private void present(Entry e, ShellApp app, Object arg) {
        if (lock != null) return;  // bloqueou enquanto o aplicativo carregava
        Window w = find(e.id);
        if (w == null) {
            w = new Window();
            w.entry = e;
            w.app = app;
            app.start();
            windows.add(w);
        }
        if (w != current) origin(w);
        focus(w);
        if (arg != null) w.app.open(arg);
    }

    /** Guarda de onde o aplicativo foi aberto, para o Voltar. */
    private void origin(Window w) {
        for (Window x = current; x != null; x = x.from) if (x == w) return;  // voltando a quem abriu o atual
        w.from = current;
        if (current == null) w.mode = overview.mode() == Overview.APPS ? Overview.APPS : Overview.HOME;
    }

    /** Sai do aplicativo atual para onde ele foi aberto. */
    private void leaveToOrigin(Window w) {
        if (w.from != null) focus(w.from);
        else leave(w.mode);
    }

    void focus(Window w) {
        if (current != null && current != w) snapshot(current);
        current = last = w;
        windowHost.removeAllViews();
        windowHost.addView(w.app.host, new LayoutParams(-1, -1));
        overview.setVisibility(GONE);
        windowHost.setVisibility(VISIBLE);
        windowHost.setTranslationY(0);
        windowHost.setAlpha(0);
        windowHost.setScaleX(0.92f);
        windowHost.setScaleY(0.92f);
        windowHost.animate().alpha(1).scaleX(1).scaleY(1).setDuration(180).setListener(null).start();
        invalidate();
        sync();
    }

    private void snapshot(Window w) {
        View v = w.app.host;
        if (v.getWidth() == 0 || v.getHeight() == 0) return;
        w.thumb = Bitmap.createBitmap(Math.max(1, v.getWidth() / 2), Math.max(1, v.getHeight() / 2), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(w.thumb);
        c.scale(0.5f, 0.5f);
        v.draw(c);
    }

    /** Janelas abertas (gesto da barra fina). */
    public void showOverview() { leave(Overview.WINDOWS); }

    public void showHome() { leave(Overview.HOME); }

    private void leave(int mode) {
        if (lock != null || boot != null) return;
        hideKeyboard();
        if (current == null) {
            // o gesto alterna entre as janelas e a tela inicial
            overview.show(mode == overview.mode() ? Overview.HOME : mode);
            return;
        }
        snapshot(current);
        current = null;
        sync();
        windowHost.animate().alpha(0).scaleX(0.7f).scaleY(0.7f).setDuration(160).withEndAction(() -> {
            if (current == null) windowHost.setVisibility(GONE);
        }).start();
        overview.setVisibility(VISIBLE);
        overview.show(mode);
        invalidate();
    }

    /** Fecha o aplicativo (respeitando o que nao foi salvo) antes de remove-lo. */
    public void closeThen(String id, Runnable then) {
        Window w = find(id);
        if (w == null) then.run();
        else close(w, then);
    }

    void close(Window w) { close(w, null); }

    private void close(Window w, Runnable then) {
        w.app.confirmClose(() -> {
            boolean front = current == w;
            if (front) leaveToOrigin(w);
            w.app.closed();
            windows.remove(w);
            for (Window x : windows) if (x.from == w) {
                x.from = w.from;
                x.mode = w.mode;
            }
            if (current == null) {
                // fechou a ultima janela aberta: volta para onde ela foi aberta
                if (!front && windows.isEmpty() && overview.mode() == Overview.WINDOWS) overview.show(w.mode);
                else overview.rebuild();
            }
            if (then != null) then.run();
        });
    }

    public void close(ShellApp a) {
        for (Window w : new ArrayList<>(windows)) if (w.app == a) close(w);
    }

    private float handleY;

    private boolean dragHandle(View v, MotionEvent e) {
        float dy = Math.max(0, handleY - e.getRawY());
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                handleY = e.getRawY();
                return true;
            case MotionEvent.ACTION_MOVE:
                if (current != null) {
                    float s = 1 - Math.min(0.3f, dy / Math.max(1, getHeight()));
                    windowHost.setScaleX(s);
                    windowHost.setScaleY(s);
                    windowHost.setTranslationY(-dy * 0.35f);
                }
                return true;
            case MotionEvent.ACTION_UP:
                if (dy < Ui.dp(8) || dy > Ui.dp(40)) {
                    v.performClick();
                    return true;
                }
                // fallthrough
            case MotionEvent.ACTION_CANCEL:
                windowHost.animate().scaleX(1).scaleY(1).translationY(0).setDuration(150).start();
                return true;
        }
        return false;
    }

    /** Botao Voltar do Android. */
    public void back() {
        if (!overlays.isEmpty()) dismiss(overlays.get(overlays.size() - 1));
        else if (lock != null) lock.back();
        else if (boot != null) return;
        else if (current != null) {
            if (!current.app.back()) leaveToOrigin(current);
        } else if (overview.mode() != Overview.HOME) overview.show(Overview.HOME);
    }

    // ---------------- sobreposicoes ----------------

    private FrameLayout overlay(int dim) {
        FrameLayout f = new FrameLayout(getContext());
        f.setBackgroundColor(dim);
        f.setClickable(true);
        f.setOnClickListener(v -> dismiss(f));
        f.setAlpha(0);
        f.animate().alpha(1).setDuration(140).start();
        overlays.add(f);
        addView(f, new LayoutParams(-1, -1));
        return f;
    }

    private void dismiss(View v) {
        if (!overlays.remove(v)) return;
        hideKeyboard();
        removeView(v);
        if (v.getTag() instanceof Runnable) ((Runnable) v.getTag()).run();
    }

    private void dismissAll() {
        for (View v : new ArrayList<>(overlays)) dismiss(v);
    }

    public final class Dialog {
        private final FrameLayout layer;
        private final LinearLayout buttons;

        Dialog(String title, String body, View extra) {
            Context c = getContext();
            layer = overlay(0x80000000);
            Ui.Clamp card = new Ui.Clamp(c, 380);
            card.setBackground(Ui.round(Theme.popover(), 18));
            card.setElevation(Ui.dp(12));
            card.setClickable(true);
            card.setPadding(Ui.dp(22), Ui.dp(22), Ui.dp(22), Ui.dp(18));
            TextView t = Ui.bold(Ui.text(c, title, 19, Theme.fg()));
            t.setGravity(Gravity.CENTER);
            card.addView(t, Ui.wide(0));
            if (body != null) {
                TextView b = Ui.text(c, body, 15, Theme.dim());
                b.setGravity(Gravity.CENTER);
                card.addView(b, Ui.wide(8));
            }
            if (extra != null) card.addView(extra, Ui.wide(16));
            buttons = Ui.column(c);
            card.addView(buttons, Ui.wide(8));
            ScrollView sc = new ScrollView(c);
            sc.addView(card);
            LayoutParams p = new LayoutParams(-2, -2, Gravity.CENTER);
            p.setMargins(Ui.dp(22), Ui.dp(22), Ui.dp(22), Ui.dp(22));
            layer.addView(sc, p);
        }

        public Dialog button(String label, int kind, Runnable r) {
            buttons.addView(Ui.button(getContext(), label, kind, v -> {
                dismiss(layer);
                if (r != null) r.run();
            }), Ui.wide(8));
            return this;
        }

        public void close() { dismiss(layer); }
    }

    public Dialog dialog(String title, String body, View extra) { return new Dialog(title, body, extra); }

    /** Pergunta um texto ou senha. */
    public void ask(String title, String body, String hint, String initial, boolean password, String action, Consumer<String> cb) {
        ask(title, body, hint, initial, password, action, cb, null);
    }

    private void ask(String title, String body, String hint, String initial, boolean password, String action, Consumer<String> cb, Runnable cancelled) {
        EditText e = Ui.entry(getContext(), hint, password);
        if (initial != null) e.setText(initial);
        Dialog d = dialog(title, body, e);
        boolean[] sent = {false};
        Runnable ok = () -> {
            String s = e.getText().toString();
            if (s.trim().isEmpty()) return;
            sent[0] = true;
            cb.accept(password ? s : s.trim());
        };
        d.layer.setTag((Runnable) () -> post(() -> {
            if (!sent[0] && cancelled != null) cancelled.run();
        }));
        d.button(action, Ui.SUGGESTED, ok).button(T.t("Cancelar"), Ui.FLAT, null);
        e.setOnEditorActionListener((v, i, ev) -> {
            d.close();
            ok.run();
            return true;
        });
        e.setSelection(e.length());
        showKeyboard(e);
    }

    /** Menu de opcoes que sobe da parte de baixo. */
    public void menu(String title, String[] labels, int[] icons, Runnable[] actions) {
        Context c = getContext();
        FrameLayout layer = overlay(0x80000000);
        Ui.Clamp sheet = new Ui.Clamp(c, 480);
        sheet.setBackground(Ui.round(Theme.popover(), 18));
        sheet.setClickable(true);
        sheet.setPadding(0, Ui.dp(14), 0, Ui.dp(10));
        TextView t = Ui.bold(Ui.text(c, title, 16, Theme.fg()));
        t.setGravity(Gravity.CENTER);
        t.setPadding(Ui.dp(16), 0, Ui.dp(16), Ui.dp(8));
        sheet.addView(t, Ui.wide(0));
        for (int i = 0; i < labels.length; i++) {
            Runnable a = actions[i];
            sheet.addView(Ui.row(c, icons[i], labels[i], null, null, v -> {
                dismiss(layer);
                a.run();
            }), Ui.wide(0));
        }
        ScrollView sc = new ScrollView(c);
        sc.addView(sheet);
        LayoutParams p = new LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        p.setMargins(Ui.dp(10), Ui.dp(40), Ui.dp(10), Ui.dp(10));
        layer.addView(sc, p);
    }

    public void toast(String s) {
        TextView t = Ui.text(getContext(), s, 15, Color.WHITE);
        t.setBackground(Ui.round(0xF02E2E32, 22));
        t.setPadding(Ui.dp(20), Ui.dp(12), Ui.dp(20), Ui.dp(12));
        t.setElevation(Ui.dp(10));
        LayoutParams p = new LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        p.setMargins(Ui.dp(24), 0, Ui.dp(24), Ui.dp(48));
        addView(t, p);
        t.setAlpha(0);
        t.animate().alpha(1).setDuration(150).start();
        t.postDelayed(() -> removeView(t), 3200);
    }

    private boolean opening;

    /** Can the app use this? If Android refused it, says so and opens the phone settings. */
    public boolean permission(String name, String what) {
        if (getContext().checkSelfPermission(name) == android.content.pm.PackageManager.PERMISSION_GRANTED) return true;
        if (!platform.askAgain(name)) refused(what);
        return false;
    }

    public void refused(String what) {
        if (opening || lock != null || boot != null) return;
        opening = true;
        toast(T.t("Permissão recusada: %s. Abrindo as configurações do celular…", what));
        postDelayed(() -> {
            opening = false;
            Context c = getContext();
            c.startActivity(new android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    android.net.Uri.parse("package:" + c.getPackageName())));
        }, 2200);
    }

    public void showKeyboard(View v) {
        v.postDelayed(() -> {
            v.requestFocus();
            InputMethodManager m = (InputMethodManager) getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
            m.showSoftInput(v, 0);
        }, 120);
    }

    public void hideKeyboard() {
        InputMethodManager m = (InputMethodManager) getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
        m.hideSoftInputFromWindow(getWindowToken(), 0);
    }

    // ---------------- administracao ----------------

    /** Executa como administrador; pede a senha se a ultima confirmacao expirou. */
    public void admin(String why, Session.Callback cb, String... argv) { admin(why, false, "", cb, argv); }

    /** always: pede a senha mesmo que ela tenha sido confirmada ha pouco. input: entrada do comando. */
    public void admin(String why, boolean always, String input, Session.Callback cb, String... argv) {
        if (!administrator) {
            dialog(T.t("Só para administradores"), T.t("Entre com uma conta administradora para fazer isso."), null).button(T.t("Fechar"), Ui.FLAT, null);
            cb.done(Session.DENIED);
            return;
        }
        Session.call(ok -> {
            if (ok.ok() && !always) {
                runAdmin("", input, cb, argv);
                return;
            }
            ask(T.t("Confirme sua senha"), why, T.t("Senha"), null, true, T.t("Confirmar"), p -> runAdmin(p, input, r -> {
                if (r.status == Session.EACCES) toast(T.t("Senha incorreta"));
                cb.done(r);
            }, argv), () -> cb.done(Session.DENIED));
        }, "adminok");
    }

    private void runAdmin(String pass, String input, Session.Callback cb, String[] argv) {
        Object[] a = new Object[argv.length + 3];
        a[0] = "admin";
        a[1] = pass;
        a[2] = input;
        System.arraycopy(argv, 0, a, 3, argv.length);
        Session.call(cb, a);
    }

    public void setPrivacy(String key, boolean on, Runnable after) {
        admin(T.t("Para mudar os interruptores de privacidade."), r -> {
            if (!r.ok() && r.status != Session.EACCES) toast(r.error());
            refreshStatus();
            if (active != null && (key.equals("camera") || key.equals("microphone"))) {  // vale na hora
                active.paused();
                active.resumed();
            }
            after.run();
        }, "privacy", key, on ? "on" : "off");
    }

    public void confirmPower() {
        dialog(T.t("Desligar o Shield OS?"), T.t("O cofre será trancado."), null)
                .button(T.t("Desligar"), Ui.DESTRUCTIVE, () -> platform.power(1))
                .button(T.t("Reiniciar"), Ui.FLAT, () -> platform.power(2))
                .button(T.t("Cancelar"), Ui.FLAT, null);
    }

    public void confirmReset() {
        if (resetAsked) return;
        dialog(T.t("Apagar tudo?"), T.t("Contas, arquivos, cofre e programas do Shield OS serão perdidos para sempre."), null)
                .button(T.t("Apagar tudo"), Ui.DESTRUCTIVE, () -> {
                    if (!loggedIn) reset();  // o sistema nem iniciou: nao ha senha para conferir
                    else admin(T.t("Para apagar tudo."), true, "", r -> {
                        if (r.ok()) reset();
                    }, "true");
                })
                .button(T.t("Cancelar"), Ui.FLAT, null);
    }

    private void reset() {
        resetAsked = true;
        platform.factoryReset();
    }

    // ---------------- configuracoes rapidas ----------------

    static final String[][] PRIVACY = /* traduzir */ {{"location", "Localização"}, {"camera", "Câmera"}, {"microphone", "Microfone"}, {"sensors", "Sensores"}, {"net", "Rede"}, {"vibrator", "Vibração"}};
    static final int[] PRIVACY_ICONS = {R.drawable.ic_location, R.drawable.ic_camera, R.drawable.ic_mic, R.drawable.ic_sensors, R.drawable.ic_net, R.drawable.ic_vibrator};

    private void quickSettings() {
        Session.call(r -> {
            if (lock != null || !overlays.isEmpty()) return;
            Context c = getContext();
            FrameLayout layer = overlay(0x40000000);
            Ui.Clamp card = new Ui.Clamp(c, 380);
            card.setBackground(Ui.round(0xFF36363A, 26));
            card.setElevation(Ui.dp(12));
            card.setClickable(true);
            card.setPadding(Ui.dp(16), Ui.dp(14), Ui.dp(16), Ui.dp(16));
            LinearLayout top = new LinearLayout(c);
            top.setGravity(Gravity.CENTER_VERTICAL);
            TextView who = Ui.bold(Ui.text(c, user + (battery.length() > 0 ? "  ·  " + battery.getText() : ""), 15, Color.WHITE));
            top.addView(who, new LinearLayout.LayoutParams(0, -2, 1));
            top.addView(Ui.iconButton(c, R.drawable.ic_settings, T.t("Abrir configurações"), Color.WHITE, v -> {
                dismiss(layer);
                launch("settings", null);
            }));
            top.addView(Ui.iconButton(c, R.drawable.ic_lock, T.t("Bloquear"), Color.WHITE, v -> lock()));
            top.addView(Ui.iconButton(c, R.drawable.ic_power, T.t("Desligar"), Color.WHITE, v -> {
                dismiss(layer);
                confirmPower();
            }));
            card.addView(top, Ui.wide(0));
            LinearLayout line = null;
            for (int i = 0; i <= PRIVACY.length; i++) {
                if (i % 2 == 0) {
                    line = new LinearLayout(c);
                    card.addView(line, Ui.wide(10));
                }
                View tile;
                if (i < PRIVACY.length) {
                    String key = PRIVACY[i][0];
                    boolean on = r.text().contains(key + "=on");
                    tile = quickTile(c, PRIVACY_ICONS[i], T.t(PRIVACY[i][1]), on, () -> {
                        dismiss(layer);
                        setPrivacy(key, !on, () -> {});
                    });
                } else {
                    tile = quickTile(c, R.drawable.ic_moon, T.t("Tema escuro"), Theme.dark, () -> {
                        dismiss(layer);
                        Theme.dark = !Theme.dark;
                        restyle();
                    });
                }
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, Ui.dp(56), 1);
                p.setMarginStart(i % 2 == 0 ? 0 : Ui.dp(5));
                p.setMarginEnd(i % 2 == 0 ? Ui.dp(5) : 0);
                line.addView(tile, p);
            }
            LinearLayout.LayoutParams gap = new LinearLayout.LayoutParams(0, 1, 1);
            gap.setMarginStart(Ui.dp(5));
            line.addView(new View(c), gap);
            ScrollView sc = new ScrollView(c);
            sc.addView(card);
            LayoutParams p = new LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
            p.setMargins(Ui.dp(10), barHeight + Ui.dp(4), Ui.dp(10), Ui.dp(10));
            layer.addView(sc, p);
            sc.setTranslationY(-Ui.dp(24));
            sc.animate().translationY(0).setDuration(160).start();
        }, "read", "/sys/kernel/privacy");
    }

    private View quickTile(Context c, int icon, String name, boolean on, Runnable tap) {
        LinearLayout l = new LinearLayout(c);
        l.setGravity(Gravity.CENTER_VERTICAL);
        l.setPadding(Ui.dp(16), 0, Ui.dp(10), 0);
        l.setBackground(Ui.press(Ui.round(on ? Theme.accent : 0x1FFFFFFF, 28), 28, Color.WHITE));
        l.addView(Ui.icon(c, icon, Color.WHITE, 20));
        TextView t = Ui.bold(Ui.text(c, name, 14, Color.WHITE));
        t.setPadding(Ui.dp(10), 0, 0, 0);
        t.setSingleLine(true);
        l.addView(t);
        l.setContentDescription(name + (on ? T.t(": ligado") : T.t(": desligado")));
        l.setOnClickListener(v -> tap.run());
        return l;
    }
}

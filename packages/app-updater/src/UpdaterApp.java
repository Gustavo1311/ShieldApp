package com.shield.app.ui.apps;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.text.Editable;
import android.text.TextWatcher;
import android.text.format.DateUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.shield.app.R;
import com.shield.app.ShieldNative;
import com.shield.app.ui.Session;
import com.shield.app.ui.Shell;
import com.shield.app.ui.ShellApp;
import com.shield.app.ui.T;
import com.shield.app.ui.Theme;
import com.shield.app.ui.Ui;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Scanner;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Updates the list of the repository, the packages and Shield App. Only uses the internet when asked. */
public final class UpdaterApp extends ShellApp {
    /** Fields of each package. State: new, blocked (needs a newer Shield App), installed or available. */
    private static final int NAME = 0, TITLE = 1, DESC = 2, VERSION = 3, HAVE = 4, STATE = 5;

    private Page page, store;
    private List<String[]> list = new ArrayList<>();
    private String term = "";
    private boolean busy;

    public UpdaterApp(Shell s) { super(s); }

    @Override
    protected boolean splits() { return false; }

    @Override
    public void start() {
        store = null;
        push(page = page(T.t("Atualizações")));
        load();
    }

    @Override
    public void resumed() { load(); }

    private static String label(String[] x) { return x[TITLE].isEmpty() ? x[NAME] : x[TITLE]; }

    private void load() {
        Session.call(r -> {
            if (busy) return;
            list = r.rows(6);
            show();
            if (store != null) results();
        }, "repo");
    }

    private void show() {
        // the first record describes the list: its build, the build of this system and when it was downloaded
        String[] head = list.isEmpty() ? null : list.remove(0);
        boolean known = head != null && !head[NAME].isEmpty();
        Ui.Group repo = new Ui.Group(c, null, null).add(Ui.row(c, R.drawable.ic_net, T.t("Repositório"), known
                ? T.t("Lista baixada: %s", DateUtils.getRelativeTimeSpanString(Long.parseLong(head[DESC]) * 1000, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS))
                : T.t("A lista ainda não foi baixada"), null, null));
        View check = Ui.button(c, T.t("Procurar atualizações"), Ui.SUGGESTED, v -> work(T.t("Baixando a lista…"), new ArrayList<>(), "update"));
        Ui.Group app = null, news = null, wait = null;
        if (known && Integer.parseInt(head[NAME]) > Integer.parseInt(head[TITLE]))
            app = new Ui.Group(c, "Shield App", T.t("O Android instala o arquivo baixado por cima deste. Seus dados continuam."))
                    .add(Ui.nextRow(c, R.drawable.ic_download, T.t("Versão nova: build-%s", head[NAME]), T.t("Abrir a página de download"), v -> site()));
        List<String[]> ready = new ArrayList<>();
        for (String[] x : list) {
            if (x[STATE].equals("new")) {
                if (news == null) news = new Ui.Group(c, T.t("Aplicativos e programas"), T.t("Toque em um para atualizar só ele."));
                ready.add(x);
                news.add(Ui.nextRow(c, R.drawable.ic_package, label(x), x[HAVE] + " → " + x[VERSION], v -> upgrade(one(x))));
            } else if (x[STATE].equals("blocked")) {
                if (wait == null) wait = new Ui.Group(c, T.t("Esperando o Shield App novo"), T.t("Instale a versão nova do Shield App para atualizar estes."));
                wait.add(Ui.row(c, R.drawable.ic_package, label(x), x[HAVE] + " → " + x[VERSION], null, null));
            }
        }
        View all = ready.isEmpty() ? null : Ui.button(c, T.t("Atualizar tudo"), Ui.SUGGESTED, v -> upgrade(ready));
        View fine = known && app == null && news == null && wait == null ? Ui.status(c, R.drawable.ic_check, T.t("Tudo está atualizado"), "") : null;
        Ui.Group more = new Ui.Group(c, null, null).add(Ui.nextRow(c, R.drawable.ic_search, T.t("Instalar do repositório"), T.t("Pesquisar outros programas"), v -> store()));
        page.body(Ui.page(c, fine, repo, check, app, news, all, wait, more));
    }

    private static List<String[]> one(String[] x) {
        List<String[]> l = new ArrayList<>();
        l.add(x);
        return l;
    }

    private void site() {
        try (InputStream in = c.getAssets().open("rootfs.info"); Scanner s = new Scanner(in, "UTF-8").useDelimiter("\\A")) {
            Matcher m = Pattern.compile("githubusercontent\\.com/([^/]+/[^/]+)/").matcher(s.next());
            if (m.find()) c.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/" + m.group(1) + "/releases/latest")));
        } catch (java.io.IOException | ActivityNotFoundException e) {
            shell.toast(T.t("Nenhum navegador encontrado"));
        }
    }

    // ---------------- work ----------------

    private void upgrade(List<String[]> what) { work(null, what, "upgrade"); }

    /** Runs "spi action" once, or once for each package, showing the progress. */
    private void work(String title, List<String[]> what, String action) {
        if (busy) return;
        busy = true;
        Page p = page(T.t("Atualizações"));
        p.onBack = () -> busy;
        FrameLayout top = new FrameLayout(c);
        Ui.Level bar = new Ui.Level(c, 0);
        bar.alert = false;
        TextView text = Ui.text(c, "", 15, Theme.dim());
        text.setGravity(Gravity.CENTER);
        p.body(Ui.page(c, top, bar, text));
        push(p);
        bar.post(new Runnable() {
            @Override
            public void run() {
                if (!busy) return;
                int now = ShieldNative.installProgress(), left = now >> 8;
                bar.set(now < 0 ? 0 : (now & 255) / 100f);
                text.setText(now < 0 ? "" : (now & 255) + "%" + (left == 0 ? "" : "  ·  " + (left < 60 ? T.t("restante: %s s", left) : T.t("restante: %s min", (left + 59) / 60))));
                bar.postDelayed(this, 50);
            }
        });
        step(p, top, title, what, action, 0);
    }

    private void step(Page p, FrameLayout top, String title, List<String[]> what, String action, int i) {
        String[] x = what.isEmpty() ? null : what.get(i);
        top.removeAllViews();
        top.addView(Ui.status(c, R.drawable.ic_download, x == null ? title : action.equals("install") ? T.t("Instalando %s…", label(x)) : T.t("Atualizando %s…", label(x)),
                what.size() > 1 ? T.t("%s de %s", i + 1, what.size()) : ""));
        Session.Callback done = r -> {
            if (r.ok() && i + 1 < what.size()) {
                step(p, top, title, what, action, i + 1);
                return;
            }
            busy = false;
            shell.refreshApps(() -> {
                if (r.ok() || r.status == Session.EACCES) {
                    pop();
                    if (r.ok() && x != null) shell.toast(action.equals("install") ? T.t("%s foi instalado", label(x)) : T.t("Atualização concluída"));
                } else {
                    p.body(Ui.page(c, Ui.status(c, R.drawable.ic_close, T.t("Não foi possível concluir"), r.error()), Ui.button(c, T.t("Fechar"), Ui.FLAT, v -> pop())));
                }
                load();
            });
        };
        if (x == null) shell.spi(T.t("Para atualizar a lista."), done, action);
        else shell.spi(T.t("Para instalar o programa."), done, action, x[NAME]);
    }

    // ---------------- repository ----------------

    private LinearLayout found;

    private void store() {
        store = page(T.t("Repositório"));
        store.onBack = () -> {  // goes back normally
            store = null;
            return false;
        };
        EditText box = Ui.entry(c, T.t("Pesquisar"), false);
        box.setText(term);
        box.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int n) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int n) {}

            @Override
            public void afterTextChanged(Editable s) {
                term = s.toString();
                results();
            }
        });
        found = Ui.column(c);
        push(store.body(Ui.page(c, box, found)));
        results();
    }

    private void results() {
        found.removeAllViews();
        Ui.Group g = new Ui.Group(c, null, null);
        int n = 0;
        for (String[] x : list) {
            if (!(x[NAME] + " " + x[TITLE] + " " + x[DESC]).toLowerCase().contains(term.trim().toLowerCase())) continue;
            boolean have = !x[HAVE].isEmpty();
            g.add(have ? Ui.row(c, R.drawable.ic_package, label(x), x[DESC], Ui.icon(c, R.drawable.ic_check, Theme.accentText(), 20), null)
                    : Ui.nextRow(c, R.drawable.ic_package, label(x), x[DESC], v -> install(x)));
            n++;
        }
        found.addView(n > 0 ? g : Ui.status(c, R.drawable.ic_search, T.t("Nenhum programa"), list.isEmpty() ? T.t("Toque em Procurar atualizações para baixar a lista.") : ""), Ui.wide(0));
    }

    private void install(String[] x) {
        shell.hideKeyboard();
        shell.dialog(label(x), x[DESC] + "\n" + T.t("Versão %s", x[VERSION]), null)
                .button(T.t("Instalar"), Ui.SUGGESTED, () -> work(null, one(x), "install"))
                .button(T.t("Cancelar"), Ui.FLAT, null);
    }
}

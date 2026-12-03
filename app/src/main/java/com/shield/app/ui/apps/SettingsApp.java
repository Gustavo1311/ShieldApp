package com.shield.app.ui.apps;

import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;

import com.shield.app.R;
import com.shield.app.hal.Hal;
import com.shield.app.ui.Session;
import com.shield.app.ui.Shell;
import com.shield.app.ui.ShellApp;
import com.shield.app.ui.T;
import com.shield.app.ui.Theme;
import com.shield.app.ui.Ui;

public final class SettingsApp extends ShellApp {
    private String section;

    public SettingsApp(Shell s) { super(s); }

    @Override
    public void start() {
        push(page(T.t("Configurações")).body(Ui.page(c,
                new Ui.Group(c, null, null)
                        .add(Ui.nextRow(c, R.drawable.ic_palette, T.t("Aparência"), T.t("Tema, cor e papel de parede"), v -> appearance())),
                new Ui.Group(c, null, null)
                        .add(Ui.nextRow(c, R.drawable.ic_shield, T.t("Privacidade"), T.t("Localização, sensores e rede"), v -> privacy(null)))
                        .add(Ui.nextRow(c, R.drawable.ic_net, "Firewall", T.t("Sites que o sistema pode acessar"), v -> firewall(null)))
                        .add(Ui.nextRow(c, R.drawable.ic_user, T.t("Conta"), T.t("Senha e bloqueio"), v -> account())),
                new Ui.Group(c, null, null)
                        .add(Ui.nextRow(c, R.drawable.ic_language, T.t("Idioma"), T.lang().equals("en") ? "English" : "Português", v -> language()))
                        .add(Ui.nextRow(c, R.drawable.ic_info, T.t("Sobre"), T.t("Versão, aparelho e restauração"), v -> about())))));
        if ("appearance".equals(section)) appearance();
    }

    @Override
    public boolean back() {
        section = null;
        return super.back();
    }

    private void appearance() {
        section = "appearance";
        Ui.Group style = new Ui.Group(c, T.t("Estilo"), null).add(Ui.switchRow(c, R.drawable.ic_moon, T.t("Tema escuro"), null, Theme.dark, on -> {
            Theme.dark = on;
            shell.restyle();
        }));
        Ui.Group colors = new Ui.Group(c, T.t("Cor de destaque"), null);
        View grid = Ui.accents(c, shell::restyle);
        colors.add(grid);
        Ui.Group walls = new Ui.Group(c, T.t("Papel de parede"), null);
        for (int i = 0; i < Theme.WALLPAPER_NAMES.length; i++) {
            int n = i;
            walls.add(Ui.row(c, 0, T.t(Theme.WALLPAPER_NAMES[i]), null, Theme.wallpaper == i ? Ui.icon(c, R.drawable.ic_check, Theme.accentText(), 20) : null, v -> {
                Theme.wallpaper = n;
                shell.restyle();
            }));
        }
        detail(page(T.t("Aparência")).body(Ui.page(c, style, colors, walls)));
    }

    private void privacy(Page reuse) {
        section = null;
        Page p = reuse != null ? reuse : page(T.t("Privacidade"));
        if (reuse == null) detail(p);
        Session.call(r -> {
            String[][] k = {{"location", T.t("Localização"), T.t("GPS e redes próximas")}, {"sensors", T.t("Sensores"), T.t("Movimento, luz e bússola")},
                    {"net", T.t("Rede"), T.t("Acesso à internet")}, {"vibrator", T.t("Vibração"), ""}};
            int[] ic = {R.drawable.ic_location, R.drawable.ic_sensors, R.drawable.ic_net, R.drawable.ic_vibrator};
            Ui.Group g = new Ui.Group(c, T.t("Acesso ao aparelho"), T.t("Desligado aqui, nenhum programa consegue usar."));
            for (int i = 0; i < k.length; i++) {
                String key = k[i][0];
                g.add(Ui.switchRow(c, ic[i], k[i][1], k[i][2], r.text().contains(key + "=on"), on -> shell.setPrivacy(key, on, () -> privacy(p))));
            }
            p.body(Ui.page(c, g));
        }, "read", "/sys/kernel/privacy");
    }

    private void fw(Page p, String... a) {
        String[] argv = new String[a.length + 1];
        argv[0] = "fw";
        System.arraycopy(a, 0, argv, 1, a.length);
        shell.admin(T.t("Para mudar o firewall."), r -> {
            if (!r.ok() && r.status != Session.EACCES) shell.toast(r.error());
            firewall(p);
        }, argv);
    }

    private void firewall(Page reuse) {
        section = null;
        Page p = reuse != null ? reuse : page("Firewall");
        if (reuse == null) {
            p.action(R.drawable.ic_plus, T.t("Liberar site"), v -> shell.ask(T.t("Liberar site"), T.t("Exemplo: exemplo.com ou *.exemplo.com"), T.t("Endereço"), null, false, T.t("Liberar"), h -> fw(p, "allow", h)));
            detail(p);
        }
        Session.call(r -> {
            String t = "\n" + r.text();
            Ui.Group g = new Ui.Group(c, T.t("Regras gerais"), null)
                    .add(Ui.switchRow(c, 0, T.t("Bloquear por padrão"), T.t("Só os sites liberados funcionam"), !t.contains("\ndefault allow"), on -> fw(p, "default", on ? "deny" : "allow")))
                    .add(Ui.switchRow(c, 0, T.t("Somente HTTPS"), T.t("Recusa conexões sem criptografia"), !t.contains("\nhttps-only no"), on -> fw(p, "https-only", on ? "on" : "off")));
            Ui.Group hosts = new Ui.Group(c, T.t("Sites"), null);
            int n = 0;
            for (String l : t.split("\n")) {
                String[] w = l.trim().split("\\s+");
                if (w.length < 2 || !(w[0].equals("allow") || w[0].equals("deny"))) continue;
                n++;
                hosts.add(Ui.row(c, 0, w[1], w[0].equals("allow") ? T.t("Liberado") : T.t("Bloqueado"),
                        Ui.iconButton(c, R.drawable.ic_trash, T.t("Remover %s", w[1]), Theme.dim(), v -> fw(p, "remove", w[1])), null));
            }
            if (n == 0) hosts.add(Ui.row(c, 0, T.t("Nenhum site na lista"), T.t("Use + para liberar um."), null, null));
            p.body(Ui.page(c, g, hosts));
        }, "read", "/etc/firewall.rules");
    }

    private void account() {
        section = null;
        EditText a = Ui.entry(c, T.t("Senha atual"), true), b = Ui.entry(c, T.t("Nova senha"), true), d = Ui.entry(c, T.t("Repita a nova senha"), true);
        LinearLayout form = Ui.column(c);
        form.addView(Ui.bold(Ui.text(c, T.t("Trocar senha"), 15, Theme.fg())), Ui.wide(0));
        form.addView(a, Ui.wide(10));
        form.addView(b, Ui.wide(10));
        form.addView(d, Ui.wide(10));
        form.addView(Ui.button(c, T.t("Trocar senha"), Ui.SUGGESTED, v -> {
            String n = b.getText().toString();
            if (n.length() < 6) {
                shell.toast(T.t("Use pelo menos 6 caracteres"));
                return;
            }
            if (!n.equals(d.getText().toString())) {
                shell.toast(T.t("As senhas não conferem"));
                return;
            }
            shell.hideKeyboard();
            Session.call(r -> {
                shell.toast(r.ok() ? T.t("Senha trocada") : r.error());
                for (EditText e : new EditText[] {a, b, d}) e.setText("");
            }, "run", a.getText() + "\n" + n + "\n" + n + "\n", "passwd");
        }), Ui.wide(12));
        detail(page(T.t("Conta")).body(Ui.page(c,
                new Ui.Group(c, null, null).add(Ui.row(c, R.drawable.ic_user, shell.user(), T.t("Administra este sistema"), null, null))
                        .add(Ui.nextRow(c, R.drawable.ic_lock, T.t("Bloquear agora"), null, v -> shell.lock())),
                form)));
    }

    private void language() {
        section = null;
        Ui.Group g = new Ui.Group(c, null, T.t("Vale para a interface, o Terminal e os manuais."));
        for (String[] l : new String[][] {{"pt", "Português"}, {"en", "English"}})
            g.add(Ui.row(c, 0, l[1], null, T.lang().equals(l[0]) ? Ui.icon(c, R.drawable.ic_check, Theme.accentText(), 20) : null, v ->
                    shell.admin(T.t("Para mudar o idioma do sistema."), r -> {
                        if (!r.ok()) {
                            if (r.status != Session.EACCES) shell.toast(r.error());
                            return;
                        }
                        T.set(l[0]);
                        shell.restyle();
                    }, "locale", l[0])));
        detail(page(T.t("Idioma")).body(Ui.page(c, g)));
    }

    private void about() {
        section = null;
        Page p = page(T.t("Sobre"));
        detail(p);
        Session.call(r -> {
            Ui.Group dev = new Ui.Group(c, T.t("Aparelho"), null);
            String[][] names = {{"model", T.t("Modelo")}, {"manufacturer", T.t("Fabricante")}, {"android", T.t("Android")}, {"abi", T.t("Processador")}};
            for (String l : Hal.deviceInfo().split("\n"))
                for (String[] n : names) if (l.startsWith(n[0] + "=")) dev.add(Ui.row(c, 0, n[1], l.substring(n[0].length() + 1), null, null));
            p.body(Ui.page(c, Ui.status(c, R.drawable.ic_shield, "Shield OS", r.text().trim()), dev,
                    Ui.button(c, T.t("Desligar ou reiniciar"), Ui.FLAT, v -> shell.confirmPower()),
                    Ui.button(c, T.t("Apagar tudo e reinstalar"), Ui.DESTRUCTIVE, v -> shell.confirmReset())));
        }, "read", "/sys/kernel/version");
    }
}

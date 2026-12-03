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
import com.shield.app.ui.Theme;
import com.shield.app.ui.Ui;

public final class SettingsApp extends ShellApp {
    private String section;

    public SettingsApp(Shell s) { super(s); }

    @Override
    public void start() {
        push(page("Configurações").body(Ui.page(c,
                new Ui.Group(c, null, null)
                        .add(Ui.nextRow(c, R.drawable.ic_palette, "Aparência", "Tema, cor e papel de parede", v -> appearance())),
                new Ui.Group(c, null, null)
                        .add(Ui.nextRow(c, R.drawable.ic_shield, "Privacidade", "Localização, sensores e rede", v -> privacy(null)))
                        .add(Ui.nextRow(c, R.drawable.ic_net, "Firewall", "Sites que o sistema pode acessar", v -> firewall(null)))
                        .add(Ui.nextRow(c, R.drawable.ic_user, "Conta", "Senha e bloqueio", v -> account())),
                new Ui.Group(c, null, null)
                        .add(Ui.nextRow(c, R.drawable.ic_info, "Sobre", "Versão, aparelho e restauração", v -> about())))));
        if ("appearance".equals(section)) appearance();
    }

    @Override
    public boolean back() {
        section = null;
        return super.back();
    }

    private void appearance() {
        section = "appearance";
        Ui.Group style = new Ui.Group(c, "Estilo", null).add(Ui.switchRow(c, R.drawable.ic_moon, "Tema escuro", null, Theme.dark, on -> {
            Theme.dark = on;
            shell.restyle();
        }));
        Ui.Group colors = new Ui.Group(c, "Cor de destaque", null);
        LinearLayout grid = Ui.column(c);
        grid.setPadding(Theme.dp(8), Theme.dp(8), Theme.dp(8), Theme.dp(8));
        LinearLayout line = null;
        for (int i = 0; i < Theme.ACCENTS.length; i++) {
            if (i % 5 == 0) {
                line = new LinearLayout(c);
                grid.addView(line, Ui.wide(0));
            }
            int col = Theme.ACCENTS[i];
            LinearLayout cell = new LinearLayout(c);
            cell.setGravity(Gravity.CENTER);
            LinearLayout dot = new LinearLayout(c);
            dot.setGravity(Gravity.CENTER);
            dot.setBackground(Ui.round(col, 20));
            if (col == Theme.accent) dot.addView(Ui.icon(c, R.drawable.ic_check, 0xFFFFFFFF, 20));
            cell.addView(dot, new LinearLayout.LayoutParams(Theme.dp(36), Theme.dp(36)));
            cell.setContentDescription("Cor " + Theme.ACCENT_NAMES[i]);
            cell.setOnClickListener(v -> {
                Theme.accent = col;
                shell.restyle();
            });
            line.addView(cell, new LinearLayout.LayoutParams(0, Theme.dp(52), 1));
        }
        if (line != null && Theme.ACCENTS.length % 5 != 0) line.addView(new View(c), new LinearLayout.LayoutParams(0, 1, 5 - Theme.ACCENTS.length % 5));
        colors.add(grid);
        Ui.Group walls = new Ui.Group(c, "Papel de parede", null);
        for (int i = 0; i < Theme.WALLPAPER_NAMES.length; i++) {
            int n = i;
            walls.add(Ui.row(c, 0, Theme.WALLPAPER_NAMES[i], null, Theme.wallpaper == i ? Ui.icon(c, R.drawable.ic_check, Theme.accentText(), 20) : null, v -> {
                Theme.wallpaper = n;
                shell.restyle();
            }));
        }
        detail(page("Aparência").body(Ui.page(c, style, colors, walls)));
    }

    private void privacy(Page reuse) {
        section = null;
        Page p = reuse != null ? reuse : page("Privacidade");
        if (reuse == null) detail(p);
        Session.call(r -> {
            String[][] k = {{"location", "Localização", "GPS e redes próximas"}, {"sensors", "Sensores", "Movimento, luz e bússola"},
                    {"net", "Rede", "Acesso à internet"}, {"vibrator", "Vibração", ""}};
            int[] ic = {R.drawable.ic_location, R.drawable.ic_sensors, R.drawable.ic_net, R.drawable.ic_vibrator};
            Ui.Group g = new Ui.Group(c, "Acesso ao aparelho", "Desligado aqui, nenhum programa consegue usar.");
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
        shell.admin("Para mudar o firewall.", r -> {
            if (!r.ok() && r.status != Session.EACCES) shell.toast(r.error());
            firewall(p);
        }, argv);
    }

    private void firewall(Page reuse) {
        section = null;
        Page p = reuse != null ? reuse : page("Firewall");
        if (reuse == null) {
            p.action(R.drawable.ic_plus, "Liberar site", v -> shell.ask("Liberar site", "Exemplo: exemplo.com ou *.exemplo.com", "Endereço", null, false, "Liberar", h -> fw(p, "allow", h)));
            detail(p);
        }
        Session.call(r -> {
            String t = "\n" + r.text();
            Ui.Group g = new Ui.Group(c, "Regras gerais", null)
                    .add(Ui.switchRow(c, 0, "Bloquear por padrão", "Só os sites liberados funcionam", !t.contains("\ndefault allow"), on -> fw(p, "default", on ? "deny" : "allow")))
                    .add(Ui.switchRow(c, 0, "Somente HTTPS", "Recusa conexões sem criptografia", !t.contains("\nhttps-only no"), on -> fw(p, "https-only", on ? "on" : "off")));
            Ui.Group hosts = new Ui.Group(c, "Sites", null);
            int n = 0;
            for (String l : t.split("\n")) {
                String[] w = l.trim().split("\\s+");
                if (w.length < 2 || !(w[0].equals("allow") || w[0].equals("deny"))) continue;
                n++;
                hosts.add(Ui.row(c, 0, w[1], w[0].equals("allow") ? "Liberado" : "Bloqueado",
                        Ui.iconButton(c, R.drawable.ic_trash, "Remover " + w[1], Theme.dim(), v -> fw(p, "remove", w[1])), null));
            }
            if (n == 0) hosts.add(Ui.row(c, 0, "Nenhum site na lista", "Use + para liberar um.", null, null));
            p.body(Ui.page(c, g, hosts));
        }, "read", "/etc/firewall.rules");
    }

    private void account() {
        section = null;
        EditText a = Ui.entry(c, "Senha atual", true), b = Ui.entry(c, "Nova senha", true), d = Ui.entry(c, "Repita a nova senha", true);
        LinearLayout form = Ui.column(c);
        form.addView(Ui.bold(Ui.text(c, "Trocar senha", 15, Theme.fg())), Ui.wide(0));
        form.addView(a, Ui.wide(10));
        form.addView(b, Ui.wide(10));
        form.addView(d, Ui.wide(10));
        form.addView(Ui.button(c, "Trocar senha", Ui.SUGGESTED, v -> {
            String n = b.getText().toString();
            if (n.length() < 6) {
                shell.toast("Use pelo menos 6 caracteres");
                return;
            }
            if (!n.equals(d.getText().toString())) {
                shell.toast("As senhas não conferem");
                return;
            }
            shell.hideKeyboard();
            Session.call(r -> {
                shell.toast(r.ok() ? "Senha trocada" : r.error());
                for (EditText e : new EditText[] {a, b, d}) e.setText("");
            }, "run", a.getText() + "\n" + n + "\n" + n + "\n", "passwd");
        }), Ui.wide(12));
        detail(page("Conta").body(Ui.page(c,
                new Ui.Group(c, null, null).add(Ui.row(c, R.drawable.ic_user, shell.user(), "Administra este sistema", null, null))
                        .add(Ui.nextRow(c, R.drawable.ic_lock, "Bloquear agora", null, v -> shell.lock())),
                form)));
    }

    private void about() {
        section = null;
        Page p = page("Sobre");
        detail(p);
        Session.call(r -> {
            Ui.Group dev = new Ui.Group(c, "Aparelho", null);
            String[][] names = {{"model", "Modelo"}, {"manufacturer", "Fabricante"}, {"android", "Android"}, {"abi", "Processador"}};
            for (String l : Hal.deviceInfo().split("\n"))
                for (String[] n : names) if (l.startsWith(n[0] + "=")) dev.add(Ui.row(c, 0, n[1], l.substring(n[0].length() + 1), null, null));
            p.body(Ui.page(c, Ui.status(c, R.drawable.ic_shield, "Shield OS", r.text().trim()), dev,
                    Ui.button(c, "Desligar ou reiniciar", Ui.FLAT, v -> shell.confirmPower()),
                    Ui.button(c, "Apagar tudo e reinstalar", Ui.DESTRUCTIVE, v -> shell.confirmReset())));
        }, "read", "/sys/kernel/version");
    }
}

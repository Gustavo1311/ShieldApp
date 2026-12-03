package com.shield.app.ui.apps;

import com.shield.app.R;
import com.shield.app.ui.Session;
import com.shield.app.ui.Shell;
import com.shield.app.ui.ShellApp;
import com.shield.app.ui.Theme;
import com.shield.app.ui.Ui;

import java.util.Arrays;

/** Loja local: instala, remove e controla permissoes de pacotes .spi. */
public final class SoftwareApp extends ShellApp {
    private static final String[][] PERMS = {{"net", "Rede"}, {"location", "Localização"}, {"sensors", "Sensores"}, {"vibrator", "Vibração"}};
    private Page root;

    public SoftwareApp(Shell s) { super(s); }

    @Override
    public void start() {
        root = page("Programas");
        root.action(R.drawable.ic_plus, "Instalar de um arquivo", v -> shell.platform.pickFile((n, data) -> {
            String p = "/tmp/" + n.replaceAll("[^A-Za-z0-9._-]", "_");
            Session.call(r -> {
                if (r.ok()) install(p);
                else shell.toast(r.error());
            }, "write", p, data);
        }));
        push(root);
        refresh(null);
    }

    @Override
    public void open(Object arg) {
        String p = (String) arg;
        shell.dialog("Instalar este pacote?", p.substring(p.lastIndexOf('/') + 1), null)
                .button("Instalar", Ui.SUGGESTED, () -> install(p)).button("Cancelar", Ui.FLAT, null);
    }

    private static String label(String[] x) { return x[5].isEmpty() ? x[0] : x[5]; }

    private void refresh(String reopen) {
        Session.call(r -> {
            Ui.Group in = new Ui.Group(c, "Instalados", null), av = new Ui.Group(c, "Disponíveis", "Já vieram com o sistema");
            int a = 0, b = 0;
            for (String[] x : r.rows(8)) {
                boolean have = x[7].equals("installed");
                (have ? in : av).add(Ui.nextRow(c, R.drawable.ic_package, label(x), x[2], v -> details(x)));
                if (have) a++;
                else b++;
                if (x[0].equals(reopen)) details(x);
            }
            if (a + b == 0) root.body(Ui.status(c, R.drawable.ic_package, "Nenhum programa", "Use + para instalar um arquivo .spi."));
            else root.body(Ui.page(c, a > 0 ? in : null, b > 0 ? av : null));
        }, "packages");
    }

    private void act(String why, String done, String reopen, String... argv) {
        shell.admin(why, r -> {
            if (r.ok()) shell.toast(done);
            else if (r.status != Session.EACCES) shell.dialog("Não foi possível concluir", r.error(), null).button("Fechar", Ui.FLAT, null);
            shell.refreshApps();
            refresh(reopen);
        }, argv);
    }

    private void install(String file) { act("Para instalar o programa.", "Programa instalado", null, "spi", "install", file); }

    private void details(String[] x) {
        boolean have = x[7].equals("installed");
        Page p = page(label(x));
        Ui.Group info = new Ui.Group(c, null, null)
                .add(Ui.row(c, R.drawable.ic_info, x[2], "Versão " + x[1] + (x[3].isEmpty() ? "" : "  ·  " + x[3]), null, null));
        Ui.Group perms = null;
        if (have && !x[4].isEmpty()) {
            perms = new Ui.Group(c, "Permissões", "O programa só acessa o que você ligar aqui.");
            for (String[] q : PERMS) {
                if (!Arrays.asList(x[4].split("[, ]+")).contains(q[0])) continue;
                perms.add(Ui.switchRow(c, 0, q[1], null, Arrays.asList(x[6].split(",")).contains(q[0]),
                        on -> act("Para mudar as permissões.", on ? "Permissão concedida" : "Permissão retirada", x[0], "perms", on ? "grant" : "revoke", x[0], q[0])));
            }
        }
        android.widget.TextView b = have
                ? Ui.button(c, "Remover", Ui.DESTRUCTIVE, v -> shell.dialog("Remover " + label(x) + "?", null, null)
                        .button("Remover", Ui.DESTRUCTIVE, () -> {
                            Runnable go = () -> {
                                pop();
                                act("Para remover o programa.", "Programa removido", null, "spi", "remove", x[0]);
                            };
                            if (x[0].startsWith("app-")) shell.closeThen(x[0].substring(4), go);
                            else go.run();
                        }).button("Cancelar", Ui.FLAT, null))
                : Ui.button(c, "Instalar", Ui.SUGGESTED, v -> {
                    pop();
                    act("Para instalar o programa.", "Programa instalado", null, "spi", "install", x[0]);
                });
        detail(p.body(Ui.page(c, info, perms, b)));
    }
}

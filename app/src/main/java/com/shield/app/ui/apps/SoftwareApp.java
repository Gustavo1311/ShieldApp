package com.shield.app.ui.apps;

import com.shield.app.R;
import com.shield.app.ui.Session;
import com.shield.app.ui.Shell;
import com.shield.app.ui.ShellApp;
import com.shield.app.ui.T;
import com.shield.app.ui.Theme;
import com.shield.app.ui.Ui;

import java.util.Arrays;

/** Local store: installs, removes and controls permissions of .spi packages. */
public final class SoftwareApp extends ShellApp {
    private static final String[][] PERMS = /* translate */ {{"net", "Rede"}, {"location", "Localização"}, {"sensors", "Sensores"}, {"vibrator", "Vibração"}, {"files", "Arquivos"}, {"commands", "Comandos"}};
    private Page root;

    public SoftwareApp(Shell s) { super(s); }

    @Override
    public void start() {
        root = page(T.t("Programas"));
        root.action(R.drawable.ic_plus, T.t("Instalar de um arquivo"), v -> shell.platform.pickFile((n, data) -> {
            String p = "/tmp/" + n.replaceAll("[^A-Za-z0-9._-]", "_");
            Session.call(r -> {
                if (r.ok()) shell.launch("installer", p);
                else shell.toast(r.error());
            }, "write", p, data);
        }));
        push(root);
        refresh(null);
    }

    @Override
    public void resumed() { refresh(null); }

    private static String label(String[] x) { return x[5].isEmpty() ? x[0] : x[5]; }

    private void refresh(String reopen) {
        Session.call(r -> {
            Ui.Group in = new Ui.Group(c, T.t("Instalados"), null), av = new Ui.Group(c, T.t("Disponíveis"), T.t("Já vieram com o sistema"));
            int a = 0, b = 0;
            for (String[] x : r.rows(9)) {
                boolean have = x[7].equals("installed");
                (have ? in : av).add(Ui.nextRow(c, R.drawable.ic_package, label(x), x[2], v -> details(x)));
                if (have) a++;
                else b++;
                if (x[0].equals(reopen)) details(x);
            }
            if (a + b == 0) root.body(Ui.status(c, R.drawable.ic_package, T.t("Nenhum programa"), T.t("Use + para instalar um arquivo .spi.")));
            else root.body(Ui.page(c, a > 0 ? in : null, b > 0 ? av : null));
        }, "packages");
    }

    /** Switches of the permissions a package asked for, or null. x is a line of "packages". Also used by Settings. */
    static Ui.Group permissions(Shell shell, String[] x, Runnable after) {
        if (x[4].isEmpty()) return null;
        Ui.Group perms = new Ui.Group(shell.getContext(), T.t("Permissões"), T.t("O programa só acessa o que você ligar aqui."));
        for (String[] q : PERMS) {
            if (!Arrays.asList(x[4].split("[, ]+")).contains(q[0])) continue;
            perms.add(Ui.switchRow(shell.getContext(), 0, T.t(q[1]), null, Arrays.asList(x[6].split(",")).contains(q[0]), on -> shell.admin(T.t("Para mudar as permissões."), r -> {
                if (r.ok()) shell.toast(on ? T.t("Permissão concedida") : T.t("Permissão retirada"));
                else if (r.status != Session.EACCES) shell.dialog(T.t("Não foi possível concluir"), r.error(), null).button(T.t("Fechar"), Ui.FLAT, null);
                after.run();
            }, "perms", on ? "grant" : "revoke", x[0], q[0])));
        }
        return perms;
    }

    private void details(String[] x) {
        boolean have = x[7].equals("installed");
        Page p = page(label(x));
        Ui.Group info = new Ui.Group(c, null, null)
                .add(Ui.row(c, R.drawable.ic_info, x[2], T.t("Versão %s", x[1]) + (x[3].isEmpty() ? "" : "  ·  " + x[3]), null, null));
        Ui.Group perms = have ? permissions(shell, x, () -> {
            shell.refreshApps();
            refresh(x[0]);
        }) : null;
        android.widget.TextView b = have
                ? Ui.button(c, T.t("Remover"), Ui.DESTRUCTIVE, v -> shell.uninstall(x[0], label(x), () -> {
                    pop();
                    refresh(null);
                }))
                : Ui.button(c, T.t("Instalar"), Ui.SUGGESTED, v -> {
                    pop();
                    shell.launch("installer", x[8]);
                });
        boolean part = x[0].equals(com.shield.app.ui.Modules.SECURITY) || x[0].equals(com.shield.app.ui.Modules.TOUCH) || x[0].equals(com.shield.app.ui.Modules.UI);
        if (have && part)  // lock screen, home screen, touch: without them the system does not work
            b = Ui.button(c, T.t("Necessário para o sistema: não pode ser removido."), Ui.FLAT, null);
        detail(p.body(Ui.page(c, info, perms, b)));
    }
}

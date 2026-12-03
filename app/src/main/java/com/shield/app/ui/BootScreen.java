package com.shield.app.ui;

import android.content.Context;
import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.shield.app.R;

/** Inicio do sistema: download, boot, erros e criacao da primeira conta. */
final class BootScreen extends ScrollView {
    private final Shell shell;
    private final Ui.Clamp col;

    BootScreen(Shell s) {
        super(s.getContext());
        shell = s;
        setFillViewport(true);
        setClickable(true);
        setBackgroundColor(Theme.window());
        FrameLayout center = new FrameLayout(getContext());
        col = new Ui.Clamp(getContext(), 400);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        col.setPadding(Ui.dp(28), Ui.dp(28), Ui.dp(28), Ui.dp(28));
        center.addView(col, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));
        addView(center, new LayoutParams(-1, -1));
    }

    private void head(String title, String body) {
        Context c = getContext();
        col.removeAllViews();
        View logo = new View(c);
        logo.setBackground(new AppIcon(c, R.drawable.ic_shield, Theme.accent));
        col.addView(logo, new LinearLayout.LayoutParams(Ui.dp(96), Ui.dp(96)));
        TextView t = Ui.bold(Ui.text(c, title, 26, Theme.fg()));
        t.setGravity(Gravity.CENTER);
        col.addView(t, Ui.wide(20));
        TextView b = Ui.text(c, body, 16, Theme.dim());
        b.setGravity(Gravity.CENTER);
        col.addView(b, Ui.wide(8));
    }

    void progress(String text, int pct) {
        head("Shield OS", text);
        Ui.Level l = new Ui.Level(getContext(), pct / 100f);
        if (pct >= 0) col.addView(l, Ui.wide(28));
    }

    void error(String text, Runnable retry) {
        head("Não foi possível iniciar", text);
        col.addView(Ui.button(getContext(), "Tentar de novo", Ui.SUGGESTED, v -> retry.run()), Ui.wide(28));
        col.addView(Ui.button(getContext(), "Apagar tudo e reinstalar", Ui.DESTRUCTIVE, v -> shell.confirmReset()), Ui.wide(10));
    }

    void setup() {
        Context c = getContext();
        head("Crie sua conta", "Ela administra o sistema. A senha protege a tela de bloqueio e as ações importantes.");
        EditText name = Ui.entry(c, "Nome de usuário", false), p1 = Ui.entry(c, "Senha (mínimo 6 caracteres)", true), p2 = Ui.entry(c, "Repita a senha", true);
        TextView msg = Ui.text(c, "", 14, Theme.danger());
        col.addView(name, Ui.wide(24));
        col.addView(p1, Ui.wide(10));
        col.addView(p2, Ui.wide(10));
        col.addView(msg, Ui.wide(8));
        TextView[] b = new TextView[1];
        b[0] = Ui.button(c, "Criar conta", Ui.SUGGESTED, v -> {
            String n = name.getText().toString().trim(), p = p1.getText().toString();
            if (!n.matches("[a-z_][a-z0-9_-]{0,30}")) {
                msg.setText("Use letras minúsculas sem acento, números, _ ou -, começando por letra.");
                return;
            }
            if (p.length() < 6 || !p.equals(p2.getText().toString())) {
                msg.setText(p.length() < 6 ? "A senha precisa de pelo menos 6 caracteres." : "As senhas não conferem.");
                return;
            }
            b[0].setEnabled(false);
            msg.setText("");
            Session.call(r -> {
                if (!r.ok()) {
                    b[0].setEnabled(true);
                    msg.setText(r.error());
                    return;
                }
                Session.call(q -> {
                    shell.hideKeyboard();
                    if (q.ok()) shell.unlocked(n);
                    else shell.showLock(n);
                }, "login", n, p);
            }, "setup", n, p);
        });
        col.addView(b[0], Ui.wide(8));
    }
}

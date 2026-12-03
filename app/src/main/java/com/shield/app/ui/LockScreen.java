package com.shield.app.ui;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Tela de bloqueio: relogio; deslizar ou tocar revela a senha. */
final class LockScreen extends FrameLayout {
    private final Shell shell;
    private final TextView time, date, message;
    private final View clock;
    private final Ui.Clamp auth;
    private final EditText pass;
    private final TextView enter;
    private final String user;
    private float downY;

    LockScreen(Shell s, String user) {
        super(s.getContext());
        shell = s;
        this.user = user;
        Context c = getContext();
        setClickable(true);
        setFocusableInTouchMode(true);
        setBackgroundColor(0x66000000);
        setContentDescription("Tela de bloqueio");

        android.widget.LinearLayout col = Ui.column(c);
        col.setGravity(Gravity.CENTER);
        time = Ui.text(c, "", 76, Color.WHITE);
        time.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        time.setGravity(Gravity.CENTER);
        date = Ui.text(c, "", 18, Color.WHITE);
        date.setGravity(Gravity.CENTER);
        TextView hint = Ui.text(c, "Deslize para cima para desbloquear", 14, 0xCCFFFFFF);
        hint.setGravity(Gravity.CENTER);
        col.addView(time, Ui.wide(0));
        col.addView(date, Ui.wide(0));
        col.addView(hint, Ui.wide(48));
        clock = col;
        addView(col, new LayoutParams(-1, -1));

        auth = new Ui.Clamp(c, 340);
        auth.setGravity(Gravity.CENTER_HORIZONTAL);
        auth.setPadding(Ui.dp(24), 0, Ui.dp(24), 0);
        TextView avatar = Ui.bold(Ui.text(c, user.substring(0, 1).toUpperCase(), 40, Color.WHITE));
        avatar.setGravity(Gravity.CENTER);
        avatar.setBackground(Ui.round(Theme.accent, 48));
        auth.addView(avatar, new android.widget.LinearLayout.LayoutParams(Ui.dp(96), Ui.dp(96)));
        TextView name = Ui.bold(Ui.text(c, user, 22, Color.WHITE));
        name.setGravity(Gravity.CENTER);
        auth.addView(name, Ui.wide(12));
        pass = Ui.entry(c, "Senha", true);
        pass.setTextColor(Color.WHITE);
        pass.setHintTextColor(0xCCFFFFFF);
        pass.setBackground(Ui.round(0x40FFFFFF, 12));
        pass.setOnEditorActionListener((v, i, e) -> {
            submit();
            return true;
        });
        auth.addView(pass, Ui.wide(20));
        message = Ui.text(c, "", 14, Color.WHITE);
        message.setGravity(Gravity.CENTER);
        auth.addView(message, Ui.wide(8));
        enter = Ui.button(c, "Entrar", Ui.SUGGESTED, v -> submit());
        auth.addView(enter, Ui.wide(8));
        auth.setVisibility(GONE);
        addView(auth, new LayoutParams(-1, -2, Gravity.CENTER));
        tick();
    }

    void tick() {
        Date now = new Date();
        time.setText(android.text.format.DateFormat.getTimeFormat(getContext()).format(now));
        date.setText(new SimpleDateFormat("EEEE, d 'de' MMMM", new Locale("pt", "BR")).format(now));
    }

    private void reveal() {
        if (auth.getVisibility() == VISIBLE) return;
        clock.animate().translationY(-getHeight() / 3f).alpha(0).setDuration(200).withEndAction(() -> clock.setVisibility(GONE)).start();
        auth.setVisibility(VISIBLE);
        auth.setAlpha(0);
        auth.animate().alpha(1).setDuration(200).start();
        shell.showKeyboard(pass);
    }

    /** Voltar: some com a senha e mostra o relogio. */
    void back() {
        if (auth.getVisibility() != VISIBLE) return;
        shell.hideKeyboard();
        pass.setText("");
        message.setText("");
        auth.setVisibility(GONE);
        clock.setVisibility(VISIBLE);
        clock.setTranslationY(0);
        clock.setAlpha(1);
    }

    private void submit() {
        String p = pass.getText().toString();
        if (p.isEmpty() || !enter.isEnabled()) return;
        enter.setEnabled(false);
        message.setText("Verificando…");
        Session.Callback done = r -> {
            enter.setEnabled(true);
            pass.setText("");
            if (r.ok()) {
                shell.hideKeyboard();
                shell.unlocked(user);
                return;
            }
            message.setText(r.status == Session.EACCES ? "Senha incorreta" : r.error());
            auth.setTranslationX(Ui.dp(14));
            auth.animate().translationX(0).setInterpolator(new android.view.animation.BounceInterpolator()).setDuration(400).start();
        };
        if (shell.loggedIn) Session.call(done, "unlock", p);
        else Session.call(done, "login", user, p);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) downY = e.getY();
        else if (e.getActionMasked() == MotionEvent.ACTION_UP && downY - e.getY() > -Ui.dp(10)) reveal();
        return true;
    }
}

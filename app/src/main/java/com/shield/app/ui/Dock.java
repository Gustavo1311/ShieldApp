package com.shield.app.ui;

import android.content.Context;
import android.graphics.Color;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.ImageView;
import android.widget.LinearLayout;

import com.shield.app.R;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Barra de aplicativos. Segurar e arrastar muda a ordem; segurar e soltar abre as opcoes. */
final class Dock extends LinearLayout {
    static final int MAX = 5;
    private static final int HOLD_MS = 400;

    private final Shell shell;
    private final List<String> ids = new ArrayList<>(Arrays.asList("files", "terminal", "software"));
    private boolean menuOpen;

    Dock(Shell s) {
        super(s.getContext());
        shell = s;
        setGravity(Gravity.CENTER);
        setBackground(Ui.round(0x52000000, 24));
        setPadding(Ui.dp(8), Ui.dp(8), Ui.dp(8), Ui.dp(8));
    }

    private String file() { return shell.home() + "/.config/dock"; }

    void load() {
        Session.call(r -> {
            if (r.ok()) {
                ids.clear();
                for (String l : r.text().split("\n")) if (!l.trim().isEmpty()) ids.add(l.trim());
            }
            rebuild(menuOpen);
        }, "read", file());
    }

    private void save() {
        Session.call(null, "run", "", "mkdir", "-p", shell.home() + "/.config");
        Session.call(null, "write", file(), String.join("\n", ids) + "\n");
        rebuild(menuOpen);
    }

    boolean has(String id) { return ids.contains(id); }

    void pin(String id) {
        if (ids.size() >= MAX) {
            shell.toast(T.t("A barra já tem %s aplicativos. Remova um antes.", MAX));
            return;
        }
        ids.add(id);
        save();
    }

    void unpin(String id) {
        ids.remove(id);
        save();
    }

    void rebuild(boolean menu) {
        menuOpen = menu;
        removeAllViews();
        Context c = getContext();
        for (String id : ids) {
            Shell.Entry e = shell.entry(id);
            if (e == null) continue;  // desinstalado: volta ao lugar se for reinstalado
            ImageView v = new ImageView(c);
            v.setImageDrawable(new AppIcon(c, e.icon, e.color));
            v.setContentDescription(T.t("Barra: %s", e.name));
            v.setPadding(Ui.dp(4), Ui.dp(4), Ui.dp(4), Ui.dp(4));
            v.setOnClickListener(x -> shell.launch(e, null));
            v.setOnTouchListener(new Drag(e));
            addView(v, new LayoutParams(Ui.dp(54), Ui.dp(54)));
        }
        addView(Ui.iconButton(c, menu ? R.drawable.ic_home : R.drawable.ic_grid, menu ? T.t("Tela inicial") : T.t("Menu de aplicativos"),
                Color.WHITE, v -> shell.toggleMenu()), new LayoutParams(Ui.dp(52), Ui.dp(52)));
    }

    private final class Drag implements OnTouchListener {
        private final Shell.Entry entry;
        private float x, y;
        private boolean lifted, moved, cancelled;
        private int from, to;
        private Runnable lift;

        Drag(Shell.Entry e) { entry = e; }

        @Override
        public boolean onTouch(View v, MotionEvent e) {
            float dx = e.getRawX() - x, dy = e.getRawY() - y;
            int slop = ViewConfiguration.get(getContext()).getScaledTouchSlop();
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    x = e.getRawX();
                    y = e.getRawY();
                    lifted = moved = cancelled = false;
                    from = to = indexOfChild(v);
                    lift = () -> {
                        lifted = true;
                        v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                        v.animate().scaleX(1.2f).scaleY(1.2f).setDuration(100).start();
                    };
                    v.postDelayed(lift, HOLD_MS);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (!lifted && Math.hypot(dx, dy) > slop) {
                        v.removeCallbacks(lift);
                        cancelled = true;
                    }
                    if (lifted && (moved || Math.abs(dx) > slop)) {
                        moved = true;
                        v.setTranslationX(dx);
                        to = Math.max(0, Math.min(getChildCount() - 2, from + Math.round(dx / v.getWidth())));
                        for (int i = 0; i < getChildCount() - 1; i++) {
                            if (i == from) continue;
                            int shift = i > from && i <= to ? -1 : i < from && i >= to ? 1 : 0;
                            getChildAt(i).setTranslationX(shift * v.getWidth());
                        }
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    v.removeCallbacks(lift);
                    v.animate().scaleX(1).scaleY(1).setDuration(100).start();
                    for (int i = 0; i < getChildCount(); i++) getChildAt(i).setTranslationX(0);
                    if (e.getActionMasked() == MotionEvent.ACTION_CANCEL || cancelled) return true;
                    // depois do toque: remover icones agora faria o Android cancelar este mesmo toque
                    if (!lifted) v.post(v::performClick);
                    else if (!moved) v.post(() -> shell.entryMenu(entry));
                    else v.post(this::reorder);
                    return true;
            }
            return false;
        }

        private void reorder() {
            List<String> shown = new ArrayList<>(), hidden = new ArrayList<>();
            for (String id : ids) (shell.entry(id) != null ? shown : hidden).add(id);
            shown.add(to, shown.remove(from));
            ids.clear();
            ids.addAll(shown);
            ids.addAll(hidden);
            save();
        }
    }
}

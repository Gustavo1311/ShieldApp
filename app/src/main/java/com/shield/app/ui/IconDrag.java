package com.shield.app.ui;

import android.content.Context;
import android.graphics.Color;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.ImageView;
import android.widget.TextView;

import java.util.List;

/**
 * Icone levantado com um toque longo. Quem recebe o toque passa a ser a tela inteira (Overview),
 * por isso os icones embaixo podem ser refeitos durante o arrasto.
 */
final class IconDrag {
    private static final int SIZE = 66, EDGE_MS = 600;

    private final Overview o;
    private final Shell shell;
    private Shell.Entry entry;
    private Shelf from;  // null: veio do menu de aplicativos
    private float x0, y0;
    private boolean moved;
    private List<String> dockWas, homeWas;
    private ImageView ghost;
    private TextView trash;
    private long edgeSince;

    IconDrag(Overview o, Shell s) {
        this.o = o;
        shell = s;
    }

    boolean active() { return entry != null; }

    void lift(Shell.Entry e, Shelf shelf, float x, float y) {
        Context c = o.getContext();
        entry = e;
        from = shelf;
        x0 = x;
        y0 = y;
        moved = false;
        ghost = new ImageView(c);
        ghost.setImageDrawable(new AppIcon(c, e.icon, e.color));
        overlay(ghost, Ui.dp(SIZE), Ui.dp(SIZE));
        follow(x, y);
    }

    private void overlay(View v, int w, int h) {
        v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
        v.layout(0, 0, w, h);
        o.getOverlay().add(v);
    }

    private void follow(float x, float y) {
        ghost.setTranslationX(x - Ui.dp(SIZE) / 2f);
        ghost.setTranslationY(y - Ui.dp(SIZE) / 2f);
    }

    void event(MotionEvent e) {
        float x = e.getX(), y = e.getY();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_MOVE:
                if (!moved && Math.hypot(x - x0, y - y0) > 1.5 * ViewConfiguration.get(o.getContext()).getScaledTouchSlop()) begin();
                follow(x, y);
                if (moved) hover(x, y);
                break;
            case MotionEvent.ACTION_UP:
                finish(x, y, false);
                break;
            case MotionEvent.ACTION_CANCEL:
                finish(x, y, true);
                break;
        }
    }

    private void begin() {
        moved = true;
        edgeSince = 0;
        dockWas = o.dock.shelf.copy();
        homeWas = o.home.copy();
        if (from == null) {
            shell.hideKeyboard();
            o.show(Overview.HOME);
            return;
        }
        from.take(entry.id);
        o.rebuild();
        trash = Ui.bold(Ui.text(o.getContext(), T.t("Remover"), 15, Color.WHITE));
        trash.setGravity(Gravity.CENTER);
        int w = Ui.dp(160), h = Ui.dp(44);
        overlay(trash, w, h);
        trash.setTranslationX(o.clockX() - w / 2f);
        trash.setTranslationY(Ui.dp(8));
        paintTrash(false);
    }

    private boolean onTrash(float x, float y) { return trash != null && y < Ui.dp(64) && Math.abs(x - o.clockX()) < Ui.dp(100); }

    private void paintTrash(boolean hot) {
        if (trash != null) trash.setBackground(Ui.round(hot ? 0xFFC01C28 : 0x99000000, 22));
    }

    /** Abre espaco onde o icone vai cair. */
    private void hover(float x, float y) {
        boolean bin = onTrash(x, y), dock = !bin && y > o.dock.getTop() - Ui.dp(12);
        paintTrash(bin);
        boolean a = o.dock.shelf.gap(dock && !dockFull() ? o.dock.indexAt(x) : -1);
        boolean b = o.home.gap(bin || dock ? -1 : o.homeIndexAt(x, y));
        if (a || b) o.rebuild();
        // parado na beirada: passa para a pagina ao lado
        int edge = bin || dock ? 0 : x < Ui.dp(28) ? -1 : x > o.getWidth() - Ui.dp(28) ? 1 : 0;
        long now = android.os.SystemClock.uptimeMillis();
        if (edge == 0) edgeSince = 0;
        else if (edgeSince == 0) edgeSince = now;
        else if (now - edgeSince > EDGE_MS) {
            edgeSince = now;
            o.turnPage(edge);
        }
    }

    private boolean dockFull() { return o.dock.shelf.full() && !o.dock.shelf.has(entry.id); }

    private void finish(float x, float y, boolean cancelled) {
        Shell.Entry e = entry;
        entry = null;
        o.getOverlay().remove(ghost);
        if (trash != null) o.getOverlay().remove(trash);
        boolean bin = onTrash(x, y);
        trash = null;
        if (!moved) {
            if (!cancelled) shell.entryMenu(e);
            return;
        }
        boolean placed = false;
        if (!cancelled) {
            placed = o.dock.shelf.fill(e.id) | o.home.fill(e.id);
            if (!placed && !bin) shell.toast(T.t("A barra já tem %s aplicativos. Remova um antes.", o.dock.shelf.max));
        }
        if (!placed && !bin || cancelled) {
            o.dock.shelf.restore(dockWas);
            o.home.restore(homeWas);
            o.rebuild();
            return;
        }
        o.dock.shelf.save();
        o.home.save();
    }
}

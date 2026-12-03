package com.shield.app.ui;

import android.content.Context;
import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;

import com.shield.app.R;

/** Barra de aplicativos da tela inicial. */
final class Dock extends LinearLayout {
    private final Overview overview;
    private final Shell shell;
    final Shelf shelf;

    Dock(Shell s, Overview o) {
        super(s.getContext());
        shell = s;
        overview = o;
        shelf = new Shelf(s, "dock", 5, this::rebuild, "files", "terminal", "software");
        setGravity(Gravity.CENTER);
        setBackground(Ui.round(0x52000000, 24));
        setPadding(Ui.dp(8), Ui.dp(8), Ui.dp(8), Ui.dp(8));
    }

    void rebuild() {
        removeAllViews();
        Context c = getContext();
        for (Shell.Entry e : shelf.shown()) {
            if (e == null) {
                View gap = new View(c);
                gap.setBackground(Ui.round(0x33FFFFFF, 14));
                addView(gap, new LayoutParams(Ui.dp(54), Ui.dp(54)));
                continue;
            }
            ImageView v = new ImageView(c);
            v.setImageDrawable(new AppIcon(c, e.icon, e.color));
            v.setContentDescription(T.t("Barra: %s", e.name));
            v.setPadding(Ui.dp(4), Ui.dp(4), Ui.dp(4), Ui.dp(4));
            v.setOnClickListener(x -> shell.launch(e, null));
            v.setOnLongClickListener(x -> overview.lift(e, shelf));
            addView(v, new LayoutParams(Ui.dp(54), Ui.dp(54)));
        }
        addView(Ui.iconButton(c, R.drawable.ic_grid, T.t("Menu de aplicativos"), Color.WHITE, v -> overview.show(Overview.APPS)),
                new LayoutParams(Ui.dp(52), Ui.dp(52)));
    }

    /** Posicao visivel sob x (coordenada da tela inicial). */
    int indexAt(float x) {
        int n = Math.max(0, getChildCount() - 1);
        return Math.max(0, Math.min(n, (int) ((x - getLeft() - getPaddingLeft()) / Ui.dp(54))));
    }
}

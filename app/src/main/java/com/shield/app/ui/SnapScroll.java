package com.shield.app.ui;

import android.content.Context;
import android.view.MotionEvent;
import android.widget.HorizontalScrollView;

/** Rolagem horizontal que para sempre em uma pagina inteira. */
class SnapScroll extends HorizontalScrollView {
    interface Changed { void page(int p); }

    int step = 1, count = 1;
    Changed changed;
    private int page;
    private boolean flung;

    SnapScroll(Context c) {
        super(c);
        setHorizontalScrollBarEnabled(false);
        setOverScrollMode(OVER_SCROLL_NEVER);
        setClipToPadding(false);
    }

    void go(int p, boolean smooth) {
        page = Math.max(0, Math.min(count - 1, p));
        if (smooth) smoothScrollTo(page * step, 0);
        else scrollTo(page * step, 0);
        if (changed != null) changed.page(page);
    }

    @Override
    public void fling(int v) {
        flung = true;
        go(page + (v > 0 ? 1 : -1), true);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        flung = false;
        boolean r = super.onTouchEvent(e);
        int a = e.getActionMasked();
        if ((a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) && !flung) go(Math.round(getScrollX() / (float) step), true);
        return r;
    }
}

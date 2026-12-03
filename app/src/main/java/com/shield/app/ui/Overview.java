package com.shield.app.ui;

import android.content.Context;
import android.graphics.Color;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.shield.app.R;

import java.util.ArrayList;
import java.util.List;

/** Visao geral: busca, janelas abertas em cartoes, grade de aplicativos e dock. */
final class Overview extends LinearLayout {
    private final Shell shell;
    private final EditText search;
    private final FrameLayout content;
    private final LinearLayout dots, dock;
    private boolean grid = true;

    Overview(Shell s) {
        super(s.getContext());
        shell = s;
        Context c = getContext();
        setOrientation(VERTICAL);
        setGravity(Gravity.CENTER_HORIZONTAL);
        // absorve o foco para o teclado so abrir quando a pessoa tocar na busca
        setFocusableInTouchMode(true);

        search = new EditText(c);
        search.setHint("Buscar aplicativos");
        search.setContentDescription("Buscar aplicativos");
        search.setSingleLine(true);
        search.setTextSize(16);
        search.setTextColor(Color.WHITE);
        search.setHintTextColor(0xCCFFFFFF);
        search.setGravity(Gravity.CENTER);
        search.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        search.setImeOptions(EditorInfo.IME_ACTION_GO | EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        search.setBackground(Ui.round(0x40FFFFFF, 24));
        search.setPadding(Ui.dp(20), 0, Ui.dp(20), 0);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence t, int a, int b, int d) {}
            @Override public void onTextChanged(CharSequence t, int a, int b, int d) {}
            @Override public void afterTextChanged(Editable e) { rebuild(); }
        });
        search.setOnEditorActionListener((v, id, ev) -> {
            List<Shell.Entry> f = filtered();
            if (!f.isEmpty()) shell.launch(f.get(0), null);
            return true;
        });
        Ui.Clamp box = new Ui.Clamp(c, 420);
        box.setPadding(Ui.dp(24), Ui.dp(10), Ui.dp(24), Ui.dp(6));
        box.addView(search, new LayoutParams(-1, Ui.dp(48)));
        addView(box, new LayoutParams(-1, -2));

        content = new FrameLayout(c);
        addView(content, new LayoutParams(-1, 0, 1));
        dots = new LinearLayout(c);
        dots.setGravity(Gravity.CENTER);
        addView(dots, new LayoutParams(-1, Ui.dp(22)));
        dock = new LinearLayout(c);
        dock.setGravity(Gravity.CENTER);
        dock.setBackground(Ui.round(0x52000000, 24));
        dock.setPadding(Ui.dp(8), Ui.dp(8), Ui.dp(8), Ui.dp(8));
        LayoutParams dp = new LayoutParams(-2, -2);
        dp.bottomMargin = Ui.dp(6);
        addView(dock, dp);
    }

    void show() {
        grid = shell.windows.isEmpty();
        search.setText("");
        requestFocus();
        rebuild();
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        post(this::rebuild);
    }

    private List<Shell.Entry> filtered() {
        String q = search.getText().toString().trim().toLowerCase();
        List<Shell.Entry> out = new ArrayList<>();
        for (Shell.Entry e : shell.entries) if (q.isEmpty() || e.name.toLowerCase().contains(q)) out.add(e);
        return out;
    }

    void rebuild() {
        if (content.getHeight() == 0 || content.getWidth() == 0) return;
        Context c = getContext();
        dock.removeAllViews();
        for (int i = 0; i < shell.entries.size(); i++) {
            Shell.Entry e = shell.entries.get(i);
            if (e.order > 4) continue;
            ImageView v = new ImageView(c);
            v.setImageDrawable(new AppIcon(c, e.icon, e.color));
            v.setContentDescription("Dock: " + e.name);
            v.setPadding(Ui.dp(4), Ui.dp(4), Ui.dp(4), Ui.dp(4));
            v.setOnClickListener(x -> shell.launch(e, null));
            dock.addView(v, new LayoutParams(Ui.dp(58), Ui.dp(58)));
        }
        boolean showGrid = grid || search.length() > 0 || shell.windows.isEmpty();
        if (!shell.windows.isEmpty()) {
            dock.addView(Ui.iconButton(c, showGrid ? R.drawable.ic_copy : R.drawable.ic_grid,
                    showGrid ? "Mostrar janelas" : "Mostrar aplicativos", Color.WHITE, v -> {
                        grid = !showGrid;
                        if (search.length() > 0) search.setText("");
                        else rebuild();
                    }), new LayoutParams(Ui.dp(56), Ui.dp(56)));
        }
        content.removeAllViews();
        dots.removeAllViews();
        if (showGrid) buildGrid(c);
        else buildWindows(c);
    }

    private void buildDots(int n, int cur) {
        dots.removeAllViews();
        for (int i = 0; n > 1 && i < n; i++) {
            View d = new View(getContext());
            d.setBackground(Ui.round(i == cur ? 0xFFFFFFFF : 0x66FFFFFF, 4));
            LayoutParams p = new LayoutParams(Ui.dp(8), Ui.dp(8));
            p.setMargins(Ui.dp(4), 0, Ui.dp(4), 0);
            dots.addView(d, p);
        }
    }

    private void buildGrid(Context c) {
        List<Shell.Entry> list = filtered();
        if (list.isEmpty()) {
            TextView t = Ui.text(c, "Nenhum aplicativo encontrado", 16, Color.WHITE);
            t.setGravity(Gravity.CENTER);
            content.addView(t, new FrameLayout.LayoutParams(-1, -1));
            return;
        }
        int w = content.getWidth(), h = content.getHeight();
        int cols = Math.max(4, Math.min(8, w / Ui.dp(112))), rows = Math.max(1, Math.min(5, h / Ui.dp(112)));
        int per = cols * rows, pages = (list.size() + per - 1) / per;
        SnapScroll sc = new SnapScroll(c);
        LinearLayout strip = new LinearLayout(c);
        for (int p = 0; p < pages; p++) {
            LinearLayout pg = Ui.column(c);
            pg.setGravity(Gravity.CENTER_HORIZONTAL);
            pg.setPadding(Ui.dp(8), Ui.dp(8), Ui.dp(8), 0);
            for (int r = 0; r < rows; r++) {
                LinearLayout line = new LinearLayout(c);
                for (int k = 0; k < cols; k++) {
                    int i = p * per + r * cols + k;
                    View cell = i < list.size() ? tile(c, list.get(i)) : new View(c);
                    line.addView(cell, new LayoutParams(0, -1, 1));
                }
                pg.addView(line, new LayoutParams(-1, Math.min(Ui.dp(124), (h - Ui.dp(8)) / rows)));
            }
            strip.addView(pg, new LayoutParams(w, h));
        }
        sc.addView(strip);
        sc.step = w;
        sc.count = pages;
        sc.changed = p -> buildDots(pages, p);
        content.addView(sc, new FrameLayout.LayoutParams(-1, -1));
        buildDots(pages, 0);
    }

    private View tile(Context c, Shell.Entry e) {
        LinearLayout l = Ui.column(c);
        l.setGravity(Gravity.CENTER);
        ImageView i = new ImageView(c);
        i.setImageDrawable(new AppIcon(c, e.icon, e.color));
        l.addView(i, new LayoutParams(Ui.dp(58), Ui.dp(58)));
        TextView t = Ui.text(c, e.name, 13, Color.WHITE);
        t.setGravity(Gravity.CENTER);
        t.setMaxLines(2);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        t.setShadowLayer(4, 0, 1, 0x99000000);
        l.addView(t, Ui.wide(6));
        l.setBackground(Ui.press(null, 16, Color.WHITE));
        l.setContentDescription(e.name);
        l.setOnClickListener(v -> shell.launch(e, null));
        return l;
    }

    private void buildWindows(Context c) {
        int w = content.getWidth(), h = content.getHeight(), label = Ui.dp(44);
        int cardH = h - label - Ui.dp(12);
        int cardW = Math.min((int) (w * 0.72f), Math.max(Ui.dp(120), cardH * shell.windowHost.getWidth() / Math.max(1, shell.windowHost.getHeight())));
        cardH = Math.min(cardH, cardW * shell.windowHost.getHeight() / Math.max(1, shell.windowHost.getWidth()));
        int gap = Ui.dp(16), n = shell.windows.size();
        SnapScroll sc = new SnapScroll(c);
        LinearLayout strip = new LinearLayout(c);
        strip.setGravity(Gravity.CENTER_VERTICAL);
        strip.setPadding((w - cardW) / 2 - gap / 2, 0, (w - cardW) / 2 - gap / 2, 0);
        int current = n - 1;
        for (int i = 0; i < n; i++) {
            Shell.Window win = shell.windows.get(i);
            if (win == shell.last) current = i;
            LinearLayout col = Ui.column(c);
            col.setGravity(Gravity.CENTER_HORIZONTAL);
            LinearLayout head = new LinearLayout(c);
            head.setGravity(Gravity.CENTER);
            ImageView ic = new ImageView(c);
            ic.setImageDrawable(new AppIcon(c, win.entry.icon, win.entry.color));
            head.addView(ic, new LayoutParams(Ui.dp(28), Ui.dp(28)));
            TextView t = Ui.bold(Ui.text(c, win.entry.name, 15, Color.WHITE));
            t.setPadding(Ui.dp(8), 0, 0, 0);
            head.addView(t);
            head.addView(Ui.iconButton(c, R.drawable.ic_close, "Fechar " + win.entry.name, Color.WHITE, v -> shell.close(win)), new LayoutParams(Ui.dp(44), Ui.dp(44)));
            col.addView(head, new LayoutParams(-1, label));
            ImageView shot = new ImageView(c);
            shot.setImageBitmap(win.thumb);
            shot.setScaleType(ImageView.ScaleType.CENTER_CROP);
            shot.setBackgroundColor(Theme.window());
            shot.setContentDescription("Janela: " + win.entry.name);
            shot.setElevation(Ui.dp(8));
            Ui.clip(shot, 16);
            swipeAway(shot, win);
            col.addView(shot, new LayoutParams(cardW, cardH));
            LayoutParams p = new LayoutParams(cardW, -2);
            p.setMargins(gap / 2, 0, gap / 2, 0);
            strip.addView(col, p);
        }
        sc.addView(strip, new FrameLayout.LayoutParams(-2, -1));
        sc.step = cardW + gap;
        sc.count = n;
        sc.changed = p -> buildDots(n, p);
        content.addView(sc, new FrameLayout.LayoutParams(-1, -1));
        int cur = current;
        sc.post(() -> sc.go(cur, false));
    }

    /** Toque abre a janela; arrastar para cima fecha. */
    private void swipeAway(View v, Shell.Window win) {
        int slop = ViewConfiguration.get(getContext()).getScaledTouchSlop();
        float[] start = new float[2];
        boolean[] drag = {false};
        v.setOnClickListener(x -> shell.focus(win));
        v.setOnTouchListener((x, e) -> {
            float dy = e.getRawY() - start[1];
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    start[0] = e.getRawX();
                    start[1] = e.getRawY();
                    drag[0] = false;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (!drag[0] && -dy > slop && -dy > Math.abs(e.getRawX() - start[0])) {
                        drag[0] = true;
                        x.getParent().requestDisallowInterceptTouchEvent(true);
                    }
                    if (drag[0]) {
                        x.setTranslationY(Math.min(0, dy));
                        x.setAlpha(1 + Math.min(0, dy) / x.getHeight());
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    if (!drag[0]) x.performClick();
                    else if (-dy > x.getHeight() / 4f) shell.close(win);
                    if (!drag[0]) return true;
                    // fallthrough: volta ao lugar (se o app pediu confirmacao, o cartao continua)
                case MotionEvent.ACTION_CANCEL:
                    x.animate().translationY(0).alpha(1).setDuration(150).start();
                    return true;
            }
            return false;
        });
    }
}

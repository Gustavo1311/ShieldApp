package com.shield.app;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.os.PersistableBundle;
import android.text.InputType;
import android.view.ActionMode;
import android.view.GestureDetector;
import android.view.KeyEvent;
import android.view.Menu;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.inputmethod.BaseInputConnection;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodManager;

import com.shield.app.ui.T;

import java.nio.charset.StandardCharsets;

/**
 * Terminal screen: draws the {@link TerminalEmulator} and sends the keyboard to the kernel.
 * The keyboard is set up without suggestions and without personalized learning (privacy).
 */
public final class TerminalView extends View {
    public interface Callbacks {
        void onTerminalResized(int cols, int rows);
        void onCtrlConsumed();
    }

    private static final int[] PALETTE = {
            0xFF101418, 0xFFE05561, 0xFF8CC265, 0xFFD18F52, 0xFF4AA5F0, 0xFFC162DE, 0xFF42B3C2, 0xFFD7DAE0,
            0xFF4F5666, 0xFFFF616E, 0xFFA5E075, 0xFFF0A45D, 0xFF4DC4FF, 0xFFDE73FF, 0xFF4CD1E0, 0xFFFFFFFF,
    };

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bgPaint = new Paint();
    private float textSize;
    private float charW, charH, ascent;
    private int scrollBack;  // visible history lines (0 = current screen)
    private int tab;
    private boolean ctrlArmed;
    private Callbacks callbacks;
    private final GestureDetector gestures;
    private final ScaleGestureDetector scale;
    private float scrollAccum;

    public TerminalView(Context ctx) {
        super(ctx);
        setFocusable(true);
        setFocusableInTouchMode(true);
        paint.setTypeface(Typeface.MONOSPACE);
        textSize = 13 * com.shield.app.ui.Theme.textScale * getResources().getDisplayMetrics().scaledDensity;
        applyTextSize();
        gestures = new GestureDetector(ctx, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onSingleTapUp(MotionEvent e) {
                if (selecting()) {
                    select(null, null);
                    return true;
                }
                showKeyboard();
                return true;
            }

            @Override
            public void onLongPress(MotionEvent e) {
                heldX = e.getX();
                heldY = e.getY();
                longPress(at(heldX, heldY));
            }

            @Override
            public boolean onScroll(MotionEvent e1, MotionEvent e2, float dx, float dy) {
                scrollAccum += dy;
                int lines = (int) (scrollAccum / charH);
                if (lines != 0) {
                    scrollAccum -= lines * charH;
                    int max = ShieldNative.emulator(tab).historySize();
                    scrollBack = Math.max(0, Math.min(max, scrollBack - lines));
                    if (mode != null) mode.invalidateContentRect();
                    invalidate();
                }
                return true;
            }
        });
        scale = new ScaleGestureDetector(ctx, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector d) {
                setTextSize(textSize * d.getScaleFactor());
                return true;
            }
        });
    }

    public void setCallbacks(Callbacks c) {
        callbacks = c;
    }

    /** Shows another tab. */
    public void setTab(int n) {
        select(null, null);
        tab = n;
        scrollBack = 0;
        updateSize(getWidth(), getHeight());
        invalidate();
    }

    public void setCtrlArmed(boolean armed) {
        ctrlArmed = armed;
    }

    public boolean isCtrlArmed() {
        return ctrlArmed;
    }

    public void setTextSize(float px) {
        float min = 7 * getResources().getDisplayMetrics().scaledDensity;
        float max = 32 * getResources().getDisplayMetrics().scaledDensity;
        textSize = Math.max(min, Math.min(max, px));
        applyTextSize();
        updateSize(getWidth(), getHeight());
        invalidate();
    }

    public float getTextSizePx() {
        return textSize;
    }

    private void applyTextSize() {
        paint.setTextSize(textSize);
        charW = paint.measureText("M");
        Paint.FontMetrics fm = paint.getFontMetrics();
        charH = (float) Math.ceil(fm.descent - fm.ascent);
        ascent = -fm.ascent;
    }

    public void showKeyboard() {
        requestFocus();
        InputMethodManager imm = (InputMethodManager) getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.showSoftInput(this, InputMethodManager.SHOW_IMPLICIT);
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        updateSize(w, h);
    }

    private void updateSize(int w, int h) {
        if (w <= 0 || h <= 0 || charW <= 0) return;
        int cols = Math.max(20, (int) (w / charW));
        int rows = Math.max(5, (int) (h / charH));
        TerminalEmulator em = ShieldNative.emulator(tab);
        if (cols != em.cols() || rows != em.rows()) select(null, null);  // the text changes place
        em.resize(cols, rows);
        scrollBack = Math.min(scrollBack, em.historySize());
        if (callbacks != null) callbacks.onTerminalResized(cols, rows);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (dragSelection(e)) return true;
        scale.onTouchEvent(e);
        if (!scale.isInProgress()) gestures.onTouchEvent(e);
        return true;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        TerminalEmulator em = ShieldNative.emulator(tab);
        canvas.drawColor(PALETTE[0]);
        synchronized (em) {
            int rows = em.rows(), cols = em.cols();
            StringBuilder run = new StringBuilder();
            for (int y = 0; y < rows; y++) {
                TerminalEmulator.Line line = em.line(y - scrollBack);
                if (line == null) continue;
                float top = y * charH;
                int x = 0;
                int n = Math.min(cols, line.cp.length);
                while (x < n) {
                    int st = line.st[x];
                    int start = x;
                    run.setLength(0);
                    while (x < n && line.st[x] == st) {
                        int c = line.cp[x];
                        run.appendCodePoint(c == 0 ? ' ' : c);
                        x++;
                    }
                    int fgc = TerminalEmulator.fgOf(st), bgc = TerminalEmulator.bgOf(st);
                    if (TerminalEmulator.boldOf(st) && fgc < 8) fgc += 8;
                    if (bgc != TerminalEmulator.DEFAULT_BG) {
                        bgPaint.setColor(PALETTE[bgc & 15]);
                        canvas.drawRect(start * charW, top, x * charW, top + charH, bgPaint);
                    }
                    paint.setColor(PALETTE[fgc & 15]);
                    paint.setFakeBoldText(TerminalEmulator.boldOf(st));
                    canvas.drawText(run.toString(), start * charW, top + ascent, paint);
                }
            }
            if (selecting()) drawSelection(canvas, em);
            if (scrollBack == 0 && em.cursorVisible()) {
                bgPaint.setColor(ctrlArmed ? 0xAAF0A45D : 0xAA4DC4FF);
                float cxp = em.cursorX() * charW, cyp = em.cursorY() * charH;
                canvas.drawRect(cxp, cyp, cxp + charW, cyp + charH, bgPaint);
            }
        }
    }

    /** Called when new output arrives: goes back to the end of the history. */
    public void onScreenChanged() {
        // while selecting, the text stays where it is
        TerminalEmulator em = ShieldNative.emulator(tab);
        scrollBack = selecting() ? (int) Math.max(0, Math.min(em.historySize(), em.top() - viewTop)) : 0;
        postInvalidate();
    }

    // ---------------- selection ----------------

    /** Place in the text: number of the row in the emulator, and column. */
    private static final class Pos implements Comparable<Pos> {
        final long row;
        final int col;

        Pos(long r, int c) {
            row = r;
            col = c;
        }

        @Override
        public int compareTo(Pos o) { return row != o.row ? Long.compare(row, o.row) : col - o.col; }
    }

    private static final int CUT = 1, COPY = 2, PASTE = 3, ALL = 4;
    private volatile Pos from, to;  // "to" is not included; both equal when there is only a place to paste
    private Pos fixed;              // end that stays while the other is dragged
    private boolean grabbed;        // by its handle
    private float heldX, heldY;     // where the long press was
    private long viewTop;           // first visible row when the selection started
    private ActionMode mode;

    private boolean selecting() { return from != null; }

    private Pos at(float x, float y) {
        TerminalEmulator em = ShieldNative.emulator(tab);
        int row = Math.max(0, Math.min(em.rows() - 1, (int) Math.floor(y / charH)));
        return new Pos(em.top() - scrollBack + row, Math.max(0, Math.min(em.cols(), (int) (x / charW))));
    }

    /** Start and end of the command being typed, or null. */
    private Pos[] field() {
        TerminalEmulator em = ShieldNative.emulator(tab);
        synchronized (em) {
            if (em.editRow() < 0) return null;
            int last = em.rows() - 1;
            while (last > 0 && em.line(last).used() == 0) last--;
            Pos a = new Pos(em.editRow(), em.editCol()), b = new Pos(em.top() + last, em.line(last).used());
            return new Pos[] {a, b.compareTo(a) < 0 ? a : b};
        }
    }

    private void longPress(Pos p) {
        TerminalEmulator em = ShieldNative.emulator(tab);
        Pos[] f = field();
        boolean typing = f != null && p.compareTo(f[0]) >= 0;
        TerminalEmulator.Line l = em.line((int) (p.row - em.top()));
        int n = l == null ? 0 : l.used(), a = p.col, b = p.col;
        if (a < n && l.cp[a] != ' ') {
            while (a > 0 && l.cp[a - 1] != ' ') a--;
            while (b < n && l.cp[b] != ' ') b++;
            if (typing && p.row == f[0].row) a = Math.max(a, f[0].col);
        } else if (!typing) {  // empty space: the whole row
            if (n == 0) return;
            a = 0;
            b = n;
        } else {
            select(f[1], f[1]);
            return;
        }
        performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
        fixed = new Pos(p.row, a);
        grabbed = false;
        select(fixed, new Pos(p.row, b));
    }

    private void select(Pos a, Pos b) {
        boolean first = !selecting();
        from = a;
        to = b;
        invalidate();
        if (a == null) {
            fixed = null;
            if (mode != null) mode.finish();
            return;
        }
        if (first) viewTop = ShieldNative.emulator(tab).top() - scrollBack;
        if (mode == null) mode = startActionMode(menu, ActionMode.TYPE_FLOATING);
        else mode.invalidate();
    }

    private final ActionMode.Callback2 menu = new ActionMode.Callback2() {
        @Override
        public boolean onCreateActionMode(ActionMode m, Menu menu) { return true; }

        @Override
        public boolean onPrepareActionMode(ActionMode m, Menu menu) {
            menu.clear();
            if (!selecting()) return true;
            Pos[] f = field();
            boolean text = from.compareTo(to) < 0, typing = f != null && from.compareTo(f[0]) >= 0 && to.compareTo(f[1]) <= 0;
            if (text && typing) menu.add(0, CUT, 0, T.t("Recortar"));
            if (text) menu.add(0, COPY, 1, T.t("Copiar"));
            if (typing) menu.add(0, PASTE, 2, T.t("Colar"));
            if (typing && (from.compareTo(f[0]) > 0 || to.compareTo(f[1]) < 0)) menu.add(0, ALL, 3, T.t("Selecionar tudo"));
            return true;
        }

        @Override
        public boolean onActionItemClicked(ActionMode m, MenuItem item) {
            Pos[] f = field();
            if (!selecting()) return true;
            if (item.getItemId() == ALL) {
                if (f != null) select(f[0], f[1]);
                return true;
            }
            boolean text = from.compareTo(to) < 0;
            if (item.getItemId() == PASTE) {
                if (text && f != null) erase(f[0]);
                paste();
            } else {
                copy(ShieldNative.emulator(tab).text(from.row, from.col, to.row, to.col));
                if (item.getItemId() == CUT && f != null) erase(f[0]);
            }
            select(null, null);
            return true;
        }

        @Override
        public void onDestroyActionMode(ActionMode m) {
            mode = null;
            if (selecting()) select(null, null);
        }

        @Override
        public void onGetContentRect(ActionMode m, View v, Rect r) {
            if (!selecting()) return;
            long top = ShieldNative.emulator(tab).top() - scrollBack;
            boolean one = from.row == to.row;
            r.set(one ? (int) (from.col * charW) : 0, (int) ((from.row - top) * charH),
                    one ? (int) (to.col * charW) : getWidth(), (int) ((to.row - top + 1) * charH) + handle());
            r.intersect(0, 0, getWidth(), getHeight());
        }
    };

    /** Erases the selected part of the command: moves the cursor to its end and deletes backwards. */
    private void erase(Pos start) {
        TerminalEmulator em = ShieldNative.emulator(tab);
        int cols = em.cols(), cur = (int) (em.top() + em.cursorY() - start.row) * cols + em.cursorX() - start.col;
        int a = (int) (from.row - start.row) * cols + from.col - start.col, b = (int) (to.row - start.row) * cols + to.col - start.col;
        StringBuilder s = new StringBuilder();
        for (int i = cur; i < b; i++) s.append("\033[C");
        for (int i = cur; i > b; i--) s.append("\033[D");
        for (int i = a; i < b; i++) s.append('\177');
        type(s.toString());
    }

    private int handle() { return (int) (22 * getResources().getDisplayMetrics().density); }

    /** Middle of a handle, which stays inside the screen. */
    private float handleX(Pos p, boolean end) {
        float x = p.col * charW;
        boolean right = end ? x + handle() <= getWidth() : x < handle();
        return x + (right ? handle() : -handle()) / 2f;
    }

    private void drawSelection(Canvas canvas, TerminalEmulator em) {
        Pos a = from, b = to;
        if (a == null || b == null || a.compareTo(b) >= 0) return;
        long top = em.top() - scrollBack;
        bgPaint.setColor(0x66FFFFFF);
        for (long r = Math.max(a.row, top); r <= Math.min(b.row, top + em.rows()); r++) {
            float x1 = r == a.row ? a.col * charW : 0, x2 = r == b.row ? b.col * charW : em.cols() * charW;
            canvas.drawRect(x1, (r - top) * charH, x2, (r - top + 1) * charH, bgPaint);
        }
        // handles: a circle with the corner at the text, as Android draws them
        float h = handle() / 2f;
        bgPaint.setColor(0xFFFFFFFF);
        for (Pos p : new Pos[] {a, b}) {
            float x = p.col * charW, y = (p.row - top + 1) * charH, mid = handleX(p, p == b);
            canvas.drawCircle(mid, y + h, h, bgPaint);
            canvas.drawRect(Math.min(x, mid), y, Math.max(x, mid), y + h, bgPaint);
        }
    }

    /** Dragging a handle, or the finger right after the long press, changes the selection. */
    private boolean dragSelection(MotionEvent e) {
        if (!selecting()) return false;
        int act = e.getActionMasked();
        if (act == MotionEvent.ACTION_DOWN) {
            fixed = null;
            if (from.compareTo(to) >= 0) return false;  // only a place to paste
            long top = ShieldNative.emulator(tab).top() - scrollBack;
            for (boolean end : new boolean[] {true, false}) {
                Pos p = end ? to : from;
                float dx = e.getX() - handleX(p, end), dy = e.getY() - ((p.row - top + 1) * charH + handle() / 2f);
                if (Math.hypot(dx, dy) < handle() * 1.1f) {
                    fixed = end ? from : to;
                    grabbed = true;
                    return true;
                }
            }
            return false;
        }
        if (fixed == null) return false;
        // a finger held still always shakes a little
        boolean still = !grabbed && Math.hypot(e.getX() - heldX, e.getY() - heldY) < handle();
        if (act == MotionEvent.ACTION_MOVE && !still) {
            // the finger covers the handle, which is below the text
            Pos p = at(e.getX() + charW / 2, e.getY() - (grabbed ? charH / 2 + handle() / 2f : 0));
            if (p.compareTo(fixed) != 0) {
                if (mode != null) mode.hide(600);
                if (p.compareTo(fixed) < 0) select(p, fixed);
                else select(fixed, p);
            }
        }
        if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
            fixed = null;
            if (mode != null) mode.invalidateContentRect();
            if (!grabbed) gestures.onTouchEvent(e);  // it saw the beginning of this touch
        }
        return true;
    }

    public void copy(String s) {
        ClipData d = ClipData.newPlainText("Terminal", s);
        PersistableBundle x = new PersistableBundle();
        x.putBoolean("android.content.extra.IS_SENSITIVE", true);
        d.getDescription().setExtras(x);
        clipboard().setPrimaryClip(d);
    }

    public void paste() {
        if (clipboard().getPrimaryClip() == null) return;
        CharSequence t = clipboard().getPrimaryClip().getItemAt(0).coerceToText(getContext());
        if (t != null) type(t.toString().replace('\n', '\r'));
    }

    private ClipboardManager clipboard() { return (ClipboardManager) getContext().getSystemService(Context.CLIPBOARD_SERVICE); }

    @Override
    public boolean onKeyPreIme(int keyCode, KeyEvent e) {
        if (keyCode != KeyEvent.KEYCODE_BACK || !selecting()) return super.onKeyPreIme(keyCode, e);
        if (e.getAction() == KeyEvent.ACTION_UP) select(null, null);
        return true;
    }

    // ---------------- keyboard ----------------

    /** Sends something that did not come from the keyboard, which must forget the word it was still changing. */
    public void type(String s) {
        ShieldNative.input(tab, s.getBytes(StandardCharsets.UTF_8));
        InputMethodManager imm = (InputMethodManager) getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.restartInput(this);
    }

    public void send(String s) {
        if (s.isEmpty()) return;
        if (ctrlArmed && s.length() == 1) {
            char c = Character.toLowerCase(s.charAt(0));
            ctrlArmed = false;
            if (callbacks != null) callbacks.onCtrlConsumed();
            if (c >= 'a' && c <= 'z') {
                ShieldNative.input(tab, new byte[] {(byte) (c - 'a' + 1)});
                return;
            }
        }
        ShieldNative.input(tab, s.replace('\n', '\r').getBytes(StandardCharsets.UTF_8));
    }

    @Override
    public boolean onCheckIsTextEditor() {
        return true;
    }

    @Override
    public InputConnection onCreateInputConnection(EditorInfo out) {
        out.inputType = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS;
        out.imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_FLAG_NO_FULLSCREEN
                | EditorInfo.IME_ACTION_NONE | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING;
        return new BaseInputConnection(this, false) {
            // some keyboards keep changing the word until it ends: only the difference goes to the kernel
            private String composing = "";

            private void replace(String text) {
                int same = 0;
                while (same < text.length() && same < composing.length() && text.charAt(same) == composing.charAt(same)) same++;
                if (same > 0 && Character.isHighSurrogate(text.charAt(same - 1))) same--;
                for (int i = composing.codePointCount(same, composing.length()); i > 0; i--) ShieldNative.input(tab, new byte[] {0x7f});
                send(text.substring(same));
            }

            @Override
            public boolean commitText(CharSequence text, int newCursorPosition) {
                replace(text.toString());
                composing = "";
                return true;
            }

            @Override
            public boolean setComposingText(CharSequence text, int newCursorPosition) {
                replace(text.toString());
                composing = text.toString();
                return true;
            }

            @Override
            public boolean finishComposingText() {
                composing = "";
                return true;
            }

            @Override
            public boolean deleteSurroundingText(int before, int after) {
                for (int i = 0; i < Math.max(1, before); i++) ShieldNative.input(tab, new byte[] {0x7f});
                return true;
            }

            @Override
            public boolean sendKeyEvent(KeyEvent event) {
                if (event.getAction() == KeyEvent.ACTION_DOWN) handleKey(event.getKeyCode(), event);
                return true;
            }
        };
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK) return super.onKeyDown(keyCode, event);
        return handleKey(keyCode, event) || super.onKeyDown(keyCode, event);
    }

    private boolean handleKey(int keyCode, KeyEvent e) {
        String seq = null;
        switch (keyCode) {
            case KeyEvent.KEYCODE_ENTER: seq = "\r"; break;
            case KeyEvent.KEYCODE_DEL: seq = "\u007f"; break;
            case KeyEvent.KEYCODE_FORWARD_DEL: seq = "\u001b[3~"; break;
            case KeyEvent.KEYCODE_TAB: seq = "\t"; break;
            case KeyEvent.KEYCODE_ESCAPE: seq = "\u001b"; break;
            case KeyEvent.KEYCODE_DPAD_UP: seq = "\u001b[A"; break;
            case KeyEvent.KEYCODE_DPAD_DOWN: seq = "\u001b[B"; break;
            case KeyEvent.KEYCODE_DPAD_RIGHT: seq = "\u001b[C"; break;
            case KeyEvent.KEYCODE_DPAD_LEFT: seq = "\u001b[D"; break;
            case KeyEvent.KEYCODE_MOVE_HOME: seq = "\u001b[H"; break;
            case KeyEvent.KEYCODE_MOVE_END: seq = "\u001b[F"; break;
            case KeyEvent.KEYCODE_PAGE_UP: seq = "\u001b[5~"; break;
            case KeyEvent.KEYCODE_PAGE_DOWN: seq = "\u001b[6~"; break;
        }
        if (seq != null) {
            ShieldNative.input(tab, seq.getBytes(StandardCharsets.UTF_8));
            return true;
        }
        int uc = e.getUnicodeChar(e.getMetaState() & ~KeyEvent.META_CTRL_MASK);
        if (uc != 0) {
            if (e.isCtrlPressed() && Character.isLetter(uc)) {
                ShieldNative.input(tab, new byte[] {(byte) (Character.toLowerCase(uc) - 'a' + 1)});
            } else {
                send(new String(Character.toChars(uc)));
            }
            return true;
        }
        return false;
    }
}

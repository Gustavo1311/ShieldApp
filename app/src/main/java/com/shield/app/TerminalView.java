package com.shield.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.text.InputType;
import android.view.GestureDetector;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.inputmethod.BaseInputConnection;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodManager;

import java.nio.charset.StandardCharsets;

/**
 * Terminal screen: draws the {@link TerminalEmulator} and sends the keyboard to the kernel.
 * The keyboard is set up without suggestions and without personalized learning (privacy).
 */
public final class TerminalView extends View {
    public interface Callbacks {
        void onLongPressMenu();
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
        textSize = 13 * getResources().getDisplayMetrics().scaledDensity;
        applyTextSize();
        gestures = new GestureDetector(ctx, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onSingleTapUp(MotionEvent e) {
                showKeyboard();
                return true;
            }

            @Override
            public void onLongPress(MotionEvent e) {
                if (callbacks != null) callbacks.onLongPressMenu();
            }

            @Override
            public boolean onScroll(MotionEvent e1, MotionEvent e2, float dx, float dy) {
                scrollAccum += dy;
                int lines = (int) (scrollAccum / charH);
                if (lines != 0) {
                    scrollAccum -= lines * charH;
                    int max = ShieldNative.emulator(tab).historySize();
                    scrollBack = Math.max(0, Math.min(max, scrollBack - lines));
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
        ShieldNative.emulator(tab).resize(cols, rows);
        if (callbacks != null) callbacks.onTerminalResized(cols, rows);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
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
            if (scrollBack == 0 && em.cursorVisible()) {
                bgPaint.setColor(ctrlArmed ? 0xAAF0A45D : 0xAA4DC4FF);
                float cxp = em.cursorX() * charW, cyp = em.cursorY() * charH;
                canvas.drawRect(cxp, cyp, cxp + charW, cyp + charH, bgPaint);
            }
        }
    }

    /** Called when new output arrives: goes back to the end of the history. */
    public void onScreenChanged() {
        scrollBack = 0;
        postInvalidate();
    }

    // ---------------- keyboard ----------------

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
            // some keyboards "compose" the word before confirming: the text only goes to the kernel at the end
            private String composing = "";

            @Override
            public boolean commitText(CharSequence text, int newCursorPosition) {
                composing = "";
                send(text.toString());
                return true;
            }

            @Override
            public boolean setComposingText(CharSequence text, int newCursorPosition) {
                composing = text.toString();
                return true;
            }

            @Override
            public boolean finishComposingText() {
                if (!composing.isEmpty()) send(composing);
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

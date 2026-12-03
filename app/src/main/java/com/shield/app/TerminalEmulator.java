package com.shield.app;

import java.util.ArrayList;

/**
 * Emulador de terminal (subconjunto VT100/xterm): texto UTF-8, cores ANSI de 16 cores,
 * negrito, video inverso, posicionamento de cursor, limpeza de tela/linha e rolagem
 * com historico. Thread-safe: o nucleo escreve, a View le.
 */
public final class TerminalEmulator {
    public static final int DEFAULT_FG = 7, DEFAULT_BG = 0;

    public static final class Line {
        int[] cp;
        int[] st;

        Line(int cols) {
            cp = new int[cols];
            st = new int[cols];
            java.util.Arrays.fill(cp, ' ');
            java.util.Arrays.fill(st, style(DEFAULT_FG, DEFAULT_BG, false, false));
        }

        void resize(int cols) {
            int old = cp.length;
            cp = java.util.Arrays.copyOf(cp, cols);
            st = java.util.Arrays.copyOf(st, cols);
            for (int i = old; i < cols; i++) {
                cp[i] = ' ';
                st[i] = style(DEFAULT_FG, DEFAULT_BG, false, false);
            }
        }
    }

    private int cols, rows;
    private Line[] screen;
    private final ArrayList<Line> history = new ArrayList<>();
    private static final int MAX_HISTORY = 3000;
    private int cx, cy, savedX, savedY;
    private int fg = DEFAULT_FG, bg = DEFAULT_BG;
    private boolean bold, inverse, cursorVisible = true;
    private boolean pendingWrap;

    // decodificacao
    private int utf8Need, utf8Cp;
    private int escState;  // 0 normal, 1 ESC, 2 CSI, 3 OSC
    private final StringBuilder csi = new StringBuilder();

    public TerminalEmulator(int cols, int rows) {
        this.cols = cols;
        this.rows = rows;
        screen = new Line[rows];
        for (int i = 0; i < rows; i++) screen[i] = new Line(cols);
    }

    static int style(int fg, int bg, boolean bold, boolean inverse) {
        return (fg & 0xff) | ((bg & 0xff) << 8) | (bold ? 0x10000 : 0) | (inverse ? 0x20000 : 0);
    }

    public static int fgOf(int s) { return s & 0xff; }
    public static int bgOf(int s) { return (s >> 8) & 0xff; }
    public static boolean boldOf(int s) { return (s & 0x10000) != 0; }
    public static boolean inverseOf(int s) { return (s & 0x20000) != 0; }

    public synchronized int cols() { return cols; }
    public synchronized int rows() { return rows; }
    public synchronized int cursorX() { return cx; }
    public synchronized int cursorY() { return cy; }
    public synchronized boolean cursorVisible() { return cursorVisible; }
    public synchronized int historySize() { return history.size(); }

    /** Linha visivel: indice negativo acessa o historico (-1 = ultima linha que rolou). */
    public synchronized Line line(int row) {
        if (row >= 0) return row < rows ? screen[row] : null;
        int idx = history.size() + row;
        return idx >= 0 ? history.get(idx) : null;
    }

    public synchronized void resize(int newCols, int newRows) {
        if (newCols < 4 || newRows < 2 || (newCols == cols && newRows == rows)) return;
        for (Line l : screen) l.resize(newCols);
        for (Line l : history) if (l.cp.length < newCols) l.resize(newCols);
        if (newRows < rows) {
            int drop = Math.max(0, cy - newRows + 1);
            for (int i = 0; i < drop; i++) pushHistory(screen[i]);
            Line[] ns = new Line[newRows];
            for (int i = 0; i < newRows; i++) ns[i] = (i + drop < rows) ? screen[i + drop] : new Line(newCols);
            screen = ns;
            cy -= drop;
        } else if (newRows > rows) {
            Line[] ns = new Line[newRows];
            System.arraycopy(screen, 0, ns, 0, rows);
            for (int i = rows; i < newRows; i++) ns[i] = new Line(newCols);
            screen = ns;
        }
        cols = newCols;
        rows = newRows;
        cx = Math.min(cx, cols - 1);
        cy = Math.min(cy, rows - 1);
    }

    /** Todo o texto (historico + tela), para copiar. */
    public synchronized String text() {
        StringBuilder sb = new StringBuilder();
        for (Line l : history) appendLine(sb, l);
        for (Line l : screen) appendLine(sb, l);
        return sb.toString().replaceAll("\\s+$", "") + "\n";
    }

    private static void appendLine(StringBuilder sb, Line l) {
        StringBuilder t = new StringBuilder();
        for (int c : l.cp) t.appendCodePoint(c == 0 ? ' ' : c);
        sb.append(t.toString().replaceAll("\\s+$", "")).append('\n');
    }

    /** Apaga a tela e o historico: outra conta vai usar o terminal. */
    public synchronized void clear() {
        history.clear();
        reset();
    }

    public synchronized void append(byte[] data) {
        for (byte b : data) feed(b & 0xff);
    }

    private void feed(int b) {
        if (utf8Need > 0) {
            if ((b & 0xc0) == 0x80) {
                utf8Cp = (utf8Cp << 6) | (b & 0x3f);
                if (--utf8Need == 0) put(utf8Cp);
                return;
            }
            utf8Need = 0;
        }
        if (b >= 0x80) {
            if ((b & 0xe0) == 0xc0) { utf8Cp = b & 0x1f; utf8Need = 1; }
            else if ((b & 0xf0) == 0xe0) { utf8Cp = b & 0x0f; utf8Need = 2; }
            else if ((b & 0xf8) == 0xf0) { utf8Cp = b & 0x07; utf8Need = 3; }
            return;
        }
        put(b);
    }

    private void put(int c) {
        switch (escState) {
            case 1:
                if (c == '[') { escState = 2; csi.setLength(0); }
                else if (c == ']') escState = 3;
                else if (c == '7') { savedX = cx; savedY = cy; escState = 0; }
                else if (c == '8') { cx = savedX; cy = savedY; escState = 0; }
                else if (c == 'c') { reset(); escState = 0; }
                else escState = 0;
                return;
            case 2:
                if (c >= 0x40 && c <= 0x7e) { escState = 0; doCsi((char) c, csi.toString()); }
                else if (csi.length() < 64) csi.append((char) c);
                return;
            case 3:
                if (c == 7 || c == 0x1b) escState = c == 0x1b ? 1 : 0;
                return;
        }
        switch (c) {
            case 0x1b: escState = 1; return;
            case '\r': cx = 0; pendingWrap = false; return;
            case '\n': newline(); return;
            case '\b': if (cx > 0) cx--; pendingWrap = false; return;
            case '\t': cx = Math.min(cols - 1, (cx / 8 + 1) * 8); return;
            case 7: return;
        }
        if (c < 0x20) return;
        if (pendingWrap) {
            pendingWrap = false;
            cx = 0;
            lineFeed();
        }
        Line l = screen[cy];
        l.cp[cx] = c;
        l.st[cx] = inverse ? style(bg, fg, bold, false) : style(fg, bg, bold, false);
        if (cx == cols - 1) pendingWrap = true;
        else cx++;
    }

    private void newline() {
        cx = 0; // o Shield OS usa \n como nova linha completa
        pendingWrap = false;
        lineFeed();
    }

    private void lineFeed() {
        if (cy < rows - 1) {
            cy++;
            return;
        }
        pushHistory(screen[0]);
        System.arraycopy(screen, 1, screen, 0, rows - 1);
        screen[rows - 1] = new Line(cols);
    }

    private void pushHistory(Line l) {
        history.add(l);
        if (history.size() > MAX_HISTORY) history.remove(0);
    }

    private void reset() {
        for (int i = 0; i < rows; i++) screen[i] = new Line(cols);
        cx = cy = 0;
        fg = DEFAULT_FG;
        bg = DEFAULT_BG;
        bold = inverse = false;
    }

    private static int arg(String[] a, int i, int def) {
        if (i >= a.length || a[i].isEmpty()) return def;
        try {
            return Integer.parseInt(a[i]);
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private void doCsi(char f, String params) {
        boolean priv = params.startsWith("?");
        String[] a = (priv ? params.substring(1) : params).split(";", -1);
        pendingWrap = false;
        switch (f) {
            case 'A': cy = Math.max(0, cy - Math.max(1, arg(a, 0, 1))); break;
            case 'B': cy = Math.min(rows - 1, cy + Math.max(1, arg(a, 0, 1))); break;
            case 'C': cx = Math.min(cols - 1, cx + Math.max(1, arg(a, 0, 1))); break;
            case 'D': cx = Math.max(0, cx - Math.max(1, arg(a, 0, 1))); break;
            case 'G': cx = clamp(arg(a, 0, 1) - 1, cols); break;
            case 'd': cy = clamp(arg(a, 0, 1) - 1, rows); break;
            case 'H':
            case 'f':
                cy = clamp(arg(a, 0, 1) - 1, rows);
                cx = clamp(arg(a, 1, 1) - 1, cols);
                break;
            case 'J': {
                int m = arg(a, 0, 0);
                if (m == 2 || m == 3) {
                    for (int i = 0; i < rows; i++) screen[i] = new Line(cols);
                    if (m == 3) history.clear();
                } else if (m == 0) {
                    clearLine(cy, cx, cols);
                    for (int i = cy + 1; i < rows; i++) screen[i] = new Line(cols);
                } else if (m == 1) {
                    for (int i = 0; i < cy; i++) screen[i] = new Line(cols);
                    clearLine(cy, 0, cx + 1);
                }
                break;
            }
            case 'K': {
                int m = arg(a, 0, 0);
                if (m == 0) clearLine(cy, cx, cols);
                else if (m == 1) clearLine(cy, 0, cx + 1);
                else clearLine(cy, 0, cols);
                break;
            }
            case 'm': sgr(a); break;
            case 's': savedX = cx; savedY = cy; break;
            case 'u': cx = savedX; cy = savedY; break;
            case 'h': if (priv && arg(a, 0, 0) == 25) cursorVisible = true; break;
            case 'l': if (priv && arg(a, 0, 0) == 25) cursorVisible = false; break;
        }
    }

    private static int clamp(int v, int max) {
        return Math.max(0, Math.min(max - 1, v));
    }

    private void clearLine(int row, int from, int to) {
        Line l = screen[row];
        for (int i = Math.max(0, from); i < Math.min(cols, to); i++) {
            l.cp[i] = ' ';
            l.st[i] = style(fg, bg, false, false);
        }
    }

    private void sgr(String[] a) {
        for (int i = 0; i < a.length; i++) {
            int p = arg(a, i, 0);
            if (p == 0) { fg = DEFAULT_FG; bg = DEFAULT_BG; bold = false; inverse = false; }
            else if (p == 1) bold = true;
            else if (p == 22) bold = false;
            else if (p == 7) inverse = true;
            else if (p == 27) inverse = false;
            else if (p >= 30 && p <= 37) fg = p - 30;
            else if (p == 39) fg = DEFAULT_FG;
            else if (p >= 40 && p <= 47) bg = p - 40;
            else if (p == 49) bg = DEFAULT_BG;
            else if (p >= 90 && p <= 97) fg = p - 90 + 8;
            else if (p >= 100 && p <= 107) bg = p - 100 + 8;
            else if ((p == 38 || p == 48) && i + 2 < a.length && arg(a, i + 1, 0) == 5) {
                int c = arg(a, i + 2, 7);
                if (c < 16) { if (p == 38) fg = c; else bg = c; }
                i += 2;
            }
        }
    }
}

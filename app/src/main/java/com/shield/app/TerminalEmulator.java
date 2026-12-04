package com.shield.app;

import java.util.ArrayList;

/**
 * Terminal emulator (VT100/xterm subset): UTF-8 text, 16 ANSI colors,
 * bold, reverse video, cursor positioning, screen/line clearing and scrolling
 * with history. Thread-safe: the kernel writes, the View reads.
 */
public final class TerminalEmulator {
    public static final int DEFAULT_FG = 7, DEFAULT_BG = 0;

    public static final class Line {
        int[] cp;
        int[] st;
        boolean wrap;  // the text continues on the next row

        Line(int cols) {
            cp = new int[cols];
            st = new int[cols];
            java.util.Arrays.fill(cp, ' ');
            java.util.Arrays.fill(st, style(DEFAULT_FG, DEFAULT_BG, false, false));
        }

        /** Length without the empty end. */
        int used() {
            int n = cp.length, blank = style(DEFAULT_FG, DEFAULT_BG, false, false);
            while (n > 0 && (cp[n - 1] == ' ' || cp[n - 1] == 0) && st[n - 1] == blank) n--;
            return n;
        }
    }

    private int cols, rows;
    private Line[] screen;
    private final ArrayList<Line> history = new ArrayList<>();
    private static final int MAX_HISTORY = 3000;
    private long dropped;  // rows that left the history: gives every row a number that does not change
    private int cx, cy, savedX, savedY;
    private long editRow = -1;  // where the command being typed starts, reported by the shell (-1: none)
    private int editCol;
    private int fg = DEFAULT_FG, bg = DEFAULT_BG;
    private boolean bold, inverse, cursorVisible = true;
    private boolean pendingWrap;

    // decoding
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

    /** Visible line: a negative index reads the history (-1 = last line that scrolled away). */
    public synchronized Line line(int row) {
        if (row >= 0) return row < rows ? screen[row] : null;
        int idx = history.size() + row;
        return idx >= 0 ? history.get(idx) : null;
    }

    /** Number of the first row of the screen, for {@link #text(long, int, long, int)}. */
    public synchronized long top() { return dropped + history.size(); }

    public synchronized long editRow() { return editRow; }
    public synchronized int editCol() { return editCol; }

    /** Changes the size, rearranging the text: rows that were broken only for lack of room are joined again. */
    public synchronized void resize(int newCols, int newRows) {
        if (newCols < 4 || newRows < 2 || (newCols == cols && newRows == rows)) return;
        ArrayList<Line> all = new ArrayList<>(history);
        int last = rows - 1, edit = editRow < dropped ? -1 : (int) (editRow - dropped);
        while (last > cy && screen[last].used() == 0) last--;
        for (int i = 0; i <= last; i++) all.add(screen[i]);
        int cur = history.size() + cy, curX = cx + (pendingWrap ? 1 : 0);
        ArrayList<Line> out = new ArrayList<>();
        int ny = 0, nx = 0, ey = -1, ex = 0;
        for (int i = 0; i < all.size(); ) {
            int end = i, len = 0;
            while (end < all.size() - 1 && all.get(end).wrap) end++;
            for (int k = i; k <= end; k++) len += k < end ? all.get(k).cp.length : all.get(k).used();
            int at = -1, ed = -1, base = 0;
            for (int k = i; k <= end; k++) {
                if (k == cur) at = base + curX;
                if (k == edit) ed = base + editCol;
                base += all.get(k).cp.length;
            }
            int need = Math.max(len, at), first = out.size(), k = i, x = 0;
            // the cursor may be right after a full row
            int n = Math.max(1, (need + newCols - 1) / newCols) + (at > 0 && at == need && at % newCols == 0 && !pendingWrap ? 1 : 0);
            for (int j = 0, done = 0; j < n; j++) {
                Line l = new Line(newCols);
                for (int c = 0; c < newCols && done < len; c++, done++, x++) {
                    while (x >= all.get(k).cp.length) {
                        x = 0;
                        k++;
                    }
                    l.cp[c] = all.get(k).cp[x];
                    l.st[c] = all.get(k).st[x];
                }
                l.wrap = j < n - 1;
                out.add(l);
            }
            if (at >= 0) {
                ny = first + Math.min(at / newCols, n - 1);
                nx = at - (ny - first) * newCols;
            }
            if (ed >= 0) {
                ey = first + ed / newCols;
                ex = ed % newCols;
            }
            i = end + 1;
        }
        pendingWrap = nx == newCols;
        int top = Math.min(ny, Math.max(0, out.size() - newRows));
        history.clear();
        screen = new Line[newRows];
        cols = newCols;
        rows = newRows;
        for (int i = 0; i < top; i++) pushHistory(out.get(i));
        for (int i = 0; i < newRows; i++) screen[i] = top + i < out.size() ? out.get(top + i) : new Line(newCols);
        cx = Math.min(nx, cols - 1);
        cy = ny - top;
        editRow = ey < 0 ? -1 : this.top() - top + ey;
        editCol = ex;
        savedX = Math.min(savedX, cols - 1);
        savedY = Math.min(savedY, rows - 1);
    }

    /** Text between two positions; the last one is not included. */
    public synchronized String text(long r1, int c1, long r2, int c2) {
        StringBuilder sb = new StringBuilder();
        for (long r = Math.max(r1, dropped); r <= r2; r++) {
            Line l = line((int) (r - top()));
            if (l == null) break;
            int from = r == r1 ? c1 : 0, to = Math.min(r == r2 ? c2 : cols, l.wrap ? l.cp.length : l.used());
            for (int x = from; x < to; x++) sb.appendCodePoint(l.cp[x] == 0 ? ' ' : l.cp[x]);
            if (r < r2 && !l.wrap) sb.append('\n');
        }
        return sb.toString();
    }

    /** All the text (history + screen), for copying. */
    public synchronized String text() { return text(dropped, 0, top() + rows - 1, cols).replaceAll("\\s+$", "") + "\n"; }

    /** Erases the screen and the history: another account will use the terminal. */
    public synchronized void clear() {
        dropped += history.size();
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
            screen[cy].wrap = true;
            cx = 0;
            lineFeed();
        }
        Line l = screen[cy];
        l.cp[cx] = c;
        l.st[cx] = inverse ? style(bg, fg, bold, false) : style(fg, bg, bold, false);
        if (cx == cols - 1) {
            pendingWrap = true;
            l.wrap = false;
        }
        else cx++;
    }

    private void newline() {
        cx = 0; // Shield OS uses \n as a full new line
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
        if (history.size() > MAX_HISTORY) {
            history.remove(0);
            dropped++;
        }
    }

    private void reset() {
        for (int i = 0; i < rows; i++) screen[i] = new Line(cols);
        cx = cy = 0;
        fg = DEFAULT_FG;
        bg = DEFAULT_BG;
        bold = inverse = false;
        editRow = -1;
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
        if (f != 'm' && f != 'h' && f != 'l') pendingWrap = false;  // colors do not move the cursor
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
                    if (m == 3) {
                        dropped += history.size();
                        history.clear();
                    }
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
            case 'h':
            case 'l':
                if (priv && arg(a, 0, 0) == 25) cursorVisible = f == 'h';
                if (priv && arg(a, 0, 0) == 7701) {  // sent by the shell of Shield OS
                    editRow = f == 'h' ? top() + cy : -1;
                    editCol = cx + (pendingWrap ? 1 : 0);
                }
                break;
        }
    }

    private static int clamp(int v, int max) {
        return Math.max(0, Math.min(max - 1, v));
    }

    private void clearLine(int row, int from, int to) {
        Line l = screen[row];
        if (to >= cols) l.wrap = false;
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

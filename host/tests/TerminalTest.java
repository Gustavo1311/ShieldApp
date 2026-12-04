package com.shield.app;

import java.nio.charset.StandardCharsets;

/** The terminal rearranges the text when its size changes. */
public final class TerminalTest {
    static int failures;

    static void check(boolean ok, String name) {
        System.out.println((ok ? "ok     " : "FAILED ") + name);
        if (!ok) failures++;
    }

    static void put(TerminalEmulator t, String s) { t.append(s.getBytes(StandardCharsets.UTF_8)); }

    static String row(TerminalEmulator t, int y) { return t.text(t.top() + y, 0, t.top() + y, t.cols()); }

    public static void main(String[] a) {
        TerminalEmulator t = new TerminalEmulator(20, 6);
        put(t, "0123456789012345678901234\ncurta\n\033[?7701h");
        check(row(t, 1).equals("01234") && row(t, 2).equals("curta"), "breaks a long line");
        t.resize(40, 6);
        check(row(t, 0).equals("0123456789012345678901234") && row(t, 1).equals("curta"), "smaller zoom joins it again");
        check(t.cursorY() == 2 && t.cursorX() == 0 && t.editRow() == t.top() + 2, "cursor follows the text");
        t.resize(10, 4);
        check(t.text().equals("0123456789012345678901234\ncurta\n") && t.historySize() == 1 && t.cursorY() == 3, "bigger zoom loses nothing");
        t.resize(40, 10);
        check(t.historySize() == 0 && row(t, 0).length() == 25, "text comes back from the history");
        check(t.text(t.top(), 3, t.top() + 1, 2).equals("3456789012345678901234\ncu"), "copies a selection");
        for (int w = 4; w < 60; w++) t.resize(w, 2 + w % 7);
        check(t.text().equals("0123456789012345678901234\ncurta\n") && t.cursorX() == 0, "survives many sizes");

        t = new TerminalEmulator(10, 4);
        put(t, "\033[32m0123456789\033[0mab");
        check(row(t, 0).equals("0123456789") && row(t, 1).equals("ab"), "a color at the end of the row erases nothing");
        t = new TerminalEmulator(10, 4);
        put(t, "0123456789 \r");  // how the shell leaves the cursor after a full row
        t.resize(5, 4);
        check(t.cursorY() == 2 && t.cursorX() == 0, "cursor after a full row");
        t.resize(20, 4);
        check(t.cursorY() == 0 && t.cursorX() == 10, "cursor after a full row, wider");
        t = new TerminalEmulator(10, 2);
        for (int i = 0; i < 4000; i++) put(t, "l" + i + "\n");
        long top = t.top();
        check(t.historySize() == 3000 && t.text(top - 1, 0, top - 1, 9).equals("l3998"), "limited history");
        t.resize(12, 5);
        check(t.text(t.top(), 0, t.top(), 9).equals("l3996"), "limited history after a new size");
        put(t, "\033[H\033[2J\033[3J");
        check(t.historySize() == 0 && t.text().equals("\n"), "clear erases everything");
        System.exit(failures == 0 ? 0 : 1);
    }
}

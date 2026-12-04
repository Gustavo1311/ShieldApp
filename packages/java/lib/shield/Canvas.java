package shield;

import java.util.Locale;

/** Draws shapes, texts and images. The last one drawn stays on top. */
public final class Canvas {
    public final int width, height;
    final StringBuilder out = new StringBuilder();

    Canvas(int width, int height) {
        this.width = width;
        this.height = height;
    }

    private void add(char kind, String text, double... v) {
        out.append(kind);
        for (double x : v) out.append(' ').append(x == Math.rint(x) && Math.abs(x) < 1e9 ? String.valueOf((long) x) : String.format(Locale.ROOT, "%.2f", x));
        if (text != null) out.append(' ').append(text.replace('\n', ' '));
        out.append('\n');
    }

    /** Color of what comes next, such as 0xFF0000 for red. */
    public void color(int rgb) { add('c', null, rgb & 0xFFFFFF); }

    /** Fills everything. */
    public void background(int rgb) {
        color(rgb);
        rect(0, 0, width, height);
    }

    public void rect(double x, double y, double w, double h) { add('r', null, x, y, w, h); }

    public void circle(double x, double y, double radius) { add('o', null, x, y, radius); }

    public void line(double x1, double y1, double x2, double y2, double thickness) { add('l', null, x1, y1, x2, y2, thickness); }

    /** Polygon: x and y of each corner. */
    public void shape(double... corners) { add('p', null, corners); }

    /** x is the left side and y the base of the letters. */
    public void text(double x, double y, double size, Object text) { add('t', String.valueOf(text), x, y, size); }

    public void image(Image i, double x, double y, double w, double h) { add('i', null, i.number, x, y, w, h); }
}

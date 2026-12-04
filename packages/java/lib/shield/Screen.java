package shield;

import java.util.ArrayList;
import java.util.List;

/** Elements of a screen, from top to bottom. */
public final class Screen {
    final int number;
    final StringBuilder out = new StringBuilder();
    final List<Value<String>> actions = new ArrayList<>();
    String title;

    Screen(int number, String title) {
        this.number = number;
        this.title = title;
    }

    private void add(String type, Value<String> action, Object text, String extra) {
        out.append(App.field(type)).append(App.field(String.valueOf(action == null ? -1 : actions.size()))).append(App.field(String.valueOf(text))).append(App.field(extra));
        if (action != null) actions.add(action);
    }

    /** Name at the top of the window. */
    public void name(String text) { title = text; }

    public void title(Object text) { add("title", null, text, ""); }

    public void text(Object text) { add("text", null, text, ""); }

    public void button(String text, Action tap) { add("button", v -> tap.run(), text, ""); }

    /** Line of a list. */
    public void item(Object text) { add("item", null, text, ""); }

    public void item(Object text, Action tap) { add("item", v -> tap.run(), text, ""); }

    /** Field to type in. value: what it shows now. */
    public void input(String hint, String value, Value<String> typed) { add("input", typed, hint, value); }

    /** Field with many lines. */
    public void area(String hint, String value, Value<String> typed) { add("area", typed, hint, value); }

    /** On or off. */
    public void toggle(String text, boolean on, Value<Boolean> changed) { add("switch", v -> changed.set(v.equals("1")), text, on ? "1" : ""); }

    /** Bar from 0 to 100. */
    public void progress(int percent) { add("progress", null, percent, ""); }

    public void space() { add("space", null, "", ""); }

    public void image(Image i) { add("image", null, i.number, ""); }

    /** Elements side by side. */
    public void row(Action elements) throws Exception {
        add("row", null, "", "");
        elements.run();
        add("end", null, "", "");
    }

    public interface Drawing { void draw(Canvas c) throws Exception; }

    public interface Touched { void at(Touch t) throws Exception; }

    /** Free area to draw. width and height are the units used inside it; it fills the width of the screen. */
    public void canvas(int width, int height, Drawing d) throws Exception { canvas(width, height, d, null); }

    public void canvas(int width, int height, Drawing d, Touched t) throws Exception {
        Canvas c = new Canvas(width, height);
        d.draw(c);
        add("canvas", t == null ? null : v -> {
            String[] f = v.split(" ");
            if (f.length == 3) t.at(new Touch(f[0], Double.parseDouble(f[1]), Double.parseDouble(f[2])));
        }, width + " " + height, c.out.toString());
    }
}

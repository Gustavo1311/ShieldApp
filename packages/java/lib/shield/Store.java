package shield;

import java.io.StringReader;
import java.io.StringWriter;
import java.io.IOException;
import java.util.Properties;

/** Small values that stay saved after the program closes. */
public final class Store {
    private static Properties all;

    private Store() {}

    private static Properties all() {
        if (all != null) return all;
        all = new Properties();
        try {
            if (Files.exists("store")) all.load(new StringReader(Files.read("store")));
        } catch (IOException | IllegalArgumentException e) {
            all.clear();
        }
        return all;
    }

    public static synchronized String get(String name, String other) { return all().getProperty(name, other); }

    public static int get(String name, int other) { return (int) get(name, (double) other); }

    public static double get(String name, double other) {
        try {
            return Double.parseDouble(get(name, ""));
        } catch (NumberFormatException e) {
            return other;
        }
    }

    public static boolean get(String name, boolean other) { return get(name, String.valueOf(other)).equals("true"); }

    public static synchronized void set(String name, Object value) {
        all().setProperty(name, String.valueOf(value));
        StringWriter w = new StringWriter();
        try {
            all.store(w, null);
        } catch (IOException e) {
            throw new ShieldException(5, name);
        }
        Files.write("store.new", w.toString());
        Files.move("store.new", "store");
    }
}

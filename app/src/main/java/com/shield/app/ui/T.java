package com.shield.app.ui;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** Interface language. The Portuguese text is the key; assets/en.tsv has the English one. */
public final class T {
    private static final Map<String, String> EN = new HashMap<>();
    private static SharedPreferences prefs;
    private static String lang = "pt";

    private T() {}

    /** upgrading: whoever used the system before languages existed stays in Portuguese. */
    public static void init(Context c, boolean upgrading) {
        prefs = c.getSharedPreferences("ui", Context.MODE_PRIVATE);
        if (EN.isEmpty()) {
            try (BufferedReader r = new BufferedReader(new InputStreamReader(c.getAssets().open("en.tsv"), StandardCharsets.UTF_8))) {
                String l;
                while ((l = r.readLine()) != null) {
                    int tab = l.indexOf('\t');
                    if (tab > 0) EN.put(l.substring(0, tab).replace("\\n", "\n"), l.substring(tab + 1).replace("\\n", "\n"));
                }
            } catch (IOException ignored) {
                // without the table the interface stays in Portuguese
            }
        }
        lang = prefs.getString("lang", upgrading || Locale.getDefault().getLanguage().equals("pt") ? "pt" : "en");
    }

    public static boolean chosen() { return prefs.contains("lang"); }

    public static void set(String l) {
        lang = l;
        prefs.edit().putString("lang", l).apply();
    }

    public static String lang() { return lang; }

    public static Locale locale() { return lang.equals("en") ? Locale.ENGLISH : new Locale("pt", "BR"); }

    public static String t(String pt, Object... args) {
        String s = lang.equals("en") && EN.containsKey(pt) ? EN.get(pt) : pt;
        return args.length == 0 ? s : String.format(s, args);
    }
}

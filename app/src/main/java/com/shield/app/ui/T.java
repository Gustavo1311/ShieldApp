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

/** Interface language. The Portuguese text is the key; the English one comes from the system
 * (/usr/share/shield/i18n/*.tsv: package shield-base and any package with texts of its own), over the copy
 * in assets/en.tsv, which is used until the system starts. */
public final class T {
    private static final Map<String, String> EN = new HashMap<>();
    private static SharedPreferences prefs;
    private static String lang = "pt";
    private static Context app;

    private T() {}

    /** upgrading: whoever used the system before languages existed stays in Portuguese. */
    public static void init(Context c, boolean upgrading) {
        prefs = c.getSharedPreferences("ui", Context.MODE_PRIVATE);
        app = c.getApplicationContext();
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
        applyZone();
    }

    /** The translations of the system, over the ones of the APK (a line of the system wins). */
    public static void system(String tsv) {
        for (String l : tsv.split("\n")) {
            int tab = l.indexOf('\t');
            if (tab > 0 && tab < l.length() - 1) EN.put(l.substring(0, tab).replace("\\n", "\n"), l.substring(tab + 1).replace("\\n", "\n"));
        }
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

    // ---------- region (system-locales): the same for the whole device, even on the lock screen ----------

    /** Time zone, or "" for the one of the phone. */
    public static String zone() { return prefs == null ? "" : prefs.getString("zone", ""); }

    public static void zone(String z) {
        prefs.edit().putString("zone", z == null ? "" : z).apply();
        applyZone();
    }

    /** Applies the time zone to the interface and to the Terminal (the native side reads TZ). */
    public static void applyZone() {
        String z = zone();
        try {
            if (z.isEmpty()) {
                android.system.Os.unsetenv("TZ");
                java.util.TimeZone.setDefault(null);
            } else {
                android.system.Os.setenv("TZ", z, true);
                java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone(z));
            }
        } catch (android.system.ErrnoException ignored) {
            // the interface still follows it
        }
    }

    /** "" follows the phone, "24" or "12". */
    public static String hours() { return prefs == null ? "" : prefs.getString("hours", ""); }

    public static void hours(String h) { prefs.edit().putString("hours", h).apply(); }

    /** Format of the hours, as chosen. */
    public static java.text.DateFormat time(Context c) {
        String h = hours();
        if (h.equals("24")) return new java.text.SimpleDateFormat("HH:mm", locale());
        if (h.equals("12")) return new java.text.SimpleDateFormat("h:mm a", locale());
        return android.text.format.DateFormat.getTimeFormat(c);
    }

    /** 0 follows the language, or java.util.Calendar.SUNDAY / MONDAY. */
    public static int firstDay() { return prefs == null ? 0 : prefs.getInt("firstday", 0); }

    public static void firstDay(int d) { prefs.edit().putInt("firstday", d).apply(); }

    public static int firstDayOfWeek() {
        int d = firstDay();
        return d != 0 ? d : java.util.Calendar.getInstance(locale()).getFirstDayOfWeek();
    }

    /** Country chosen in "Idioma e região" (two letters), or "" to follow the device. */
    public static String region() { return prefs == null ? "" : prefs.getString("region", ""); }

    public static void region(String cc) { prefs.edit().putString("region", cc == null ? "" : cc).apply(); }

    /** Country of the device: the region of the language of Android, else the one of the SIM card. */
    public static String deviceCountry() {
        String cc = android.content.res.Resources.getSystem().getConfiguration().getLocales().get(0).getCountry();
        if ((cc == null || cc.length() != 2) && app != null) {
            android.telephony.TelephonyManager tm = (android.telephony.TelephonyManager) app.getSystemService(Context.TELEPHONY_SERVICE);
            cc = tm == null ? "" : tm.getSimCountryIso();
            if (cc == null || cc.length() != 2) cc = tm == null ? "" : tm.getNetworkCountryIso();
        }
        return cc == null ? "" : cc.toUpperCase(Locale.ROOT);
    }

    /** The country in use: the chosen one or the device's. */
    public static String country() {
        String r = region();
        return r.isEmpty() ? deviceCountry() : r;
    }

    /** Name of a country in the language of the interface. */
    public static String countryName(String cc) {
        String n = new Locale("", cc).getDisplayCountry(locale());
        return n == null || n.isEmpty() || n.equals(cc) ? cc : n;
    }
}

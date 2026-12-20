package com.shield.app.ui;

import android.content.Context;
import android.content.SharedPreferences;

/** Colors and visual preferences. Light/dark palette inspired by Adwaita. */
public final class Theme {
    public static final int[] ACCENTS = {0xFF3584E4, 0xFF2190A4, 0xFF3A944A, 0xFFC88800, 0xFFED5B00, 0xFFE62D42, 0xFFD56199, 0xFF9141AC, 0xFF6F8396};
    public static final String[] ACCENT_NAMES = {"Azul", "Turquesa", "Verde", "Amarelo", "Laranja", "Vermelho", "Rosa", "Roxo", "Ardósia"};
    public static final String[] WALLPAPER_NAMES = {"Aurora", "Oceano", "Duna", "Floresta"};

    public static boolean dark = true;
    public static int accent = ACCENTS[0];
    public static int wallpaper = 0;
    /** Screen upright; otherwise it lies on its side. */
    public static boolean portrait = true;
    /** From 0 to 1, only inside Shield App; negative follows the phone. */
    public static float brightness = -1;
    /** The light sensor chooses the brightness. */
    public static boolean autoBrightness = false;
    /** Size of the text chosen in Settings > Appearance, 1 = normal. */
    public static float textScale = 1f;
    public static final float[] TEXT_SCALES = {0.85f, 1f, 1.15f, 1.3f, 1.5f};
    public static final String[] TEXT_SCALE_NAMES = {"Pequeno", "Padrão", "Grande", "Muito grande", "Enorme"};
    private static float density = 1;
    private static SharedPreferences prefs;

    private Theme() {}

    public static void init(Context c) {
        prefs = c.getSharedPreferences("ui", Context.MODE_PRIVATE);
        density = c.getResources().getDisplayMetrics().density;
        dark = prefs.getBoolean("dark", true);
        accent = ACCENTS[Math.floorMod(prefs.getInt("accent", 0), ACCENTS.length)];
        wallpaper = prefs.getInt("wallpaper", 0);
        portrait = prefs.getBoolean("portrait", true);
        brightness = prefs.getFloat("brightness", -1);
        autoBrightness = prefs.getBoolean("autoBrightness", false);
        textScale = Math.max(0.85f, Math.min(1.5f, prefs.getFloat("textScale", 1f)));
    }

    public static void save() {
        int a = 0;
        for (int i = 0; i < ACCENTS.length; i++) if (ACCENTS[i] == accent) a = i;
        prefs.edit().putBoolean("dark", dark).putInt("accent", a).putInt("wallpaper", wallpaper)
                .putBoolean("portrait", portrait).putFloat("brightness", brightness).putBoolean("autoBrightness", autoBrightness).putFloat("textScale", textScale).apply();
    }

    public static int dp(float v) { return Math.round(v * density); }

    /** A text size in sp grown by the size chosen by the person. */
    public static float sp(float v) { return v * textScale; }

    public static int window() { return dark ? 0xFF222226 : 0xFFFAFAFB; }
    public static int view() { return dark ? 0xFF1D1D20 : 0xFFFFFFFF; }
    public static int sidebar() { return dark ? 0xFF2E2E32 : 0xFFEBEBED; }
    public static int card() { return dark ? 0xFF343438 : 0xFFFFFFFF; }
    public static int popover() { return dark ? 0xFF36363A : 0xFFFFFFFF; }
    public static int fg() { return dark ? 0xFFFFFFFF : 0xFF2E2E33; }
    public static int dim() { return dark ? 0xFFB4B4BA : 0xFF66666E; }
    public static int line() { return dark ? 0x1FFFFFFF : 0x1A000006; }
    public static int button() { return dark ? 0x1FFFFFFF : 0x14000006; }
    public static int danger() { return dark ? 0xFFFF938C : 0xFFC30000; }
    /** Accent color that is readable as text on the current background. */
    public static int accentText() { return mix(accent, dark ? 0xFFFFFFFF : 0xFF000000, dark ? 0.35f : 0.2f); }

    public static int mix(int a, int b, float t) {
        int r = 0xFF;
        for (int s = 16; s >= 0; s -= 8) {
            int x = (a >> s) & 0xff, y = (b >> s) & 0xff;
            r = r << 8 | Math.round(x + (y - x) * t);
        }
        return r;
    }
}

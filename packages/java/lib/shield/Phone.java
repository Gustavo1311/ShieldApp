package shield;

/** The phone. Each one needs its permission, except the battery and notices. */
public final class Phone {
    private Phone() {}

    /** Permission "vibrator". */
    public static void vibrate(int milliseconds) { Link.ask(Link.VIBRATE, String.valueOf(milliseconds)); }

    private static double[] numbers(byte[] b) {
        String[] s = Link.text(b).trim().split("\\s+");
        double[] v = new double[s.length];
        int n = 0;
        for (String x : s) {
            try {
                v[n] = Double.parseDouble(x);
                n++;
            } catch (NumberFormatException e) {
                // the unit
            }
        }
        return java.util.Arrays.copyOf(v, n);
    }

    /** Latitude, longitude and accuracy in meters. Permission "location". */
    public static double[] location() { return numbers(Link.ask(Link.LOCATION, new byte[0][])); }

    /** accel, gyro, light or magnetic. Permission "sensors". */
    public static double[] sensor(String name) { return numbers(Link.ask(Link.SENSOR, name)); }

    /** From 0 to 100. */
    public static int battery() { return (int) numbers(Link.ask(Link.BATTERY, new byte[0][]))[0]; }

    /** Message over any app, at most one every 3 seconds. Good for services. */
    public static void notice(String text) {
        try {
            Link.ask(Link.NOTICE, Start.name + ": " + text);
        } catch (ShieldException e) {
            if (e.code != 11) throw e;
        }
    }

    /** Name of the account. */
    public static String user() { return Start.user; }

    /** "pt" or "en". */
    public static String language() { return Start.english ? "en" : "pt"; }
}

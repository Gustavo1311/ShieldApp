package shield;

/** Internet. Needs the permission "net" and the site allowed in the firewall. */
public final class Net {
    private Net() {}

    public static String get(String url) { return Link.text(bytes(url)); }

    public static byte[] bytes(String url) { return Link.ask(Link.FETCH, url); }

    /** Sends data. type: for example "application/json". */
    public static String post(String url, String type, String data) { return Link.text(Link.ask(Link.FETCH, url, type, data)); }
}

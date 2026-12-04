package shield;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Files. A plain name, such as "notes.txt", is private to the program and needs no permission.
 * A path that starts with "/" or "~/" is a file of the person and needs the permission "files".
 */
public final class Files {
    private Files() {}

    private static String path(String p) { return p.equals("~") ? Start.home : p.startsWith("~/") ? Start.home + p.substring(1) : p; }

    /** Path of a file in the current folder of the Terminal, for names received in "args". */
    public static String here(String name) { return name.startsWith("/") || name.startsWith("~") ? path(name) : Start.folder + "/" + name; }

    public static String read(String name) { return Link.text(bytes(name)); }

    public static byte[] bytes(String name) { return Link.ask(Link.READ, path(name)); }

    public static void write(String name, String text) { write(name, Link.utf(text)); }

    public static void write(String name, byte[] data) { Link.ask(Link.WRITE, Link.utf(path(name)), data, Link.utf("w")); }

    public static void append(String name, String text) { Link.ask(Link.WRITE, path(name), text, "a"); }

    /** Names in a folder; folders end with "/". An empty name is the private folder of the program. */
    public static List<String> list(String folder) {
        List<String> l = new ArrayList<>();
        byte[] d = Link.ask(Link.LIST, path(folder));
        for (int i = 0; i + 4 <= d.length; ) {
            int n = (d[i] & 255) | (d[i + 1] & 255) << 8 | (d[i + 2] & 255) << 16 | (d[i + 3] & 255) << 24;
            l.add(new String(d, i + 4, n, java.nio.charset.StandardCharsets.UTF_8));
            i += 4 + n;
        }
        return l;
    }

    private static String[] stat(String name) {
        try {
            return Link.text(Link.ask(Link.STAT, path(name))).split(" ");
        } catch (ShieldException e) {
            if (e.code == 2 || e.code == 20) return null;
            throw e;
        }
    }

    public static boolean exists(String name) { return stat(name) != null; }

    public static boolean isFolder(String name) {
        String[] s = stat(name);
        return s != null && s[0].equals("1");
    }

    /** In bytes, or -1 if it does not exist. */
    public static long size(String name) {
        String[] s = stat(name);
        return s == null ? -1 : Long.parseLong(s[1]);
    }

    public static void delete(String name) { Link.ask(Link.REMOVE, path(name)); }

    public static void makeFolder(String name) { Link.ask(Link.MKDIR, path(name)); }

    public static void move(String from, String to) { Link.ask(Link.RENAME, path(from), path(to)); }

    /** File from the "assets" folder of the project. */
    public static byte[] asset(String name) {
        try (InputStream in = Files.class.getClassLoader().getResourceAsStream(name)) {
            if (in == null) throw new ShieldException(2, "assets/" + name);
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] b = new byte[16384];
            for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n);
            return o.toByteArray();
        } catch (IOException e) {
            throw new ShieldException(5, name);
        }
    }
}

import com.shield.app.hal.Download;

import java.io.*;
import java.net.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;

/** hdownload against a local Tor (SOCKS) and site that behave badly. */
public class DownloadTest {
    static byte[] file = new byte[6_000_000];
    static volatile String mode = "";
    static final Set<String> names = Collections.synchronizedSet(new HashSet<>()), paths = Collections.synchronizedSet(new HashSet<>());
    static final List<String> requests = Collections.synchronizedList(new ArrayList<>());
    static final AtomicInteger drops = new AtomicInteger();
    static final AtomicLong sent = new AtomicLong();
    static int fails;

    static void check(boolean ok, String name) {
        System.out.println((ok ? "ok    " : "FAILED ") + name);
        if (!ok) fails++;
    }

    static String line(InputStream i) throws IOException {
        StringBuilder s = new StringBuilder();
        for (int b; (b = i.read()) != '\n'; ) {
            if (b < 0) throw new EOFException();
            if (b != '\r') s.append((char) b);
        }
        return s.toString();
    }

    static void serve(Socket s) {
        try (s) {
            DataInputStream i = new DataInputStream(new BufferedInputStream(s.getInputStream()));
            OutputStream o = s.getOutputStream();
            i.readFully(new byte[3]);
            o.write(new byte[] {5, 2});
            i.read();
            byte[] u = new byte[i.read()];
            i.readFully(u);
            i.readFully(new byte[i.read()]);
            paths.add(new String(u));
            o.write(new byte[] {1, 0});
            i.readFully(new byte[4]);
            byte[] h = new byte[i.read()];
            i.readFully(h);
            names.add(new String(h));
            i.readShort();
            o.write(new byte[] {5, 0, 0, 1, 0, 0, 0, 0, 0, 0});
            String first = line(i), range = "", all = first;
            for (String l; !(l = line(i)).isEmpty(); all += "\n" + l) if (l.startsWith("Range: bytes=")) range = l.substring(13);
            requests.add(all);
            String m = mode;
            if (m.equals("redirect")) { o.write("HTTP/1.1 302 x\r\nLocation: /other?x=1\r\n\r\n".getBytes()); return; }
            if (m.equals("404")) { o.write("HTTP/1.1 404 x\r\n\r\n".getBytes()); return; }
            if (m.equals("exit") && paths.size() < 3) { o.write("HTTP/1.1 403 x\r\n\r\n".getBytes()); return; }
            if (m.equals("chunked")) {
                o.write("HTTP/1.1 200 x\r\nTransfer-Encoding: chunked\r\n\r\n5\r\nhello\r\n6;a=b\r\n world\r\n0\r\n\r\n".getBytes());
                return;
            }
            if (m.equals("plain")) {
                o.write(("HTTP/1.1 200 x\r\nContent-Length: " + file.length + "\r\n\r\n").getBytes());
                o.write(file);
                return;
            }
            if (m.equals("short")) { o.write("HTTP/1.1 200 x\r\nContent-Length: 100\r\n\r\nabc".getBytes()); return; }
            if (m.equals("empty")) { o.write("HTTP/1.1 416 x\r\nContent-Range: bytes */0\r\n\r\n".getBytes()); return; }
            String[] r = range.split("-");
            int a = Integer.parseInt(r[0]), b = r.length > 1 ? Integer.parseInt(r[1]) + 1 : file.length;
            o.write(("HTTP/1.1 206 x\r\nETag: \"" + (m.equals("changed") && a > 0 ? "2" : "1") + "\"\r\nContent-Range: bytes " + a + "-" + (b - 1) + "/" + file.length + "\r\n\r\n").getBytes());
            boolean drop = m.equals("drops") && drops.getAndIncrement() % 2 == 0;
            for (int p = a; p < b; p += 20000) {
                if (drop && p > a + 300000) return;
                int n = Math.min(20000, b - p);
                o.write(file, p, n);
                sent.addAndGet(n);
                Thread.sleep(m.equals("slow") ? 20 : 1);
            }
        } catch (Exception ignored) {
        }
    }

    static Path path;
    static int port;

    static String get(Download.Step step) throws IOException {
        requests.clear();
        paths.clear();
        sent.set(0);
        try (FileChannel c = FileChannel.open(path, StandardOpenOption.READ, StandardOpenOption.WRITE, StandardOpenOption.CREATE)) {
            return Download.get("http://abc.onion/a b/ç?x=1#f", c, c, port, step);
        }
    }

    static String fresh(String m) throws IOException {
        mode = m;
        Files.deleteIfExists(path);
        return get((d, t) -> true);
    }

    static boolean same() throws IOException { return Arrays.equals(Files.readAllBytes(path), file); }

    public static void main(String[] a) throws Exception {
        new Random(1).nextBytes(file);
        path = Files.createTempDirectory("hd").resolve("f.part");
        ServerSocket ss = new ServerSocket(0, 50, InetAddress.getByAddress(new byte[] {127, 0, 0, 1}));
        port = ss.getLocalPort();
        Thread t = new Thread(() -> {
            for (;;) try {
                Socket s = ss.accept();
                new Thread(() -> serve(s)).start();
            } catch (IOException e) {
                return;
            }
        });
        t.setDaemon(true);
        t.start();

        check(fresh("").equals("ok") && same(), "downloads in parts");
        check(paths.size() == 4 && requests.size() >= 4, "each part has its own path in Tor " + paths.size());
        check(names.equals(Set.of("abc.onion")), "Tor resolves the name");
        String q = requests.get(0);
        check(q.startsWith("GET /a%20b/%C3%A7?x=1 HTTP/1.1\nHost: abc.onion\n") && q.contains("Firefox/") && !q.contains("Cookie") && !q.contains("Referer") && !q.contains("Java"), "the request says nothing about the phone");
        check(fresh("drops").equals("ok") && same(), "dropped connections are resumed");
        check(fresh("changed").equals("ok") && same(), "pieces of another version are not mixed");
        check(fresh("plain").equals("ok") && same(), "server without pieces");
        check(fresh("chunked").equals("ok") && Files.readString(path).equals("hello world"), "unknown size");
        check(fresh("empty").equals("ok") && Files.size(path) == 0, "empty file");
        check(fresh("exit").equals("ok") && same(), "another exit when the site refuses one");
        check(fresh("404").equals("http 404"), "error of the site");
        check(fresh("redirect").equals("redirect http://abc.onion/other?x=1"), "redirects are returned, not followed");

        mode = "slow";
        Files.deleteIfExists(path);
        long[] last = {0};
        String r = get((d, n) -> {
            last[0] = d;
            return d < 2_000_000;
        });
        check(r.equals("cancelled") && Files.size(path) > file.length, "cancelling keeps what was downloaded");
        mode = "";
        long[] start = {-1};
        r = get((d, n) -> {
            if (start[0] < 0 && n > 0) start[0] = d;
            return true;
        });
        check(r.equals("ok") && same() && start[0] >= last[0], "continues from where it stopped " + start[0]);
        Files.write(path, new byte[file.length + 50]);
        check(get((d, n) -> true).equals("ok") && same(), "leftovers of something else are ignored");
        long t0 = System.nanoTime();
        check(fresh("short").equals("net") && System.nanoTime() - t0 < 60e9, "an incomplete file is never accepted");
        ss.close();
        check(get((d, n) -> System.nanoTime() - t0 < 60e9).equals("net"), "without Tor it fails instead of connecting directly");
        System.exit(fails == 0 ? 0 : 1);
    }
}

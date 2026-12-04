package com.shield.app.hal;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.BufferedInputStream;
import java.math.BigInteger;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.Socket;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.cert.CertPathValidatorException;
import java.security.cert.CertificateException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLPeerUnverifiedException;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * The engine of hdownload. Several connections fetch the same file, each one through its own path in Tor; one that
 * ends takes half of what is missing from the slowest. With Tor, names are never resolved by the phone.
 */
public final class Download {
    /** Called by the thread that asked for the download. Returning false cancels it. */
    public interface Step { boolean go(long done, long total); }

    private static final int WORKERS = 4, SMALL = 256 * 1024, TRIES = 6;
    /** The same as Tor Browser, so this download looks like any other. */
    private static final String AGENT = "Mozilla/5.0 (Windows NT 10.0; rv:140.0) Gecko/20100101 Firefox/140.0";
    private static final Pattern ADDRESS = Pattern.compile("(https?)://([A-Za-z0-9._-]+)(?::(\\d{1,5}))?([/?][^#]*)?(?:#.*)?", Pattern.DOTALL);

    private static final class Part {
        long pos;
        long end;
        boolean taken;

        Part(long pos, long end) {
            this.pos = pos;
            this.end = end;
        }
    }

    private final String url, host, path;
    private final int port, socks;
    private final boolean alone;  // a single connection, for sites whose servers do not agree on the file
    private final SSLSocketFactory ssl;  // a new one each time: sites cannot link two downloads by their TLS session
    private final FileChannel in, out;
    private final SecureRandom random = new SecureRandom();

    // guarded by this
    private final List<Part> parts = new ArrayList<>();
    private final List<Link> links = new ArrayList<>();
    private long total = -1, single;
    private int running, mixed;
    private String tag = "", result;
    private boolean split;

    private Download(String url, FileChannel in, FileChannel out, int socks, boolean alone) throws GeneralSecurityException {
        Matcher m = ADDRESS.matcher(url);
        if (!m.matches()) throw new GeneralSecurityException("address");
        boolean tls = m.group(1).equals("https");
        this.url = url;
        this.in = in;
        this.out = out;
        this.socks = socks;
        this.alone = alone;
        host = m.group(2).toLowerCase(Locale.ROOT);
        port = m.group(3) != null ? Integer.parseInt(m.group(3)) : tls ? 443 : 80;
        path = clean(m.group(4));
        if (tls) {
            SSLContext c = SSLContext.getInstance("TLS");
            c.init(null, null, null);
            ssl = c.getSocketFactory();
        } else ssl = null;
    }

    private static String clean(String p) {
        if (p == null) return "/";
        StringBuilder s = new StringBuilder(p.startsWith("?") ? "/" : "");
        for (byte b : p.getBytes(StandardCharsets.UTF_8)) {
            if (b > 0x20 && b < 0x7f && b != '"' && b != '<' && b != '>') s.append((char) b);
            else s.append(String.format("%%%02X", b & 0xff));
        }
        return s.toString();
    }

    /**
     * Downloads url. The channels are of the same file, which keeps what is missing after the end until it is complete.
     * socks is the port of Tor, or 0 to connect directly.
     * Answers: ok, redirect (and the address), http (and the code), tls, net, disk, address, cancelled.
     */
    public static String get(String url, FileChannel in, FileChannel out, int socks, Step step) {
        try {
            String r = new Download(url, in, out, socks, false).run(step);
            return r.equals("mixed") ? new Download(url, in, out, socks, true).run(step) : r;
        } catch (GeneralSecurityException e) {
            return "address";
        }
    }

    private String run(Step step) {
        start(this::first);
        long saved = System.nanoTime();
        for (;;) {
            long d, t;
            synchronized (this) {
                if (over()) break;
                try {
                    wait(200);
                } catch (InterruptedException e) {
                    finish("cancelled");
                }
                if (over()) break;
                d = done();
                t = total;
            }
            if (!step.go(d, t)) finish("cancelled");
            if (System.nanoTime() - saved > 2_000_000_000L) {
                save();
                saved = System.nanoTime();
            }
        }
        boolean complete;
        synchronized (this) {
            complete = result == null && split && done() == total;
            finish(complete ? "ok" : "net");
        }
        if (complete) {
            try {
                out.truncate(total);
            } catch (IOException e) {
                return "disk";
            }
            step.go(total, total);
        } else save();
        return result;
    }

    private boolean over() { return result != null || running == 0 || (split && done() == total); }

    private long done() {
        if (!split) return single;
        long n = total;
        for (Part p : parts) n -= p.end - p.pos;
        return n;
    }

    /** The first answer counts. Closing the connections wakes up whoever is waiting for them. */
    private synchronized void finish(String r) {
        if (result == null) result = r;
        for (Link l : new ArrayList<>(links)) l.close();
        notifyAll();
    }

    private synchronized boolean stopped() { return result != null; }

    private synchronized void start(Runnable r) {
        running++;
        Thread t = new Thread(() -> {
            try {
                r.run();
            } finally {
                synchronized (this) {
                    running--;
                    notifyAll();
                }
            }
        }, "hdownload");
        t.setDaemon(true);
        t.start();
    }

    private String identity() { return new BigInteger(120, random).toString(36); }

    private void rest(int fails) {
        long end = System.nanoTime() + Math.min(16, 1L << fails) * 500_000_000L;
        synchronized (this) {
            for (long left; result == null && (left = (end - System.nanoTime()) / 1_000_000) > 0; ) {
                try {
                    wait(left);
                } catch (InterruptedException e) {
                    return;
                }
            }
        }
    }

    // ---------------- first answer ----------------

    private void first() {
        for (int i = 1; !stopped(); i++) {
            Link l = null;
            try {
                l = new Link(identity(), 0, 0);
                // some sites refuse a few exits of Tor: tries others before giving up
                if (socks > 0 && i < 4 && (l.code == 403 || l.code == 429 || l.code == 503)) throw new IOException("refused");
                if (l.code == 206) {
                    Matcher m = Pattern.compile("bytes 0-\\d+/(\\d+)").matcher(l.get("content-range"));
                    if (!m.matches()) throw new IOException("range");
                    divide(l, Long.parseLong(m.group(1)));
                    return;
                }
                if (l.code == 200) whole(l);
                else if (l.code == 416 && l.get("content-range").equals("bytes */0")) {
                    out.truncate(0);
                    finish("ok");
                } else if (l.code / 100 == 3 && !l.get("location").isEmpty()) finish("redirect " + new URL(new URL(url), l.get("location")));
                else finish("http " + l.code);
                return;
            } catch (DiskException e) {
                finish("disk");
            } catch (IOException | NumberFormatException e) {
                if (badCertificate(e)) finish("tls");
                if (i >= TRIES) return;
                rest(i);
            } finally {
                if (l != null && !split) l.close();
            }
        }
    }

    private static boolean badCertificate(Throwable e) {
        for (; e != null; e = e.getCause())
            if (e instanceof CertificateException || e instanceof CertPathValidatorException || e instanceof SSLPeerUnverifiedException) return true;
        return false;
    }

    /** The server does not send pieces: one connection, from the start. */
    private void whole(Link l) throws IOException {
        long size = l.get("content-length").isEmpty() || l.chunked ? -1 : Long.parseLong(l.get("content-length")), pos = 0;
        synchronized (this) {
            total = size;
            single = 0;
        }
        byte[] b = new byte[65536];
        for (int n; pos != size && (n = l.body.read(b)) >= 0; ) {
            write(b, n, pos);
            pos += n;
            synchronized (this) { single = pos; }
            if (stopped()) return;
        }
        if (size >= 0 && pos != size) throw new EOFException();
        out.truncate(pos);
        finish("ok");
    }

    private void divide(Link l, long size) throws IOException {
        Part mine = null;
        List<Part> old = null;
        synchronized (this) {
            total = size;
            tag = l.tag();
            old = alone ? null : load();
            if (old != null) parts.addAll(old);
            else {
                mine = new Part(0, size);
                mine.taken = true;
                parts.add(mine);
            }
            split = true;
        }
        if (old != null) l.close();
        for (int i = 1; i < WORKERS && !alone; i++) start(() -> work(null, null));
        work(old != null ? null : l, mine);
    }

    // ---------------- parts ----------------

    private synchronized Part take() {
        Part big = null;
        for (Part p : parts) {
            if (p.pos >= p.end) continue;
            if (!p.taken) {
                p.taken = true;
                return p;
            }
            if (big == null || p.end - p.pos > big.end - big.pos) big = p;
        }
        if (big == null || big.end - big.pos < 2 * SMALL) return null;
        Part n = new Part(big.pos + (big.end - big.pos) / 2, big.end);
        n.taken = true;
        big.end = n.pos;
        parts.add(n);
        return n;
    }

    private void work(Link l, Part p) {
        byte[] b = new byte[65536];
        String id = l != null ? l.id : identity();
        int fails = 0;
        while (!stopped()) {
            if (p == null && (p = take()) == null) break;
            try {
                if (l == null) {
                    long from, to;
                    synchronized (this) {
                        from = p.pos;
                        to = p.end;
                    }
                    l = new Link(id, from, to);
                    if (l.code != 206) throw new IOException("refused");
                    if (!l.get("content-range").startsWith("bytes " + from + "-") || !l.get("content-range").endsWith("/" + total) || !l.tag().equals(tag)) {
                        synchronized (this) {
                            if (++mixed > 2) finish(alone ? "net" : "mixed");
                        }
                        throw new IOException("different file");
                    }
                }
                for (;;) {
                    long at;
                    synchronized (this) {
                        if (p.pos >= p.end) break;  // the end gets closer when another connection takes a half
                        at = p.pos;
                    }
                    int n = l.body.read(b);
                    if (n < 0) throw new EOFException();
                    synchronized (this) { n = (int) Math.min(n, Math.max(0, p.end - at)); }
                    write(b, n, at);
                    synchronized (this) { p.pos = Math.min(p.end, at + n); }
                    fails = 0;
                }
                p = null;
            } catch (DiskException e) {
                finish("disk");
            } catch (IOException e) {
                if (++fails >= TRIES) break;
                id = identity();  // another path
                if (l != null) l.close();
                l = null;
                rest(fails);
                continue;
            }
            if (l != null) l.close();
            l = null;
        }
        if (l != null) l.close();
        if (p != null) synchronized (this) { p.taken = false; }
    }

    private static final class DiskException extends IOException {}

    private void write(byte[] b, int n, long at) throws DiskException {
        ByteBuffer d = ByteBuffer.wrap(b, 0, n);
        try {
            while (d.hasRemaining()) at += out.write(d, at);
        } catch (IOException e) {
            throw new DiskException();
        }
    }

    // ---------------- what is missing, written after the end of the file ----------------

    private void save() {
        StringBuilder s = new StringBuilder("SHIELD-HD1");
        long at;
        synchronized (this) {
            if (!split || tag.isEmpty()) return;
            at = total;
            s.append(' ').append(total).append(' ').append(tag);
            for (Part p : parts) if (p.pos < p.end) s.append(' ').append(p.pos).append(' ').append(p.end);
        }
        byte[] b = s.append('\n').toString().getBytes(StandardCharsets.US_ASCII);
        try {
            write(b, b.length, at);
            out.truncate(at + b.length);
        } catch (IOException ignored) {
            // only the chance to continue later is lost
        }
    }

    private List<Part> load() {
        try {
            long n = in.size() - total;
            if (tag.isEmpty() || n <= 0 || n > 65536) return null;
            ByteBuffer b = ByteBuffer.allocate((int) n);
            while (b.hasRemaining() && in.read(b, total + b.position()) > 0) { /* reads everything */ }
            String s = new String(b.array(), StandardCharsets.US_ASCII);
            String[] w = s.trim().split(" ");
            if (!s.endsWith("\n") || w.length < 3 || w.length % 2 == 0 || !w[0].equals("SHIELD-HD1") || !w[1].equals("" + total) || !w[2].equals(tag)) return null;
            List<Part> r = new ArrayList<>();
            for (int i = 3; i < w.length; i += 2) {
                Part p = new Part(Long.parseLong(w[i]), Long.parseLong(w[i + 1]));
                if (p.pos < 0 || p.pos >= p.end || p.end > total) return null;
                r.add(p);
            }
            return r;
        } catch (IOException | NumberFormatException e) {
            return null;
        }
    }

    // ---------------- connection ----------------

    private final class Link implements Closeable {
        private final Socket raw = new Socket(Proxy.NO_PROXY);
        private final String id;
        private final Map<String, String> head = new HashMap<>();
        private InputStream body;
        private int code;
        private boolean chunked;

        /** Asks for the bytes from "from" until before "to" (0 = until the end). */
        Link(String id, long from, long to) throws IOException {
            this.id = id;
            synchronized (Download.this) {
                if (result != null) throw new IOException("cancelled");
                links.add(this);
            }
            try {
                connect(id, from, to);
            } catch (IOException | RuntimeException e) {
                close();
                throw e instanceof IOException ? (IOException) e : new IOException(e);
            }
        }

        private void connect(String id, long from, long to) throws IOException {
            raw.setSoTimeout(60000);
            if (socks > 0) {
                raw.connect(new InetSocketAddress(InetAddress.getByAddress(new byte[] {127, 0, 0, 1}), socks), 10000);
                tunnel(id);
            } else raw.connect(new InetSocketAddress(host, port), 20000);
            Socket s = raw;
            if (ssl != null) {
                SSLSocket t = (SSLSocket) ssl.createSocket(raw, host, port, true);
                SSLParameters p = t.getSSLParameters();
                p.setEndpointIdentificationAlgorithm("HTTPS");  // the certificate has to belong to this site
                t.setSSLParameters(p);
                t.startHandshake();
                s = t;
            }
            String q = "GET " + path + " HTTP/1.1\r\nHost: " + host + (port == (ssl != null ? 443 : 80) ? "" : ":" + port)
                    + "\r\nUser-Agent: " + AGENT + "\r\nAccept: text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8"
                    + "\r\nAccept-Language: en-US,en;q=0.5\r\nAccept-Encoding: identity\r\nConnection: keep-alive"
                    + "\r\nRange: bytes=" + from + "-" + (to > 0 ? to - 1 : "") + "\r\n\r\n";
            s.getOutputStream().write(q.getBytes(StandardCharsets.US_ASCII));
            s.getOutputStream().flush();
            body = new BufferedInputStream(s.getInputStream(), 65536);
            do {
                head.clear();
                String[] w = line(body).split(" ", 3);
                if (w.length < 2 || !w[0].startsWith("HTTP/1.") || !w[1].matches("\\d{3}")) throw new IOException("answer");
                code = Integer.parseInt(w[1]);
                for (String h; !(h = line(body)).isEmpty(); ) {
                    int c = h.indexOf(':');
                    if (head.size() > 200) throw new IOException("answer");
                    if (c > 0) head.put(h.substring(0, c).trim().toLowerCase(Locale.ROOT), h.substring(c + 1).trim());
                }
            } while (code / 100 == 1);
            chunked = get("transfer-encoding").toLowerCase(Locale.ROOT).contains("chunked");
            if (chunked) body = new Chunks(body);
        }

        /** SOCKS5. Tor resolves the name, and uses a different path for each identity. */
        private void tunnel(String id) throws IOException {
            InputStream i = raw.getInputStream();
            byte[] u = id.getBytes(StandardCharsets.US_ASCII), h = host.getBytes(StandardCharsets.US_ASCII);
            if (h.length > 255) throw new IOException("address");
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            raw.getOutputStream().write(new byte[] {5, 1, 2});
            if (next(i) != 5 || next(i) != 2) throw new IOException("socks");
            o.write(1);
            o.write(u.length);
            o.write(u);
            o.write(u.length);
            o.write(u);
            raw.getOutputStream().write(o.toByteArray());
            next(i);
            if (next(i) != 0) throw new IOException("socks");
            o.reset();
            o.write(new byte[] {5, 1, 0, 3, (byte) h.length});
            o.write(h);
            o.write(port >> 8);
            o.write(port);
            raw.getOutputStream().write(o.toByteArray());
            next(i);
            if (next(i) != 0) throw new IOException("socks");
            next(i);
            int type = next(i);
            for (int n = (type == 1 ? 4 : type == 4 ? 16 : next(i)) + 2; n > 0; n--) next(i);
        }

        String get(String name) { return head.getOrDefault(name, ""); }

        /** Identifies this version of the file without storing anything the site sent. */
        String tag() {
            String v = get("etag") + get("last-modified");
            if (v.isEmpty()) return "";
            try {
                return new BigInteger(1, MessageDigest.getInstance("SHA-256").digest(v.getBytes(StandardCharsets.UTF_8))).toString(16);
            } catch (GeneralSecurityException e) {
                return "";
            }
        }

        @Override
        public void close() {
            synchronized (Download.this) { links.remove(this); }
            try {
                raw.close();
            } catch (IOException ignored) {
                // already closed
            }
        }
    }

    private static int next(InputStream i) throws IOException {
        int b = i.read();
        if (b < 0) throw new EOFException();
        return b;
    }

    private static String line(InputStream i) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (int b; (b = next(i)) != '\n'; ) {
            o.write(b);
            if (o.size() > 16384) throw new IOException("answer");
        }
        return new String(o.toByteArray(), StandardCharsets.UTF_8).trim();
    }

    private static final class Chunks extends InputStream {
        private final InputStream i;
        private long left;
        private boolean open, end;

        Chunks(InputStream i) { this.i = i; }

        @Override
        public int read() throws IOException {
            byte[] b = new byte[1];
            return read(b, 0, 1) < 0 ? -1 : b[0] & 0xff;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (end) return -1;
            if (left == 0) {
                if (open) line(i);  // end of the previous one
                open = true;
                try {
                    left = Long.parseLong(line(i).split(";")[0].trim(), 16);
                } catch (NumberFormatException e) {
                    throw new IOException(e);
                }
                if (left <= 0) {
                    end = true;
                    return -1;
                }
            }
            int n = i.read(b, off, (int) Math.min(len, left));
            if (n < 0) throw new EOFException();
            left -= n;
            return n;
        }
    }
}

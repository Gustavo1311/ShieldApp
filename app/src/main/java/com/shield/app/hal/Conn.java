package com.shield.app.hal;

import android.os.ParcelFileDescriptor;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NoRouteToHostException;
import java.net.Proxy;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.cert.CertPathValidatorException;
import java.security.cert.CertificateException;
import java.util.LinkedHashMap;
import java.util.Map;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLPeerUnverifiedException;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * Connections of the browser Véu. The HTTP is written in C++ in the system; here only the path (Tor's SOCKS5 or
 * direct) and the TLS of Android, which checks that the certificate belongs to the site. The system gets one end
 * of a local socket, and two threads copy the bytes between it and the site.
 */
public final class Conn {
    private Conn() {}

    // errors, as the system's negative errno
    private static final int EIO = -5, ENOENT = -2, ECONNREFUSED = -111, ETIMEDOUT = -110, ENETUNREACH = -101, EINVAL = -22, EBADCERT = -129;

    // one TLS context per isolation key (site and identity): two sites cannot link a visit by the TLS session
    private static final Map<String, SSLSocketFactory> contexts = new LinkedHashMap<String, SSLSocketFactory>(16, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, SSLSocketFactory> e) { return size() > 32; }
    };

    private static SSLSocketFactory context(String isolation) throws GeneralSecurityException {
        synchronized (contexts) {
            SSLSocketFactory f = contexts.get(isolation);
            if (f == null) {
                SSLContext c = SSLContext.getInstance("TLS");
                c.init(null, null, null);
                contexts.put(isolation, f = c.getSocketFactory());
            }
            return f;
        }
    }

    /** Opens host:port (through Tor when socks > 0) and joins it to the local socket fd. Answers 0 or -errno. */
    public static int open(String host, int port, boolean tls, int socks, String isolation, int fd) {
        ParcelFileDescriptor local = ParcelFileDescriptor.adoptFd(fd);
        if (host == null || host.isEmpty() || host.length() > 255 || port <= 0 || port > 65535 || !host.matches("[A-Za-z0-9.-]+|\\[[0-9A-Fa-f:]+\\]")) {
            quiet(local);
            return EINVAL;
        }
        Socket raw = new Socket(Proxy.NO_PROXY);
        Socket s = raw;
        try {
            raw.setSoTimeout(60000);
            raw.setTcpNoDelay(true);
            if (socks > 0) {
                raw.connect(new InetSocketAddress(InetAddress.getByAddress(new byte[] {127, 0, 0, 1}), socks), 10000);
                tunnel(raw, host, port, isolation);
            } else if (isolation != null && isolation.endsWith("|doh"))  // DNS seguro: the name by DNS over HTTPS, never by the network's DNS
                raw.connect(new InetSocketAddress(secureResolve(host), port), 20000);
            else raw.connect(new InetSocketAddress(host, port), 20000);
            if (tls) {
                SSLSocket t = (SSLSocket) context(isolation).createSocket(raw, host, port, true);
                SSLParameters p = t.getSSLParameters();
                p.setEndpointIdentificationAlgorithm("HTTPS");  // the certificate has to belong to this site
                t.setSSLParameters(p);
                t.startHandshake();
                s = t;
            }
            raw.setSoTimeout(0);
        } catch (IOException | GeneralSecurityException | RuntimeException e) {
            quiet(raw);
            quiet(local);
            return code(e);
        }
        pump(s, local);
        return 0;
    }

    // ---------------- DNS seguro: DNS over HTTPS ----------------
    // The servers are reached by their IP address (no DNS to find them), and their certificate has to be for it.
    // The answer is in JSON; the TLS of the site still checks its own name (SNI and certificate), not the address.
    private static final String[] DOH = {"https://1.1.1.1/dns-query?type=%s&name=", "https://8.8.8.8/resolve?type=%s&name="};
    private static final Map<String, Object[]> resolved = new LinkedHashMap<String, Object[]>(16, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Object[]> e) { return size() > 200; }
    };

    static InetAddress secureResolve(String host) throws IOException {
        if (host.startsWith("[") || host.matches("[0-9.]+")) return InetAddress.getByName(host.replace("[", "").replace("]", ""));  // already an address
        String key = host.toLowerCase(java.util.Locale.ROOT);
        synchronized (resolved) {
            Object[] c = resolved.get(key);
            if (c != null && System.currentTimeMillis() < (long) c[1]) return (InetAddress) c[0];
        }
        for (String type : new String[] {"A", "AAAA"}) {
            for (String server : DOH) {
                InetAddress a;
                try {
                    a = askDoh(String.format(server, type) + java.net.URLEncoder.encode(key, "UTF-8"), type.equals("A") ? 1 : 28);
                } catch (IOException | RuntimeException e) {
                    continue;  // the next server
                }
                if (a == null) break;  // the server answered: no address of this type
                synchronized (resolved) {
                    resolved.put(key, new Object[] {a, System.currentTimeMillis() + 300_000});
                }
                return a;
            }
        }
        throw new UnknownHostException(host);
    }

    private static InetAddress askDoh(String url, int type) throws IOException {
        javax.net.ssl.HttpsURLConnection h = (javax.net.ssl.HttpsURLConnection) new java.net.URL(url).openConnection(Proxy.NO_PROXY);
        try {
            h.setConnectTimeout(10000);
            h.setReadTimeout(10000);
            h.setUseCaches(false);
            h.setRequestProperty("Accept", "application/dns-json");
            if (h.getResponseCode() != 200) throw new IOException("doh " + h.getResponseCode());
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (InputStream in = h.getInputStream()) {
                byte[] buf = new byte[4096];
                for (int n; (n = in.read(buf)) > 0 && out.size() < 65536; ) out.write(buf, 0, n);
            }
            org.json.JSONObject o = new org.json.JSONObject(new String(out.toByteArray(), StandardCharsets.UTF_8));
            org.json.JSONArray answers = o.optJSONArray("Answer");
            for (int i = 0; answers != null && i < answers.length(); i++) {
                org.json.JSONObject r = answers.getJSONObject(i);
                if (r.optInt("type") != type) continue;  // CNAMEs come first: the address is after them
                String ip = r.optString("data");
                if (type == 1 ? ip.matches("[0-9.]+") : ip.matches("[0-9A-Fa-f:]+")) return InetAddress.getByName(ip);
            }
            return null;
        } catch (org.json.JSONException e) {
            throw new IOException(e);
        } finally {
            h.disconnect();
        }
    }

    private static int code(Throwable e) {
        for (Throwable c = e; c != null; c = c.getCause()) {
            if (c instanceof CertificateException || c instanceof CertPathValidatorException || c instanceof SSLPeerUnverifiedException) return EBADCERT;
        }
        if (e instanceof SSLException) return EBADCERT;
        if (e instanceof SocketTimeoutException) return ETIMEDOUT;
        if (e instanceof UnknownHostException) return ENOENT;
        if (e instanceof ConnectException) return ECONNREFUSED;
        if (e instanceof SocksException) return ((SocksException) e).code;
        if (e instanceof NoRouteToHostException) return ENETUNREACH;
        return EIO;
    }

    private static final class SocksException extends IOException {
        final int code;
        SocksException(int reply) {
            super("socks " + reply);
            // 4: host unreachable, 5: refused, 6: TTL expired (Tor: the site did not answer)
            code = reply == 5 ? ECONNREFUSED : reply == 6 ? ETIMEDOUT : reply == 4 ? ENOENT : ENETUNREACH;
        }
    }

    /** SOCKS5 with user and password: Tor resolves the name and uses a different path for each isolation key. */
    private static void tunnel(Socket raw, String host, int port, String isolation) throws IOException {
        InputStream i = raw.getInputStream();
        OutputStream w = raw.getOutputStream();
        byte[] u = isolation.getBytes(StandardCharsets.UTF_8), h = host.getBytes(StandardCharsets.US_ASCII);
        if (u.length == 0 || u.length > 255) u = "veu".getBytes(StandardCharsets.US_ASCII);
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        w.write(new byte[] {5, 1, 2});
        if (next(i) != 5 || next(i) != 2) throw new SocksException(1);
        o.write(1);
        o.write(u.length);
        o.write(u);
        o.write(u.length);
        o.write(u);
        w.write(o.toByteArray());
        next(i);
        if (next(i) != 0) throw new SocksException(1);
        o.reset();
        o.write(new byte[] {5, 1, 0, 3, (byte) h.length});
        o.write(h);
        o.write(port >> 8);
        o.write(port);
        w.write(o.toByteArray());
        next(i);
        int reply = next(i);
        if (reply != 0) throw new SocksException(reply);
        next(i);
        int type = next(i);
        for (int n = (type == 1 ? 4 : type == 4 ? 16 : next(i)) + 2; n > 0; n--) next(i);
    }

    private static int next(InputStream i) throws IOException {
        int b = i.read();
        if (b < 0) throw new EOFException();
        return b;
    }

    /** Two threads: site to system and system to site. When either side ends, both are closed. */
    private static void pump(Socket s, ParcelFileDescriptor local) {
        Runnable end = () -> {
            quiet(s);
            quiet(local);
        };
        Thread down = new Thread(() -> {
            byte[] b = new byte[32768];
            try (FileOutputStream out = new FileOutputStream(local.getFileDescriptor())) {
                InputStream in = s.getInputStream();
                for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n);
            } catch (IOException ignored) {
                // the site or the system closed the connection
            } finally {
                end.run();
            }
        }, "veu-down");
        Thread up = new Thread(() -> {
            byte[] b = new byte[16384];
            try (FileInputStream in = new FileInputStream(local.getFileDescriptor())) {
                OutputStream out = s.getOutputStream();
                for (int n; (n = in.read(b)) > 0; ) {
                    out.write(b, 0, n);
                    out.flush();
                }
            } catch (IOException ignored) {
                // closed
            } finally {
                end.run();
            }
        }, "veu-up");
        down.setDaemon(true);
        up.setDaemon(true);
        down.start();
        up.start();
    }

    private static void quiet(java.io.Closeable c) {
        try {
            c.close();
        } catch (IOException ignored) {
            // already closed
        }
    }
}

package com.shield.app.hal;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.MalformedURLException;
import java.net.URL;
import java.net.URLConnection;
import java.net.URLStreamHandler;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Inside the isolated process: receives a program through the channel with the kernel and runs it.
 * Nothing comes from files, so the process does not need to reach any.
 */
public final class Isolate {
    public interface Loader { ClassLoader load(byte[] code, ClassLoader parent) throws Exception; }

    private Isolate() {}

    /** The channel starts with the name of the main class, the code and a zip with the other files of the program. */
    public static void serve(InputStream channel, OutputStream out, Loader l) throws Exception {
        DataInputStream in = new DataInputStream(new BufferedInputStream(channel, 65536));
        String main = new String(chunk(in), StandardCharsets.UTF_8);
        byte[] code = chunk(in);
        if (code.length > 2 && code[0] == 0x1f && code[1] == (byte) 0x8b) code = all(new GZIPInputStream(new ByteArrayInputStream(code)));
        l.load(code, new Files(chunk(in))).loadClass(main).getMethod("main", InputStream.class, OutputStream.class).invoke(null, in, out);
    }

    private static byte[] chunk(DataInputStream in) throws IOException {
        byte[] b = new byte[Integer.reverseBytes(in.readInt())];
        in.readFully(b);
        return b;
    }

    private static byte[] all(InputStream in) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] b = new byte[16384];
        for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n);
        return o.toByteArray();
    }

    /** Files of the program, for getResourceAsStream. Besides them, only Java itself is visible. */
    private static final class Files extends ClassLoader {
        private final Map<String, byte[]> files = new HashMap<>();

        Files(byte[] zip) throws IOException {
            super(Object.class.getClassLoader());
            ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(zip));
            for (ZipEntry e; (e = z.getNextEntry()) != null; ) files.put(e.getName(), all(z));
        }

        @Override
        protected URL findResource(String name) {
            byte[] d = files.get(name);
            if (d == null) return null;
            try {
                return new URL("program", "", -1, "/" + name, new URLStreamHandler() {
                    @Override
                    protected URLConnection openConnection(URL u) {
                        return new URLConnection(u) {
                            @Override public void connect() {}
                            @Override public InputStream getInputStream() { return new ByteArrayInputStream(d); }
                        };
                    }
                });
            } catch (MalformedURLException e) {
                return null;
            }
        }
    }
}

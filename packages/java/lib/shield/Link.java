package shield;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.LinkedBlockingQueue;

/** Channel with the Shield OS kernel (userland/javavm.cpp). Any thread may ask. */
final class Link {
    /** Same numbers as Op in javavm.cpp. Only add at the end. */
    static final int OUT = 1, IN = 2, FRAME = 3, PICTURE = 4, EXIT = 5, READ = 6, WRITE = 7, LIST = 8, REMOVE = 9, MKDIR = 10, RENAME = 11,
            STAT = 12, FETCH = 13, VIBRATE = 14, LOCATION = 15, BATTERY = 16, SENSOR = 17, NOTICE = 18;

    private static final class Answer {
        byte[] data;
        int status;
    }

    private static final Map<Integer, Answer> waiting = new HashMap<>();
    static final LinkedBlockingQueue<String> events = new LinkedBlockingQueue<>();
    private static OutputStream out;
    private static int last;
    private static boolean closed;

    private Link() {}

    static void open(DataInputStream in, OutputStream o) {
        out = o;
        Thread t = new Thread(() -> listen(in), "link");
        t.setDaemon(true);
        t.start();
    }

    private static void listen(DataInputStream in) {
        try {
            for (;;) {
                int n = Integer.reverseBytes(in.readInt()) - 8, id = Integer.reverseBytes(in.readInt()), status = Integer.reverseBytes(in.readInt());
                byte[] d = new byte[n];
                in.readFully(d);
                if (id == 0) {
                    events.add(text(d));
                    continue;
                }
                synchronized (waiting) {
                    Answer a = waiting.get(id);
                    a.data = d;
                    a.status = status;
                    waiting.notifyAll();
                }
            }
        } catch (IOException e) {
            synchronized (waiting) {
                closed = true;
                waiting.notifyAll();
            }
        }
    }

    static byte[] utf(String s) { return s.getBytes(StandardCharsets.UTF_8); }

    static String text(byte[] b) { return new String(b, StandardCharsets.UTF_8); }

    static byte[] ask(int op, String... args) {
        byte[][] a = new byte[args.length][];
        for (int i = 0; i < a.length; i++) a[i] = utf(args[i]);
        return ask(op, a);
    }

    private static void number(ByteArrayOutputStream o, int v) {
        for (int i = 0; i < 4; i++) o.write(v >> (8 * i));
    }

    /** Waits for the answer of the kernel. */
    static byte[] ask(int op, byte[]... args) {
        Answer a = new Answer();
        int id, size = 5;
        for (byte[] b : args) size += 4 + b.length;
        ByteArrayOutputStream o = new ByteArrayOutputStream(size + 4);
        synchronized (waiting) {
            id = ++last;
            waiting.put(id, a);
        }
        number(o, size);
        number(o, id);
        o.write(op);
        for (byte[] b : args) {
            number(o, b.length);
            o.write(b, 0, b.length);
        }
        try {
            synchronized (Link.class) {
                out.write(o.toByteArray());
                out.flush();
            }
            synchronized (waiting) {
                while (a.data == null && !closed) waiting.wait();
                waiting.remove(id);
            }
        } catch (IOException | InterruptedException e) {
            synchronized (waiting) {
                waiting.remove(id);
            }
            throw new ShieldException(5, args.length > 0 ? text(args[0]) : "");
        }
        if (a.data == null) throw new ShieldException(5, "");
        if (a.status < 0) throw new ShieldException(-a.status, op == OUT || op == FRAME || op == PICTURE || args.length == 0 ? "" : text(args[0]));
        return a.data;
    }

    /** Standard input of the program. */
    static final class In extends InputStream {
        private byte[] have = new byte[0];
        private int at;

        private boolean fill() {
            if (at == have.length) {
                System.out.flush();  // a question without a new line
                have = ask(IN, new byte[0][]);
                at = 0;
            }
            return have.length > 0;
        }

        @Override
        public int read() { return fill() ? have[at++] & 255 : -1; }

        @Override
        public int read(byte[] b, int off, int len) {
            if (len == 0) return 0;
            if (!fill()) return -1;
            int n = Math.min(len, have.length - at);
            System.arraycopy(have, at, b, off, n);
            at += n;
            return n;
        }

        @Override
        public int available() { return have.length - at; }
    }

    /** Standard output (1) and errors (2). */
    static final class Out extends OutputStream {
        private final byte[] to;

        Out(String fd) { to = utf(fd); }

        @Override
        public void write(int b) { write(new byte[] {(byte) b}, 0, 1); }

        @Override
        public void write(byte[] b, int off, int len) { ask(OUT, to, java.util.Arrays.copyOfRange(b, off, off + len)); }
    }
}

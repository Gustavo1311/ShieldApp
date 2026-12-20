package com.shield.app.ui;

import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;

import com.shield.app.ShieldNative;

import android.os.ParcelFileDescriptor;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;

/**
 * Talks to the system on behalf of the user who logged in.
 * The kernel ties the identity to ONE thread, so every request goes through it.
 */
public final class Session {
    public static final int EPERM = -1, ENOENT = -2, EACCES = -13, EEXIST = -17, EINVAL = -22, EFBIG = -27, EXDEV = -18;

    public interface Callback {
        void done(Result r);
    }

    public static final class Result {
        public final int status;
        public final byte[] data;

        public Result(byte[] raw) {
            if (raw == null || raw.length < 4) {
                status = -5;
                data = new byte[0];
                return;
            }
            status = (raw[0] & 0xff) | (raw[1] & 0xff) << 8 | (raw[2] & 0xff) << 16 | (raw[3] & 0xff) << 24;
            data = java.util.Arrays.copyOfRange(raw, 4, raw.length);
        }

        public boolean ok() {
            return status == 0;
        }

        public String text() {
            return new String(data, StandardCharsets.UTF_8);
        }

        /** Records with n fields ended by zero. */
        public List<String[]> rows(int n) {
            List<String[]> out = new ArrayList<>();
            List<String> cur = new ArrayList<>();
            int start = 0;
            for (int i = 0; i < data.length; i++) {
                if (data[i] != 0) continue;
                cur.add(new String(data, start, i - start, StandardCharsets.UTF_8));
                start = i + 1;
                if (cur.size() == n) {
                    out.add(cur.toArray(new String[0]));
                    cur.clear();
                }
            }
            return out;
        }

        public String error() {
            switch (status) {
                case EPERM:
                case EACCES: return T.t("Permissão negada");
                case ENOENT: return T.t("Não encontrado");
                case EEXIST: return T.t("Já existe");
                case EFBIG: return T.t("Arquivo grande demais");
            }
            String[] lines = text().trim().split("\n");
            String last = lines[lines.length - 1].trim();
            int colon = last.indexOf(": ");
            if (colon > 0 && colon < 12) last = last.substring(colon + 2);
            if (last.isEmpty()) return T.t("Erro %s", status);
            return Character.toUpperCase(last.charAt(0)) + last.substring(1);
        }
    }

    /** Answer used when the person cancels the password confirmation. */
    public static final Result DENIED = new Result(new byte[] {EACCES, -1, -1, -1});

    private static final Handler worker;
    private static final Handler main = new Handler(Looper.getMainLooper());

    static {
        HandlerThread t = new HandlerThread("shield-session");
        t.start();
        worker = new Handler(t.getLooper());
    }

    private Session() {}

    private static byte[][] pack(Object[] args) {
        byte[][] a = new byte[args.length][];
        for (int i = 0; i < args.length; i++)
            a[i] = args[i] instanceof byte[] ? (byte[]) args[i] : String.valueOf(args[i]).getBytes(StandardCharsets.UTF_8);
        return a;
    }

    private static Result run(byte[][] a) { return new Result(ShieldNative.isBooted() ? ShieldNative.nativeSession(a) : null); }

    /** args: String or byte[]. The result arrives on the main thread. */
    public static void call(Callback cb, Object... args) {
        byte[][] a = pack(args);
        worker.post(() -> {
            Result r = run(a);
            if (cb != null) main.post(() -> cb.done(r));
        });
    }

    /** Waits for the answer. Only for helper threads, never on the main one. */
    public static Result now(Object... args) {
        byte[][] a = pack(args);
        Result[] r = new Result[1];
        CountDownLatch done = new CountDownLatch(1);
        worker.post(() -> {
            try {
                r[0] = run(a);
            } finally {
                done.countDown();
            }
        });
        try {
            done.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Result(null);
        }
        return r[0];
    }

    /** Opens a Shield OS file for direct reading or writing. Never on the main thread. */
    public static ParcelFileDescriptor open(String path, boolean write) throws IOException {
        Result r = now("fd", path, write ? "w" : "");
        if (!r.ok()) throw new OpenError(r);
        return adopt(r);
    }

    /** Descriptor returned by a successful "fd" call. Whoever receives it must close it. */
    public static ParcelFileDescriptor adopt(Result r) { return ParcelFileDescriptor.adoptFd(Integer.parseInt(r.text())); }

    public static final class OpenError extends IOException {
        public final int status;

        OpenError(Result r) {
            super(r.error());
            status = r.status;
        }
    }
}

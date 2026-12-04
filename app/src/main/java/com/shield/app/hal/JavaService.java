package com.shield.app.hal;

import android.app.Service;
import android.content.Intent;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.os.Process;
import android.util.Log;

import java.io.IOException;
import java.nio.ByteBuffer;

import dalvik.system.InMemoryDexClassLoader;

/**
 * Runs one program in Java. Android gives this process no files, network or permissions (isolatedProcess),
 * so the program only reaches what the Shield OS kernel answers through the channel. Ends with the program.
 */
public class JavaService extends Service {
    static final int RUN = 1, END = 2;

    /** Each class is a separate process. */
    static final Class<?>[] ALL = {S0.class, S1.class, S2.class, S3.class, S4.class, S5.class, S6.class, S7.class};

    public static final class S0 extends JavaService {}
    public static final class S1 extends JavaService {}
    public static final class S2 extends JavaService {}
    public static final class S3 extends JavaService {}
    public static final class S4 extends JavaService {}
    public static final class S5 extends JavaService {}
    public static final class S6 extends JavaService {}
    public static final class S7 extends JavaService {}

    @Override
    public IBinder onBind(Intent i) {
        return new Binder() {
            @Override
            protected boolean onTransact(int code, Parcel d, Parcel r, int flags) {
                if (code == END) Process.killProcess(Process.myPid());
                if (code != RUN) return false;
                ParcelFileDescriptor p = ParcelFileDescriptor.CREATOR.createFromParcel(d);
                new Thread(null, () -> run(p), "main", 8 << 20).start();
                return true;
            }
        };
    }

    private static void run(ParcelFileDescriptor p) {
        try {
            Isolate.serve(new ParcelFileDescriptor.AutoCloseInputStream(p), new ParcelFileDescriptor.AutoCloseOutputStream(p),
                    (code, parent) -> new InMemoryDexClassLoader(ByteBuffer.wrap(code), parent));
        } catch (Throwable t) {
            Log.w("ShieldOS", "isolated program", t);
        }
        try {
            p.close();  // the kernel notices, and ends this process
        } catch (IOException e) {
            Process.killProcess(Process.myPid());
        }
    }
}

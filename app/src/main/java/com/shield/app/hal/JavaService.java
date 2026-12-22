package com.shield.app.hal;

import android.app.Service;
import android.content.Intent;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.os.Process;
import android.util.Log;

import dalvik.system.InMemoryDexClassLoader;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;

/**
 * Runs one Java program made by someone, in an isolated process: Android gives it no permission,
 * file or network. All it has is the connection to userland/javavm.cpp.
 */
public final class JavaService extends Service {
    private boolean used;

    @Override
    public IBinder onBind(Intent i) {
        return new Binder() {
            @Override
            protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
                if (code == FIRST_CALL_TRANSACTION + 1 && reply != null) {  // the Monitor: the memory of this process
                    reply.writeLong(android.os.Debug.getPss() * 1024);
                    return true;
                }
                if (code != FIRST_CALL_TRANSACTION || used) return false;
                used = true;
                ParcelFileDescriptor sock = ParcelFileDescriptor.CREATOR.createFromParcel(data);
                new Thread(() -> run(sock), "start").start();
                return true;
            }
        };
    }

    private static void run(ParcelFileDescriptor sock) {
        try {
            InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(sock);
            OutputStream out = new ParcelFileDescriptor.AutoCloseOutputStream(sock);
            DataInputStream head = new DataInputStream(in);
            byte[] code = new byte[head.readInt()];
            head.readFully(code);
            new InMemoryDexClassLoader(ByteBuffer.wrap(code), Object.class.getClassLoader()).loadClass("shield.Start")
                    .getMethod("run", InputStream.class, OutputStream.class).invoke(null, in, out);
        } catch (IOException | ReflectiveOperationException | RuntimeException | LinkageError e) {
            Log.w("ShieldOS", "Java program", e);
            Process.killProcess(Process.myPid());
        }
    }

    @Override
    public void onDestroy() { Process.killProcess(Process.myPid()); }
}

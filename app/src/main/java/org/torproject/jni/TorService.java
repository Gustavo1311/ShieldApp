package org.torproject.jni;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Binder;
import android.os.IBinder;
import android.os.Process;
import android.util.Log;

import java.io.File;

/**
 * Runs the official Tor in its own process, away from the memory of the system. The program comes in a signed
 * package of Shield OS and is not in the APK. Its native functions require this class and field names.
 */
public final class TorService extends Service {
    @SuppressWarnings("unused")
    private long torConfiguration = -1;
    @SuppressWarnings("unused")
    private int torControlFd = -1;

    private native boolean createTorConfiguration();
    private native boolean mainConfigurationSetCommandLine(String[] args);
    private native int runMain();

    public static File folder(Context c) { return new File(c.getNoBackupFilesDir(), "tor"); }
    public static File library(Context c) { return new File(folder(c), "libtor.so"); }
    /** Tor writes the port and the progress here. It never writes addresses at this level. */
    public static File log(Context c) { return new File(folder(c), "log"); }

    @Override
    public void onCreate() {
        super.onCreate();
        new Thread(this::run, "tor").start();
    }

    private void run() {
        int status = -1;
        try {
            System.load(library(this).getPath());
            String dir = folder(this).getPath();
            if (createTorConfiguration() && mainConfigurationSetCommandLine(new String[] {"tor",
                    "-f", dir + "/torrc", "--ignore-missing-torrc", "--defaults-torrc", dir + "/defaults",
                    "--DataDirectory", dir + "/data", "--Log", "notice file " + log(this).getPath(),
                    "--SocksPort", "auto", "--ClientOnly", "1", "--AvoidDiskWrites", "1"})) status = runMain();
        } catch (LinkageError e) {
            Log.e("ShieldTor", "Tor did not load", e);
        }
        Log.i("ShieldTor", "Tor ended: " + status);
        Process.killProcess(Process.myPid());
    }

    @Override
    public IBinder onBind(Intent i) { return new Binder(); }

    @Override
    public void onDestroy() { Process.killProcess(Process.myPid()); }
}

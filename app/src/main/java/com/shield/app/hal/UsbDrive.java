package com.shield.app.hal;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbEndpoint;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;
import android.os.Build;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Real drives (pen drives, HDs, card readers) spoken to directly: USB mass storage "bulk-only" with SCSI
 * commands, the same way a PC does. Android's storage is not involved, so Shield OS can write the partition table
 * and format. Taking a drive detaches it from Android (which stops showing it) until it is plugged in again.
 *
 * Names: sda, sdb... in the order they were plugged in, kept while they stay connected.
 */
public final class UsbDrive {
    private UsbDrive() {}

    private static final String ACTION = "com.shield.app.USB_DRIVE_PERMISSION";
    private static final int EIO = 5, ENODEV = 19, EACCES = 13, ENOMEDIUM = 123;

    /** A drive that can read and write 512-byte sectors. */
    private interface Disk {
        long sectors();
        int sectorSize();
        void read(long lba, byte[] buf, int count) throws IOException;
        void write(long lba, byte[] buf, int count) throws IOException;
        void close();
    }

    private static final Map<String, String> names = new LinkedHashMap<>();  // key of the device -> sdX
    private static final Map<String, Disk> open = new HashMap<>();             // sdX -> drive taken
    private static final Map<String, String> models = new HashMap<>();
    private static File testImage;  // debug: a file playing a pen drive (UI tests on the emulator)

    // ---------- list ----------

    private static boolean isStorage(UsbDevice d) {
        return storageInterface(d) != null;
    }

    private static UsbInterface storageInterface(UsbDevice d) {
        for (int i = 0; i < d.getInterfaceCount(); i++) {
            UsbInterface f = d.getInterface(i);
            // mass storage, SCSI transparent command set, bulk-only transport
            if (f.getInterfaceClass() == UsbConstants.USB_CLASS_MASS_STORAGE && f.getInterfaceSubclass() == 6 && f.getInterfaceProtocol() == 0x50) return f;
        }
        return null;
    }

    private static Map<String, UsbDevice> present(Context c) {
        Map<String, UsbDevice> out = new LinkedHashMap<>();
        UsbManager m = c == null ? null : (UsbManager) c.getSystemService(Context.USB_SERVICE);
        if (m == null) return out;
        try {
            for (UsbDevice d : m.getDeviceList().values()) if (isStorage(d)) out.put(d.getDeviceName(), d);
        } catch (RuntimeException ignored) {
            // no USB host
        }
        return out;
    }

    /** Gives names to the drives plugged in and forgets those that left. */
    private static synchronized Map<String, UsbDevice> refresh(Context c) {
        Map<String, UsbDevice> now = present(c);
        Map<String, Object> keys = new LinkedHashMap<>(now);
        if (testImage != null) keys.put("test", testImage);
        for (String k : new ArrayList<>(names.keySet()))
            if (!keys.containsKey(k)) {
                String n = names.remove(k);
                Disk d = open.remove(n);
                if (d != null) d.close();
                models.remove(n);
            }
        for (String k : keys.keySet())
            if (!names.containsKey(k)) {
                for (char l = 'a'; l <= 'z'; l++) {
                    String n = "sd" + l;
                    if (!names.containsValue(n)) {
                        names.put(k, n);
                        UsbDevice d = now.get(k);
                        String model = d == null ? "Shield Test Drive" : (clean(d.getManufacturerName()) + " " + clean(d.getProductName())).trim();
                        models.put(n, model.isEmpty() ? "USB" : model);
                        break;
                    }
                }
            }
        return now;
    }

    private static String clean(String s) { return s == null ? "" : s.replace('\t', ' ').replace('\n', ' ').trim(); }

    /** name TAB vid:pid TAB model TAB sectors TAB sector size TAB open */
    public static synchronized String list(Context c) {
        Map<String, UsbDevice> now = refresh(c);
        StringBuilder b = new StringBuilder();
        for (Map.Entry<String, String> e : names.entrySet()) {
            String n = e.getValue();
            UsbDevice d = now.get(e.getKey());
            String id = d == null ? "1d6b:0104" : String.format(java.util.Locale.ROOT, "%04x:%04x", d.getVendorId(), d.getProductId());
            Disk x = open.get(n);
            b.append(n).append('\t').append(id).append('\t').append(models.get(n)).append('\t')
                    .append(x == null ? 0 : x.sectors()).append('\t').append(x == null ? 0 : x.sectorSize()).append('\t').append(x == null ? 0 : 1).append('\n');
        }
        return b.toString();
    }

    // ---------- open / close ----------

    /** {sectors, sector size}, or {-errno, 0}. Runs in a kernel thread: may wait for the permission dialog. */
    public static long[] open(Context c, String name) {
        UsbDevice dev;
        synchronized (UsbDrive.class) {
            Map<String, UsbDevice> now = refresh(c);
            Disk have = open.get(name);
            if (have != null) return new long[] {have.sectors(), have.sectorSize()};
            String key = null;
            for (Map.Entry<String, String> e : names.entrySet()) if (e.getValue().equals(name)) key = e.getKey();
            if (key == null) return new long[] {-ENODEV, 0};
            if (key.equals("test")) {
                try {
                    Disk t = new FileDisk(testImage);
                    open.put(name, t);
                    return new long[] {t.sectors(), t.sectorSize()};
                } catch (IOException e) {
                    return new long[] {-EIO, 0};
                }
            }
            dev = now.get(key);
        }
        UsbManager m = (UsbManager) c.getSystemService(Context.USB_SERVICE);
        if (!m.hasPermission(dev) && !ask(c, m, dev)) return new long[] {-EACCES, 0};
        try {
            Disk d = new BulkDisk(m, dev);
            synchronized (UsbDrive.class) {
                open.put(name, d);
            }
            return new long[] {d.sectors(), d.sectorSize()};
        } catch (IOException e) {
            android.util.Log.w("ShieldOS", "USB drive: " + e.getMessage());
            return new long[] {e instanceof NoMedium ? -ENOMEDIUM : -EIO, 0};
        }
    }

    /** Asks Android for the permission to use the device (dialog), waiting up to 2 minutes. */
    private static boolean ask(Context c, UsbManager m, UsbDevice dev) {
        CountDownLatch done = new CountDownLatch(1);
        boolean[] ok = {false};
        BroadcastReceiver r = new BroadcastReceiver() {
            @Override
            public void onReceive(Context x, Intent i) {
                ok[0] = i.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false);
                done.countDown();
            }
        };
        IntentFilter f = new IntentFilter(ACTION);
        if (Build.VERSION.SDK_INT >= 33) c.registerReceiver(r, f, Context.RECEIVER_NOT_EXPORTED);
        else c.registerReceiver(r, f);
        try {
            Intent i = new Intent(ACTION).setPackage(c.getPackageName());
            int flags = Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0;
            m.requestPermission(dev, PendingIntent.getBroadcast(c, 0, i, flags | PendingIntent.FLAG_UPDATE_CURRENT));
            done.await(120, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            c.unregisterReceiver(r);
        }
        return ok[0] && m.hasPermission(dev);
    }

    public static void close(String name) {
        Disk d;
        synchronized (UsbDrive.class) {
            d = open.remove(name);
        }
        if (d != null) d.close();
    }

    /** {@code count} sectors, or null if the drive failed (or left). */
    public static byte[] read(String name, long lba, int count) {
        Disk d;
        synchronized (UsbDrive.class) {
            d = open.get(name);
        }
        if (d == null || count <= 0 || lba < 0 || lba + count > d.sectors()) return null;
        byte[] buf = new byte[count * 512];
        try {
            synchronized (d) {
                d.read(lba, buf, count);
            }
            return buf;
        } catch (IOException e) {
            android.util.Log.w("ShieldOS", "USB drive read: " + e.getMessage());
            return null;
        }
    }

    public static int write(String name, long lba, byte[] data) {
        Disk d;
        synchronized (UsbDrive.class) {
            d = open.get(name);
        }
        int count = data.length / 512;
        if (d == null) return -ENODEV;
        if (count <= 0 || data.length % 512 != 0 || lba < 0 || lba + count > d.sectors()) return -22;
        try {
            synchronized (d) {
                d.write(lba, data, count);
            }
            return 0;
        } catch (IOException e) {
            android.util.Log.w("ShieldOS", "USB drive write: " + e.getMessage());
            return -EIO;
        }
    }

    /** Debug builds: a 256 MiB file plays a pen drive, for the UI tests (there is no USB on the emulator). */
    public static synchronized void test(Context c, boolean on) {
        if (on) {
            testImage = new File(c.getCacheDir(), "test-drive.img");
            try (RandomAccessFile f = new RandomAccessFile(testImage, "rw")) {
                if (f.length() != 256L * 1024 * 1024) f.setLength(256L * 1024 * 1024);
            } catch (IOException e) {
                testImage = null;
            }
        } else {
            testImage = null;
        }
        refresh(c);
    }

    // ---------- the debug drive ----------

    private static final class FileDisk implements Disk {
        private final RandomAccessFile f;
        private final long sectors;

        FileDisk(File img) throws IOException {
            f = new RandomAccessFile(img, "rw");
            sectors = f.length() / 512;
        }

        public long sectors() { return sectors; }

        public int sectorSize() { return 512; }

        public void read(long lba, byte[] buf, int count) throws IOException {
            f.seek(lba * 512);
            f.readFully(buf, 0, count * 512);
        }

        public void write(long lba, byte[] buf, int count) throws IOException {
            f.seek(lba * 512);
            f.write(buf, 0, count * 512);
        }

        public void close() {
            try {
                f.close();
            } catch (IOException ignored) {
                // nothing to save
            }
        }
    }

    // ---------- USB mass storage, bulk-only transport ----------

    private static final class NoMedium extends IOException {
        NoMedium() { super("no medium"); }
    }

    private static final class BulkDisk implements Disk {
        private static final int TIMEOUT = 10000, CHUNK = 16384, MAX_BLOCKS = 128;
        private final UsbDeviceConnection conn;
        private final UsbInterface intf;
        private final UsbEndpoint in, out;
        private int tag = 1;
        private long sectors;
        private int blockSize;
        private boolean dirty;

        BulkDisk(UsbManager m, UsbDevice dev) throws IOException {
            intf = storageInterface(dev);
            UsbEndpoint i = null, o = null;
            for (int k = 0; k < intf.getEndpointCount(); k++) {
                UsbEndpoint e = intf.getEndpoint(k);
                if (e.getType() != UsbConstants.USB_ENDPOINT_XFER_BULK) continue;
                if (e.getDirection() == UsbConstants.USB_DIR_IN) i = e;
                else o = e;
            }
            if (i == null || o == null) throw new IOException("no bulk endpoints");
            in = i;
            out = o;
            conn = m.openDevice(dev);
            if (conn == null) throw new IOException("open failed");
            // force: detaches the drive from Android's own driver (which had mounted it)
            if (!conn.claimInterface(intf, true)) {
                conn.close();
                throw new IOException("claim failed");
            }
            try {
                start();
            } catch (IOException e) {
                close();
                throw e;
            }
        }

        private void start() throws IOException {
            byte[] inq = new byte[36];
            command(new byte[] {0x12, 0, 0, 0, 36, 0}, inq, 36, true);  // INQUIRY
            // TEST UNIT READY until the drive answers (some take a few seconds after being taken)
            boolean ready = false;
            for (int k = 0; k < 20 && !ready; k++) {
                ready = commandOk(new byte[] {0, 0, 0, 0, 0, 0}, null, 0, true);
                if (!ready) {
                    byte[] sense = new byte[18];
                    commandOk(new byte[] {0x03, 0, 0, 0, 18, 0}, sense, 18, true);  // REQUEST SENSE
                    if ((sense[12] & 0xFF) == 0x3A) throw new NoMedium();            // card reader without a card
                    sleep(250);
                }
            }
            byte[] cap = new byte[8];
            command(new byte[] {0x25, 0, 0, 0, 0, 0, 0, 0, 0, 0}, cap, 8, true);  // READ CAPACITY (10)
            ByteBuffer b = ByteBuffer.wrap(cap).order(ByteOrder.BIG_ENDIAN);
            long last = b.getInt(0) & 0xFFFFFFFFL;
            blockSize = b.getInt(4);
            if (last == 0xFFFFFFFFL) {  // more than 2 TiB: READ CAPACITY (16)
                byte[] c16 = new byte[32];
                byte[] cb = new byte[16];
                cb[0] = (byte) 0x9E;
                cb[1] = 0x10;
                cb[13] = 32;
                command(cb, c16, 32, true);
                ByteBuffer d = ByteBuffer.wrap(c16).order(ByteOrder.BIG_ENDIAN);
                last = d.getLong(0);
                blockSize = d.getInt(8);
            }
            sectors = last + 1;
            if (blockSize != 512) sectors = sectors * blockSize / 512;  // told as 512-byte units; the kernel refuses other sizes
        }

        private static void sleep(int ms) {
            try {
                Thread.sleep(ms);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        public long sectors() { return sectors; }

        public int sectorSize() { return blockSize; }

        private boolean commandOk(byte[] cb, byte[] data, int len, boolean toHost) {
            try {
                command(cb, data, len, toHost);
                return true;
            } catch (IOException e) {
                return false;
            }
        }

        /** One SCSI command: CBW, data phase, CSW. */
        private void command(byte[] cb, byte[] data, int len, boolean toHost) throws IOException {
            ByteBuffer w = ByteBuffer.allocate(31).order(ByteOrder.LITTLE_ENDIAN);
            int t = tag++;
            w.putInt(0x43425355).putInt(t).putInt(len).put((byte) (toHost ? 0x80 : 0)).put((byte) 0).put((byte) cb.length).put(cb);
            byte[] cbw = w.array();
            if (conn.bulkTransfer(out, cbw, 31, TIMEOUT) != 31) {
                reset();
                throw new IOException("CBW failed");
            }
            int done = 0;
            while (done < len) {
                int n = Math.min(CHUNK, len - done);
                int r = conn.bulkTransfer(toHost ? in : out, data, done, n, TIMEOUT);
                if (r < 0) {
                    clearHalt(toHost ? in : out);
                    break;
                }
                done += r;
                if (r < n && toHost) break;  // short answer
            }
            byte[] csw = new byte[13];
            int r = conn.bulkTransfer(in, csw, 13, TIMEOUT);
            if (r != 13) {  // stalled: clear and try once more
                clearHalt(in);
                r = conn.bulkTransfer(in, csw, 13, TIMEOUT);
            }
            ByteBuffer s = ByteBuffer.wrap(csw).order(ByteOrder.LITTLE_ENDIAN);
            if (r != 13 || s.getInt(0) != 0x53425355) {
                reset();
                throw new IOException("CSW failed");
            }
            if (csw[12] != 0) throw new IOException("command 0x" + Integer.toHexString(cb[0] & 0xFF) + " failed (" + csw[12] + ")");
            if (done < len && !toHost) throw new IOException("short write");
        }

        private void clearHalt(UsbEndpoint e) {
            // CLEAR_FEATURE(ENDPOINT_HALT)
            conn.controlTransfer(0x02, 0x01, 0, e.getAddress(), null, 0, TIMEOUT);
        }

        private void reset() {
            // Bulk-Only Mass Storage Reset, then clear both endpoints
            conn.controlTransfer(0x21, 0xFF, 0, intf.getId(), null, 0, TIMEOUT);
            clearHalt(in);
            clearHalt(out);
        }

        private byte[] rw(boolean write, long lba, int blocks) {
            boolean big = lba + blocks > 0xFFFFFFFFL;
            if (big) {
                byte[] cb = new byte[16];
                cb[0] = (byte) (write ? 0x8A : 0x88);
                for (int k = 0; k < 8; k++) cb[2 + k] = (byte) (lba >>> (56 - 8 * k));
                cb[10] = (byte) (blocks >>> 24);
                cb[11] = (byte) (blocks >>> 16);
                cb[12] = (byte) (blocks >>> 8);
                cb[13] = (byte) blocks;
                return cb;
            }
            return new byte[] {(byte) (write ? 0x2A : 0x28), 0, (byte) (lba >>> 24), (byte) (lba >>> 16), (byte) (lba >>> 8), (byte) lba, 0,
                    (byte) (blocks >>> 8), (byte) blocks, 0};
        }

        public void read(long lba, byte[] buf, int count) throws IOException {
            if (blockSize != 512) throw new IOException("sector size " + blockSize);
            for (int done = 0; done < count;) {
                int n = Math.min(MAX_BLOCKS, count - done);
                byte[] part = done == 0 && n == count ? buf : new byte[n * 512];
                command(rw(false, lba + done, n), part, n * 512, true);
                if (part != buf) System.arraycopy(part, 0, buf, done * 512, n * 512);
                done += n;
            }
        }

        public void write(long lba, byte[] buf, int count) throws IOException {
            if (blockSize != 512) throw new IOException("sector size " + blockSize);
            for (int done = 0; done < count;) {
                int n = Math.min(MAX_BLOCKS, count - done);
                byte[] part = new byte[n * 512];
                System.arraycopy(buf, done * 512, part, 0, n * 512);
                command(rw(true, lba + done, n), part, n * 512, false);
                done += n;
            }
            dirty = true;
            commandOk(new byte[] {0x35, 0, 0, 0, 0, 0, 0, 0, 0, 0}, null, 0, false);  // SYNCHRONIZE CACHE: safe if pulled out
        }

        public void close() {
            if (dirty) commandOk(new byte[] {0x35, 0, 0, 0, 0, 0, 0, 0, 0, 0}, null, 0, false);  // SYNCHRONIZE CACHE
            try {
                conn.releaseInterface(intf);
            } catch (RuntimeException ignored) {
                // already gone
            }
            conn.close();
        }
    }
}

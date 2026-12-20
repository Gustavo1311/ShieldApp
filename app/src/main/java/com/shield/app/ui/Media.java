package com.shield.app.ui;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.media.MediaMetadataRetriever;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.system.Os;
import android.system.OsConstants;
import android.util.LruCache;
import android.webkit.MimeTypeMap;
import android.widget.ImageView;

import java.io.FileDescriptor;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** File types, images and thumbnails. Everything is read by the kernel, with the account permissions. */
public final class Media {
    public static final int OTHER = 0, PHOTO = 1, VIDEO = 2, AUDIO = 3;
    private static final List<String> PHOTOS = Arrays.asList("jpg", "jpeg", "png", "gif", "webp", "heic", "heif", "bmp");
    private static final List<String> VIDEOS = Arrays.asList("mp4", "m4v", "mkv", "webm", "mov", "3gp");
    private static final List<String> AUDIOS = Arrays.asList("mp3", "ogg", "oga", "wav", "m4a", "aac", "flac", "opus");

    private static final ExecutorService pool = Executors.newFixedThreadPool(3);
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final LruCache<String, Bitmap> cache = new LruCache<String, Bitmap>(32 << 20) {
        @Override
        protected int sizeOf(String k, Bitmap b) { return b.getByteCount(); }
    };

    private Media() {}

    public static String ext(String name) { return name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT); }

    public static int kind(String name) {
        String e = ext(name);
        return PHOTOS.contains(e) ? PHOTO : VIDEOS.contains(e) ? VIDEO : AUDIOS.contains(e) ? AUDIO : OTHER;
    }

    public static String mime(String name) {
        String m = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext(name));
        if (m != null) return m;
        int k = kind(name);
        return k == PHOTO ? "image/*" : k == VIDEO ? "video/*" : k == AUDIO ? "audio/*" : "application/octet-stream";
    }

    /** Duration such as 3:07 or 1:02:45. */
    public static String time(long ms) {
        long s = Math.max(0, ms) / 1000;
        return s >= 3600 ? String.format(Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60) : String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60);
    }

    /** Free name in the folder. Only on a helper thread. */
    public static String unused(String dir, String name) {
        int dot = name.lastIndexOf('.');
        String stem = dot > 0 ? name.substring(0, dot) : name, e = dot > 0 ? name.substring(dot) : "", base = dir.equals("/") ? "" : dir;
        for (int i = 0; ; i++) {
            String p = base + "/" + (i == 0 ? name : stem + " (" + i + ")" + e);
            if (Session.now("exists", p).status != 0) return p;
        }
    }

    /** Copies without holding the session, which serves the other requests. Only on a helper thread. */
    public static void copy(String from, String to) throws java.io.IOException {
        try (java.io.InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(Session.open(from, false));
             java.io.OutputStream out = new ParcelFileDescriptor.AutoCloseOutputStream(Session.open(to, true))) {
            byte[] buf = new byte[262144];
            int r;
            while ((r = in.read(buf)) > 0) out.write(buf, 0, r);
        }
    }

    /** Work outside the main thread. */
    public static void async(Runnable r) { pool.execute(r); }

    public static void ui(Runnable r) { main.post(r); }

    /** Image reduced to at most max pixels per side, already in the right position. null if it cannot be opened. */
    public static Bitmap image(String path, int max) {
        try (ParcelFileDescriptor f = Session.open(path, false)) {
            FileDescriptor fd = f.getFileDescriptor();
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFileDescriptor(fd, null, o);
            o.inSampleSize = 1;
            while (Math.max(o.outWidth, o.outHeight) / o.inSampleSize > max) o.inSampleSize *= 2;
            o.inJustDecodeBounds = false;
            Os.lseek(fd, 0, OsConstants.SEEK_SET);
            Bitmap b = BitmapFactory.decodeFileDescriptor(fd, null, o);
            if (b == null || !ext(path).startsWith("jp")) return b;
            Os.lseek(fd, 0, OsConstants.SEEK_SET);
            return turn(b, new ExifInterface(fd).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1));
        } catch (Exception | OutOfMemoryError e) {
            return null;
        }
    }

    private static Bitmap turn(Bitmap b, int o) {
        if (o < 2 || o > 8) return b;
        Matrix m = new Matrix();
        if (o == 2 || o == 5 || o == 7) m.postScale(-1, 1);
        if (o == 4) m.postScale(1, -1);
        if (o == 3) m.postRotate(180);
        if (o == 6 || o == 7) m.postRotate(90);
        if (o == 8 || o == 5) m.postRotate(270);
        return Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true);
    }

    /** Frame of a video or cover of a song. */
    public static Bitmap still(String path, int max) {
        MediaMetadataRetriever m = new MediaMetadataRetriever();
        try (ParcelFileDescriptor f = Session.open(path, false)) {
            m.setDataSource(f.getFileDescriptor());
            Bitmap b;
            if (kind(path) == AUDIO) {
                byte[] art = m.getEmbeddedPicture();
                b = art == null ? null : BitmapFactory.decodeByteArray(art, 0, art.length);
            } else b = m.getFrameAtTime(0);
            if (b == null) return null;
            float s = (float) max / Math.max(b.getWidth(), b.getHeight());
            return s >= 1 ? b : Bitmap.createScaledBitmap(b, Math.max(1, Math.round(b.getWidth() * s)), Math.max(1, Math.round(b.getHeight() * s)), true);
        } catch (Exception | OutOfMemoryError e) {
            return null;
        } finally {
            try {
                m.release();
            } catch (Exception ignored) {
            }
        }
    }

    /** Thumbnail in the background. stamp changes when the file changes. */
    public static void thumb(ImageView v, String path, String stamp, int px) {
        String key = path + "|" + stamp + "|" + px;
        v.setTag(key);
        Bitmap hit = cache.get(key);
        v.setImageBitmap(hit);
        if (hit != null) return;
        pool.execute(() -> {
            if (!key.equals(v.getTag())) return;  // already scrolled off the screen
            Bitmap b = kind(path) == PHOTO ? image(path, px * 2) : still(path, px * 2);
            if (b == null) return;
            cache.put(key, b);
            main.post(() -> {
                if (key.equals(v.getTag())) v.setImageBitmap(b);
            });
        });
    }

    /** Nothing of the previous account stays in memory. */
    public static void forget() { cache.evictAll(); }
}

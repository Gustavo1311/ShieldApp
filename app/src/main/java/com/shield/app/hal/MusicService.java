package com.shield.app.hal;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.IBinder;

import com.shield.app.MainActivity;
import com.shield.app.R;
import com.shield.app.ui.T;

/** Keeps the music playing with the screen off and shows the controls in the notification. */
public final class MusicService extends Service {
    private static final int ID = 7;
    private static MusicService self;

    @Override
    public IBinder onBind(Intent i) { return null; }

    @Override
    public int onStartCommand(Intent i, int flags, int id) {
        Music m = Music.running();
        if (m == null || m.session == null) {
            stopSelf();
            return START_NOT_STICKY;
        }
        boolean first = self == null;
        self = this;
        if (first) {
            NotificationChannel ch = new NotificationChannel("music", T.t("Música"), NotificationManager.IMPORTANCE_LOW);
            getSystemService(NotificationManager.class).createNotificationChannel(ch);
        }
        try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(ID, build(m), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            else startForeground(ID, build(m));
        } catch (IllegalStateException e) {
            // opened in the background: plays as long as Android allows
        }
        String a = i == null ? null : i.getAction();
        if ("toggle".equals(a)) m.toggle();
        else if ("next".equals(a)) m.next();
        else if ("previous".equals(a)) m.previous();
        return START_NOT_STICKY;
    }

    static void refresh() {
        Music m = Music.running();
        if (self != null && m != null && m.session != null) self.getSystemService(NotificationManager.class).notify(ID, self.build(m));
    }

    private Notification.Action action(int icon, String label, String name) {
        PendingIntent p = PendingIntent.getService(this, 0, new Intent(this, MusicService.class).setAction(name), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Action.Builder(Icon.createWithResource(this, icon), label, p).build();
    }

    private Notification build(Music m) {
        Music.Track t = m.track();
        Intent open = new Intent(this, MainActivity.class).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        Notification.Builder b = new Notification.Builder(this, "music")
                .setSmallIcon(R.drawable.ic_music).setOngoing(m.playing()).setShowWhen(false)
                .setContentTitle(t == null ? "Shield OS" : t.title).setContentText(t == null ? "" : t.artist)
                .setContentIntent(PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE))
                .addAction(action(R.drawable.ic_skip_prev, T.t("Anterior"), "previous"))
                .addAction(m.playing() ? action(R.drawable.ic_pause, T.t("Pausar"), "toggle") : action(R.drawable.ic_play, T.t("Tocar"), "toggle"))
                .addAction(action(R.drawable.ic_skip_next, T.t("Próxima"), "next"))
                .setStyle(new Notification.MediaStyle().setMediaSession(m.session.getSessionToken()).setShowActionsInCompactView(0, 1, 2));
        if (m.cover != null) b.setLargeIcon(m.cover);
        return b.build();
    }

    @Override
    public void onTaskRemoved(Intent i) {
        if (Music.running() != null) Music.running().stop();
    }

    @Override
    public void onDestroy() {
        self = null;
        super.onDestroy();
    }
}

package com.shield.app.hal;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

import com.shield.app.MainActivity;
import com.shield.app.R;
import com.shield.app.ui.T;

import java.util.Calendar;
import java.util.Map;

/**
 * Reminders of the Calendar: Android notifications at the time, even with Shield App closed or the phone
 * restarted. Only the next warning of each one is scheduled; when it rings, the next repetition is set.
 * The alarm only carries the id: what is shown comes from here, so another app cannot invent a reminder.
 */
public final class Reminders extends BroadcastReceiver {
    private static final String PREFS = "reminders", ACTION = "com.shield.app.REMIND", CHANNEL = "reminders";
    public static final String OPEN = "shield.open", ARG = "shield.arg";

    /** repeat: "", "day", "week", "month" or "year". */
    public static void set(Context c, String id, long when, String title, String text, String app, String arg, String repeat) {
        String line = when + "\t" + clean(title) + "\t" + clean(text) + "\t" + clean(app) + "\t" + clean(arg) + "\t" + clean(repeat);
        prefs(c).edit().putString(id, line).apply();
        schedule(c, id, when);
    }

    public static void set(Context c, String id, long when, String title, String text, String app, String arg) {
        set(c, id, when, title, text, app, arg, "");
    }

    public static void cancel(Context c, String id) {
        prefs(c).edit().remove(id).apply();
        AlarmManager am = c.getSystemService(AlarmManager.class);
        if (am != null) am.cancel(alarm(c, id));
    }

    /** Schedules everything again: after restarting the phone or updating the app. */
    public static void restore(Context c) {
        for (Map.Entry<String, ?> e : prefs(c).getAll().entrySet()) {
            String[] f = String.valueOf(e.getValue()).split("\t", -1);
            if (f.length < 6) continue;
            schedule(c, e.getKey(), Long.parseLong(f[0]));
        }
    }

    private static String clean(String s) { return s == null ? "" : s.replace('\t', ' ').replace('\n', ' '); }

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }

    private static PendingIntent alarm(Context c, String id) {
        Intent i = new Intent(c, Reminders.class).setAction(ACTION).putExtra("id", id);
        return PendingIntent.getBroadcast(c, id.hashCode(), i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private static void schedule(Context c, String id, long when) {
        AlarmManager am = c.getSystemService(AlarmManager.class);
        if (am == null) return;
        long at = Math.max(when, System.currentTimeMillis() + 1000);
        if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, alarm(c, id));
        else am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, alarm(c, id));
    }

    @Override
    public void onReceive(Context c, Intent i) {
        T.init(c, true);
        if (!ACTION.equals(i.getAction())) {  // the phone started or the app was updated
            restore(c);
            return;
        }
        String id = i.getStringExtra("id");
        String line = id == null ? null : prefs(c).getString(id, null);
        if (line == null) return;
        String[] f = line.split("\t", -1);
        if (f.length < 6) return;
        long when = Long.parseLong(f[0]);
        if (when > System.currentTimeMillis() + 60000) {  // too early: Android moved the alarm
            schedule(c, id, when);
            return;
        }
        if (when > System.currentTimeMillis() - 6 * 3600000L) show(c, id, f[1], f[2], f[3], f[4]);
        long next = next(when, f[5]);
        while (next > 0 && next <= System.currentTimeMillis()) next = next(next, f[5]);
        if (next > 0) {
            prefs(c).edit().putString(id, next + line.substring(f[0].length())).apply();
            schedule(c, id, next);
        } else prefs(c).edit().remove(id).apply();
    }

    static long next(long when, String repeat) {
        int field = repeat.equals("day") ? Calendar.DAY_OF_MONTH : repeat.equals("week") ? Calendar.WEEK_OF_YEAR
                : repeat.equals("month") ? Calendar.MONTH : repeat.equals("year") ? Calendar.YEAR : -1;
        if (field < 0) return 0;
        Calendar k = Calendar.getInstance();
        k.setTimeInMillis(when);
        k.add(field, 1);
        return k.getTimeInMillis();
    }

    private static void show(Context c, String id, String title, String text, String app, String arg) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm == null) return;
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, T.t("Lembretes"), NotificationManager.IMPORTANCE_HIGH));
        Intent open = new Intent(c, MainActivity.class).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(OPEN, app).putExtra(ARG, arg);
        PendingIntent tap = PendingIntent.getActivity(c, id.hashCode(), open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        // on the lock screen of the phone only "Reminder" shows up: the title may be private
        Notification hidden = new Notification.Builder(c, CHANNEL).setSmallIcon(R.drawable.ic_calendar).setContentTitle(T.t("Lembrete do Calendário")).build();
        Notification n = new Notification.Builder(c, CHANNEL)
                .setSmallIcon(R.drawable.ic_calendar).setContentTitle(title).setContentText(text)
                .setCategory(Notification.CATEGORY_REMINDER).setVisibility(Notification.VISIBILITY_PRIVATE).setPublicVersion(hidden)
                .setAutoCancel(true).setContentIntent(tap).build();
        nm.notify(id.hashCode(), n);
    }
}

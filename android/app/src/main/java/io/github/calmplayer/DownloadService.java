package io.github.calmplayer;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

/**
 * Keeps the app alive while downloads run (phones like Xiaomi kill background apps when the screen turns off),
 * with one ongoing notification: title, progress and a cancel button. The downloads themselves run in Dl's threads;
 * this service only watches Dl.jobs once a second and stops itself when none are left.
 */
public class DownloadService extends Service {
    static final String CHANNEL = "downloads", CANCEL = "io.github.calmplayer.CANCEL_DOWNLOADS";
    static final int ONGOING = 1, ASK_NOTIFY = 8;

    final Handler ui = new Handler(Looper.getMainLooper());
    final Runnable tick = this::tick;
    int lastStart;
    boolean foreground;

    /** Called with every new download; the download runs even if the service can't start. */
    static void kick(Context ctx) {
        Context app = ctx.getApplicationContext();
        try {
            app.startForegroundService(new Intent(app, DownloadService.class));
        } catch (Exception e) {
            android.util.Log.w("CalmDl", "could not start the download service", e);
        }
    }

    /** Android 13+: ask once to show download notifications. If refused, downloads still work, just silently. */
    static void askOnce(Activity a) {
        if (Build.VERSION.SDK_INT < 33) return;
        SharedPreferences p = a.getSharedPreferences("downloads", Context.MODE_PRIVATE);
        if (p.getBoolean("askedNotify", false)) return;
        if (a.checkSelfPermission("android.permission.POST_NOTIFICATIONS") == PackageManager.PERMISSION_GRANTED) return;
        p.edit().putBoolean("askedNotify", true).apply();
        a.runOnUiThread(() -> a.requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, ASK_NOTIFY));
    }

    /** A normal, dismissible "downloaded" notification. Safe from any thread. */
    static void done(Context ctx, String job, String title) {
        try {
            channel(ctx);
            Notification n = new Notification.Builder(ctx, CHANNEL)
                    .setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle("اتحمّل: " + (title == null || title.isEmpty() ? "Calm Player" : title))
                    .setContentIntent(open(ctx))
                    .setAutoCancel(true)
                    .build();
            manager(ctx).notify(2 + (String.valueOf(job).hashCode() & 0x3fffffff), n);
        } catch (Exception e) {
            android.util.Log.w("CalmDl", "could not show the finished notification", e);
        }
    }

    @Override
    public IBinder onBind(Intent i) { return null; }

    @Override
    public int onStartCommand(Intent i, int flags, int startId) {
        lastStart = startId;
        if (i != null && CANCEL.equals(i.getAction())) {
            for (Dl.Job j : Dl.jobs.values()) if ("run".equals(j.state)) j.cancel = true;
        } else {
            goForeground(); // every startForegroundService() must be answered with startForeground()
        }
        tick();
        return START_NOT_STICKY;
    }

    void goForeground() {
        try {
            channel(this);
            Notification n = current();
            if (n == null) n = progress("", 0, 0, 1);
            if (Build.VERSION.SDK_INT >= 29) startForeground(ONGOING, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            else startForeground(ONGOING, n);
            foreground = true;
        } catch (Exception e) {
            android.util.Log.w("CalmDl", "could not go foreground", e);
        }
    }

    /** At most once a second: refresh the notification, or stop when no download is left. */
    void tick() {
        ui.removeCallbacks(tick);
        Notification n = current();
        if (n == null) { stop(); return; }
        if (foreground) try { manager(this).notify(ONGOING, n); } catch (Exception ignored) {}
        ui.postDelayed(tick, 1000);
    }

    void stop() {
        ui.removeCallbacks(tick);
        if (foreground) { stopForeground(STOP_FOREGROUND_REMOVE); foreground = false; }
        stopSelfResult(lastStart); // keeps running if a new download was started meanwhile
    }

    /** The progress notification for the running (not cancelled) downloads, or null when there are none. */
    Notification current() {
        int count = 0;
        long got = 0, total = 0;
        String title = "";
        for (Dl.Job j : Dl.jobs.values()) {
            if (!"run".equals(j.state) || j.cancel) continue;
            if (count++ == 0) title = j.title;
            got += j.got;
            long t = j.total;
            Dl.Opt o = j.opt;
            if (o != null && o.audioUrl != null && o.size > t) t = o.size; // joined video: picture then sound
            total += t;
        }
        return count == 0 ? null : progress(title, got, total, count);
    }

    Notification progress(String title, long got, long total, int count) {
        String name = title == null || title.isEmpty() ? "Calm Player" : title;
        PendingIntent cancel = PendingIntent.getService(this, 1, new Intent(this, DownloadService.class).setAction(CANCEL),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder b = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle(count > 1 ? name + " (+" + (count - 1) + ")" : name)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setContentIntent(open(this))
                .addAction(new Notification.Action.Builder(
                        Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel), "إلغاء", cancel).build());
        if (total > 0 && got >= total) {
            b.setContentText("بيجهّز الملف…").setProgress(0, 0, true);
        } else if (total > 0) {
            int pct = (int) Math.min(100, got * 100 / total);
            b.setContentText("بيحمّل… " + pct + "٪").setProgress(100, pct, false);
        } else {
            b.setContentText("بيحمّل…").setProgress(0, 0, true);
        }
        if (Build.VERSION.SDK_INT >= 31) b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        return b.build();
    }

    /** Android 15+ limits dataSync services to 6 hours a day: give up the notification, downloads keep going. */
    @Override
    public void onTimeout(int startId, int fgsType) { stop(); }

    @Override
    public void onDestroy() {
        ui.removeCallbacks(tick);
        super.onDestroy();
    }

    static PendingIntent open(Context ctx) {
        Intent i = new Intent(ctx, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return PendingIntent.getActivity(ctx, 0, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    static NotificationManager manager(Context ctx) {
        return (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
    }

    static void channel(Context ctx) {
        NotificationChannel c = new NotificationChannel(CHANNEL, "التحميلات", NotificationManager.IMPORTANCE_LOW);
        manager(ctx).createNotificationChannel(c);
    }
}

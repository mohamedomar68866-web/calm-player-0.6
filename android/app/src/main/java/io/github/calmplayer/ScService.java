package io.github.calmplayer;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.Icon;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

import org.json.JSONObject;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Keeps SoundCloud playing with the screen off, with lock-screen and notification controls.
 * The sound itself comes from SoundCloud's own player inside the page; the page says what is playing (op "scNow"),
 * and this service sends back what was pressed (MainActivity.scCommand). It also pauses for calls, for sound from
 * other apps, and when headphones are unplugged.
 */
public class ScService extends Service {
    static final String CHANNEL = "soundcloud";
    static final int NOTE = 3;
    static final long IDLE = 10 * 60 * 1000; // paused this long: let go of the notification
    static volatile JSONObject now; // what the page said last
    static ScService self;

    final Handler ui = new Handler(Looper.getMainLooper());
    final Runnable idle = this::finish;
    MediaSession session;
    AudioManager audio;
    AudioFocusRequest focus;
    boolean hasFocus, resumeOnFocus, noisyOn;
    long pausedAt; // when this service last asked the page to pause; what the page says just after may still be from before
    PowerManager.WakeLock wake;
    String artUrl = "";
    Bitmap art;

    final AudioManager.OnAudioFocusChangeListener onFocus = change -> {
        if (change == AudioManager.AUDIOFOCUS_GAIN) {
            hasFocus = true;
            if (resumeOnFocus) { resumeOnFocus = false; MainActivity.scCommand("play"); }
        } else if (change == AudioManager.AUDIOFOCUS_LOSS) {
            hasFocus = false; resumeOnFocus = false;
            pause();
        } else if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
            hasFocus = false;
            if (playing()) { resumeOnFocus = true; pause(); }
        } // a short sound (CAN_DUCK): Android lowers the volume by itself
    };
    final BroadcastReceiver noisy = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { pause(); }
    };

    void pause() { pausedAt = android.os.SystemClock.elapsedRealtime(); MainActivity.scCommand("pause"); }

    /** From the page, on any thread. state: play, pause or stop. */
    static void update(Context ctx, JSONObject o) {
        Context app = ctx.getApplicationContext();
        new Handler(Looper.getMainLooper()).post(() -> {
            String st = o.optString("state");
            now = o;
            if (st.equals("stop")) { MainActivity.scQueue.clear(); if (self != null) self.finish(); return; }
            if (self != null) { self.show(); return; }
            if (!st.equals("play")) return; // nothing was playing yet
            try { app.startForegroundService(new Intent(app, ScService.class)); }
            catch (Exception e) { android.util.Log.w("CalmSc", "could not start the playback service", e); }
        });
    }

    static boolean playing() { JSONObject o = now; return o != null && o.optString("state").equals("play"); }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override
    public void onCreate() {
        super.onCreate();
        self = this;
        audio = (AudioManager) getSystemService(AUDIO_SERVICE);
        wake = ((PowerManager) getSystemService(POWER_SERVICE)).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "calm:soundcloud");
        wake.setReferenceCounted(false);
        session = new MediaSession(this, "calm-soundcloud");
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { MainActivity.scCommand("play"); }
            @Override public void onPause() { MainActivity.scCommand("pause"); }
            @Override public void onStop() { MainActivity.scCommand("pause"); }
            @Override public void onSkipToNext() { MainActivity.scCommand("next"); }
            @Override public void onSkipToPrevious() { MainActivity.scCommand("prev"); }
            @Override public void onSeekTo(long ms) { MainActivity.scCommand("seek:" + Math.max(0, ms)); }
        });
        NotificationChannel c = new NotificationChannel(CHANNEL, "تشغيل SoundCloud", NotificationManager.IMPORTANCE_LOW);
        c.setShowBadge(false);
        notes().createNotificationChannel(c);
    }

    NotificationManager notes() { return (NotificationManager) getSystemService(NOTIFICATION_SERVICE); }

    @Override
    public int onStartCommand(Intent i, int flags, int startId) {
        String cmd = i == null ? null : i.getAction();
        if (cmd != null) { MainActivity.scCommand(cmd); return START_NOT_STICKY; }
        try {
            // every startForegroundService() must be answered with startForeground()
            if (Build.VERSION.SDK_INT >= 29) startForeground(NOTE, note(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            else startForeground(NOTE, note());
        } catch (Exception e) {
            android.util.Log.w("CalmSc", "could not go foreground", e);
        }
        if (now == null || now.optString("state").equals("stop")) finish(); // stopped while the service was starting
        else show();
        return START_NOT_STICKY;
    }

    void show() {
        JSONObject o = now;
        if (o == null || session == null) return;
        boolean play = playing();
        long dur = o.optLong("dur");
        MediaMetadata.Builder md = new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, o.optString("title"))
                .putString(MediaMetadata.METADATA_KEY_ARTIST, o.optString("artist"))
                .putLong(MediaMetadata.METADATA_KEY_DURATION, dur);
        String url = o.optString("art");
        if (!url.equals(artUrl)) { artUrl = url; art = null; loadArt(url); }
        if (art != null) md.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, art);
        session.setMetadata(md.build());
        long can = PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_STOP | PlaybackState.ACTION_SEEK_TO;
        if (o.optBoolean("next")) can |= PlaybackState.ACTION_SKIP_TO_NEXT;
        if (o.optBoolean("prev")) can |= PlaybackState.ACTION_SKIP_TO_PREVIOUS;
        session.setPlaybackState(new PlaybackState.Builder().setActions(can)
                .setState(play ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED, o.optLong("pos"), play ? (float) o.optDouble("rate", 1) : 0f).build());
        session.setActive(true);
        ui.removeCallbacks(idle);
        if (play) {
            if (!wake.isHeld()) wake.acquire();
            if (pausedAt > 0 && android.os.SystemClock.elapsedRealtime() - pausedAt < 1500) {
                ui.postDelayed(this::show, 1600); // our pause is still on its way
            } else {
                resumeOnFocus = false;
                if (!hasFocus) askFocus();
            }
            if (!noisyOn) { registerNoisy(); noisyOn = true; }
        } else {
            if (wake.isHeld()) wake.release();
            ui.postDelayed(idle, IDLE);
        }
        try { notes().notify(NOTE, note()); } catch (Exception ignored) {}
    }

    void registerNoisy() {
        IntentFilter f = new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(noisy, f, Context.RECEIVER_NOT_EXPORTED); // system broadcasts still arrive
        else registerReceiver(noisy, f);
    }

    void askFocus() {
        if (focus == null) focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setOnAudioFocusChangeListener(onFocus, ui).build();
        hasFocus = audio.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
        if (!hasFocus) pause(); // e.g. during a call
    }

    Notification.Action action(int icon, String label, String cmd, int code) {
        PendingIntent pi = PendingIntent.getService(this, code, new Intent(this, ScService.class).setAction(cmd), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Action.Builder(Icon.createWithResource(this, icon), label, pi).build();
    }

    Notification note() {
        JSONObject o = now == null ? new JSONObject() : now;
        boolean play = playing();
        Intent open = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        Notification.Builder b = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(play ? android.R.drawable.ic_media_play : android.R.drawable.ic_media_pause)
                .setContentTitle(o.optString("title", "SoundCloud"))
                .setContentText(o.optString("artist"))
                .setContentIntent(PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT))
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setOnlyAlertOnce(true).setShowWhen(false).setOngoing(play);
        int n = 0, main = 0;
        if (o.optBoolean("prev")) { b.addAction(action(android.R.drawable.ic_media_previous, "السابق", "prev", 11)); n++; }
        main = n++;
        b.addAction(play ? action(android.R.drawable.ic_media_pause, "إيقاف مؤقت", "pause", 12) : action(android.R.drawable.ic_media_play, "تشغيل", "play", 13));
        if (o.optBoolean("next")) { b.addAction(action(android.R.drawable.ic_media_next, "التالي", "next", 14)); n++; }
        int[] small = new int[n];
        for (int k = 0; k < n; k++) small[k] = k;
        if (art != null) b.setLargeIcon(art);
        b.setStyle(new Notification.MediaStyle().setMediaSession(session.getSessionToken()).setShowActionsInCompactView(small));
        if (Build.VERSION.SDK_INT >= 31) b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        return b.build();
    }

    /** The track's picture, only from SoundCloud's own picture host. */
    void loadArt(String url) {
        if (!url.matches("https://[\\w-]+\\.sndcdn\\.com/[\\w./-]+")) return;
        new Thread(() -> {
            Bitmap b = null;
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                c.setConnectTimeout(8000);
                c.setReadTimeout(8000);
                try (InputStream in = c.getInputStream()) { b = BitmapFactory.decodeStream(in); }
                c.disconnect();
            } catch (Exception ignored) {}
            final Bitmap got = b;
            if (got != null) ui.post(() -> { if (self == this && url.equals(artUrl)) { art = got; show(); } });
        }, "calm-sc-art").start();
    }

    void finish() {
        if (self == this) self = null; // a track started right after this gets a service of its own
        ui.removeCallbacks(idle);
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override
    public void onTaskRemoved(Intent root) {
        // the page (and its player) goes away with the app's screen
        super.onTaskRemoved(root);
        finish();
    }

    @Override
    public void onDestroy() {
        if (self == this) self = null;
        MainActivity.scOver();
        ui.removeCallbacksAndMessages(null);
        if (noisyOn) { try { unregisterReceiver(noisy); } catch (Exception ignored) {} }
        if (focus != null) audio.abandonAudioFocusRequest(focus);
        if (wake != null && wake.isHeld()) wake.release();
        if (session != null) { session.setActive(false); session.release(); session = null; }
        super.onDestroy();
    }
}

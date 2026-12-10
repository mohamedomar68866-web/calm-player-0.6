package io.github.calmplayer;

import android.app.PendingIntent;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.session.MediaSession;
import androidx.media3.session.MediaSessionService;

import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;

import java.util.ArrayList;
import java.util.List;

/**
 * Plays phone audio files so they keep going with the screen off or the app closed,
 * with lock-screen and notification controls. It also remembers where you stopped
 * (SharedPreferences "positions": id_pos, id_dur, id_done), even when no screen is open.
 */
public class PlaybackService extends MediaSessionService {
    static final long JUMP = 10_000;
    ExoPlayer player;
    MediaSession session;
    SharedPreferences prefs;
    boolean ended; // the current file reached its end: don't overwrite "done" with a position
    final Handler handler = new Handler(Looper.getMainLooper());
    final Runnable tick = new Runnable() {
        @Override public void run() { save(false); handler.postDelayed(this, 5000); }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        prefs = getSharedPreferences("positions", MODE_PRIVATE);
        player = new ExoPlayer.Builder(this)
                .setSeekBackIncrementMs(JUMP)
                .setSeekForwardIncrementMs(JUMP)
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                        .build(), true) // pause when a call or another sound takes over
                .setHandleAudioBecomingNoisy(true) // pause when headphones are unplugged
                .setWakeMode(C.WAKE_MODE_LOCAL) // keep the phone awake enough to play with the screen off
                .build();
        player.addListener(new Player.Listener() {
            @Override public void onMediaItemTransition(MediaItem item, int reason) { ended = false; }
            @Override public void onIsPlayingChanged(boolean playing) {
                handler.removeCallbacks(tick);
                if (playing) handler.postDelayed(tick, 5000); else save(false);
            }
            @Override public void onPlaybackStateChanged(int s) {
                String key = key();
                if (s == Player.STATE_READY && key != null && player.getDuration() > 0)
                    prefs.edit().putLong(key + "_dur", player.getDuration()).apply();
                if (s == Player.STATE_ENDED) {
                    save(true);
                    ended = true;
                    // let open screens see the end first, then drop the notification and stop
                    handler.post(() -> { if (player != null) { player.stop(); player.clearMediaItems(); } stopSelf(); });
                }
            }
        });

        // tapping the notification opens the player screen for whatever is playing
        Intent open = new Intent(this, PlayerActivity.class).putExtra(PlayerActivity.ATTACH, true);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        session = new MediaSession.Builder(this, player)
                .setSessionActivity(pi)
                .setCallback(new MediaSession.Callback() {
                    @Override
                    public ListenableFuture<List<MediaItem>> onAddMediaItems(MediaSession s, MediaSession.ControllerInfo c, List<MediaItem> items) {
                        save(false); // the file playing now is about to be replaced: keep its place
                        // only files from the phone's audio library, found again from their id ("a45")
                        List<MediaItem> out = new ArrayList<>();
                        for (MediaItem m : items) {
                            Uri u = m.mediaId.startsWith("a") ? MainActivity.mediaUri(m.mediaId) : null;
                            if (u == null) return Futures.immediateFailedFuture(new UnsupportedOperationException("badid"));
                            out.add(m.buildUpon().setUri(u).build());
                        }
                        return Futures.immediateFuture(out);
                    }
                })
                .build();
    }

    String key() {
        MediaItem m = player == null ? null : player.getCurrentMediaItem();
        return m == null || m.mediaId.isEmpty() ? null : m.mediaId;
    }

    void save(boolean done) {
        String key = key();
        if (key == null || ended) return;
        long pos = player.getCurrentPosition();
        SharedPreferences.Editor e = prefs.edit();
        if (done) e.putLong(key + "_pos", 0).putBoolean(key + "_done", true);
        else if (pos > 0) e.putLong(key + "_pos", pos).putBoolean(key + "_done", false);
        e.apply();
    }

    @Override
    public MediaSession onGetSession(MediaSession.ControllerInfo controllerInfo) {
        return session;
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        // the app was swiped away: keep playing if it is playing, otherwise close quietly
        super.onTaskRemoved(rootIntent);
        save(false);
        if (player == null || !player.getPlayWhenReady() || player.getMediaItemCount() == 0) stopSelf();
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        save(false);
        if (session != null) { session.release(); session = null; }
        if (player != null) { player.release(); player = null; }
        super.onDestroy();
    }
}

package io.github.calmplayer;

import android.app.Activity;
import android.content.ComponentName;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.session.MediaController;
import androidx.media3.session.SessionToken;
import androidx.media3.ui.PlayerView;

import com.google.common.util.concurrent.ListenableFuture;

/**
 * Plays a phone file in place (any size, no copy) inside Calm Player with ExoPlayer:
 * seek bar, speed, double-tap the sides to jump 10 s, and it remembers where you stopped.
 * Audio plays through PlaybackService, so it keeps going with the screen off or the app closed;
 * this screen is then only its remote control.
 */
public class PlayerActivity extends Activity {
    static final long JUMP = 10_000;
    /** Opened from the playback notification: show whatever audio is playing now. */
    static final String ATTACH = "attach";
    Player player;
    PlayerView view;
    TextView title, hint;
    SharedPreferences prefs;
    String key;
    boolean ended, audio;
    ListenableFuture<MediaController> controllerFuture;
    Player.Listener audioListener;
    final Handler handler = new Handler(Looper.getMainLooper());
    final Runnable tick = new Runnable() {
        @Override public void run() { save(false); handler.postDelayed(this, 5000); }
    };
    final Runnable hideHint = () -> { if (hint != null) hint.setVisibility(View.GONE); };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        String id = getIntent().getStringExtra("id");
        Uri uri = getIntent().getData();
        boolean attach = getIntent().getBooleanExtra(ATTACH, false);
        if (!attach && (id == null || uri == null)) { finish(); return; }
        key = id;
        prefs = getSharedPreferences("positions", MODE_PRIVATE);
        audio = attach || id.startsWith("a");

        // video keeps the screen on; audio lets it turn off and keeps playing
        if (!audio) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        view = new PlayerView(this);
        view.setShowNextButton(false);
        view.setShowPreviousButton(false);
        view.setShowFastForwardButton(true);
        view.setShowRewindButton(true);
        view.setShowSubtitleButton(true);
        view.setControllerShowTimeoutMs(3500);
        view.setKeepScreenOn(!audio);
        root.addView(view, new FrameLayout.LayoutParams(-1, -1));

        title = new TextView(this);
        title.setText(getIntent().getStringExtra("title"));
        title.setTextColor(Color.WHITE);
        title.setTextSize(audio ? 20 : 16);
        title.setShadowLayer(6, 0, 0, Color.BLACK);
        title.setPadding(40, audio ? 160 : 40, 40, 40); // audio: title above the controls, not on top of them
        title.setGravity(audio ? Gravity.CENTER_HORIZONTAL : Gravity.START);
        root.addView(title, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        hint = new TextView(this);
        hint.setTextColor(Color.WHITE);
        hint.setTextSize(18);
        hint.setBackgroundColor(0x88000000);
        hint.setPadding(36, 18, 36, 18);
        hint.setVisibility(View.GONE);
        root.addView(hint, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        setContentView(root);

        if (!audio) {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
            immersive();
            // the title shows only together with the controls
            view.setControllerVisibilityListener((PlayerView.ControllerVisibilityListener) v -> title.setVisibility(v));
        } else {
            view.setControllerShowTimeoutMs(0); // audio: keep the controls on screen
            view.setControllerHideOnTouch(false);
        }
        setupGestures();
        if (audio) { connectAudio(id, uri, getIntent().getStringExtra("title")); return; }

        ExoPlayer exo = new ExoPlayer.Builder(this)
                .setSeekBackIncrementMs(JUMP)
                .setSeekForwardIncrementMs(JUMP)
                .setHandleAudioBecomingNoisy(true) // pause when headphones are unplugged
                .build();
        player = exo;
        view.setPlayer(player);
        player.setMediaItem(MediaItem.fromUri(uri));
        long start = prefs.getLong(key + "_pos", 0);
        boolean done = prefs.getBoolean(key + "_done", false);
        long dur = prefs.getLong(key + "_dur", 0);
        boolean resume = !done && start > 0 && (dur == 0 || start < dur - 3000);
        if (resume) player.seekTo(start);
        player.addListener(new Player.Listener() {
            @Override public void onPlaybackStateChanged(int s) {
                if (s == Player.STATE_READY && player.getDuration() > 0)
                    prefs.edit().putLong(key + "_dur", player.getDuration()).apply();
                if (s == Player.STATE_ENDED) { save(true); ended = true; finish(); }
            }
            @Override public void onPlayerError(PlaybackException e) {
                Toast.makeText(PlayerActivity.this, "مقدرتش أشغّل الملف ده", Toast.LENGTH_LONG).show();
                finish();
            }
        });
        player.setPlayWhenReady(true);
        player.prepare();
        if (resume) flash("كمّلت من " + time(start));
        handler.postDelayed(tick, 5000);
    }

    /** Audio: connect to PlaybackService and play the file there (or just show it if it is already playing). */
    void connectAudio(String id, Uri uri, String name) {
        SessionToken token = new SessionToken(this, new ComponentName(this, PlaybackService.class));
        controllerFuture = new MediaController.Builder(this, token)
                .setListener(new MediaController.Listener() {
                    @Override public void onDisconnected(MediaController c) { finish(); }
                })
                .buildAsync();
        controllerFuture.addListener(() -> {
            if (isFinishing() || isDestroyed()) return; // released in onDestroy
            MediaController c;
            try { c = controllerFuture.get(); }
            catch (Exception e) { failed(); return; }
            MediaItem cur = c.getCurrentMediaItem();
            boolean playingThis = cur != null && c.getPlaybackState() != Player.STATE_IDLE && c.getPlaybackState() != Player.STATE_ENDED
                    && (id == null || id.equals(cur.mediaId));
            if (id == null && !playingThis) { finish(); return; } // from the notification, but nothing is playing any more
            player = c;
            view.setPlayer(c);
            if (playingThis) {
                key = cur.mediaId;
                if (cur.mediaMetadata.title != null) title.setText(cur.mediaMetadata.title);
                if (id != null) c.play(); // she picked this file again: go on; from the notification: leave it as it is
            } else {
                long start = prefs.getLong(key + "_pos", 0);
                boolean done = prefs.getBoolean(key + "_done", false);
                long dur = prefs.getLong(key + "_dur", 0);
                boolean resume = !done && start > 0 && (dur == 0 || start < dur - 3000);
                MediaItem item = new MediaItem.Builder()
                        .setMediaId(key)
                        .setUri(uri)
                        .setMediaMetadata(new MediaMetadata.Builder().setTitle(name).build())
                        .build();
                c.setMediaItem(item, resume ? start : 0);
                c.setPlayWhenReady(true);
                c.prepare();
                if (resume) flash("كمّلت من " + time(start));
            }
            audioListener = new Player.Listener() {
                @Override public void onEvents(Player p, Player.Events ev) {
                    // finished (the service saves "done"), or the service let go of the file
                    if (p.getPlaybackState() == Player.STATE_ENDED || p.getMediaItemCount() == 0) finish();
                }
                @Override public void onPlayerError(PlaybackException e) { failed(); }
            };
            c.addListener(audioListener);
        }, handler::post);
    }

    void failed() {
        Toast.makeText(this, "مقدرتش أشغّل الملف ده", Toast.LENGTH_LONG).show();
        finish();
    }

    void setupGestures() {
        // double-tap the left/right side to jump 10 seconds, the middle to pause; single tap shows or hides the controls
        GestureDetector g = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onSingleTapConfirmed(MotionEvent e) {
                if (view.isControllerFullyVisible()) view.hideController(); else view.showController();
                return true;
            }
            @Override public boolean onDoubleTap(MotionEvent e) {
                if (player == null) return true;
                float x = e.getX(), w = view.getWidth();
                if (x < w * 0.4f) { player.seekBack(); flash("⏪ 10 ثواني"); }
                else if (x > w * 0.6f) { player.seekForward(); flash("10 ثواني ⏩"); }
                else { if (player.isPlaying()) player.pause(); else player.play(); }
                return true;
            }
        });
        // taps on the video area go to the gestures; the control bar itself still gets its own taps
        view.setOnTouchListener((v, e) -> { g.onTouchEvent(e); return true; });
    }

    void flash(String s) {
        hint.setText(s);
        hint.setVisibility(View.VISIBLE);
        handler.removeCallbacks(hideHint);
        handler.postDelayed(hideHint, 1200);
    }

    static String time(long ms) {
        long s = ms / 1000, h = s / 3600, m = (s % 3600) / 60, x = s % 60;
        return h > 0 ? String.format("%d:%02d:%02d", h, m, x) : String.format("%d:%02d", m, x);
    }

    void immersive() {
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }

    /** Video only: audio positions are saved by PlaybackService. */
    void save(boolean done) {
        if (audio || player == null || prefs == null || ended) return;
        long pos = player.getCurrentPosition();
        SharedPreferences.Editor e = prefs.edit();
        if (done) e.putLong(key + "_pos", 0).putBoolean(key + "_done", true);
        else if (pos > 0) e.putLong(key + "_pos", pos).putBoolean(key + "_done", false);
        e.apply();
    }

    @Override
    public void onWindowFocusChanged(boolean has) {
        super.onWindowFocusChanged(has);
        if (has && player != null && !audio) immersive();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (audio) return; // audio keeps playing in the background
        save(false);
        if (player != null) player.pause();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (audio) {
            // only let go of the remote control; the service keeps playing
            if (player != null && audioListener != null) player.removeListener(audioListener);
            if (view != null) view.setPlayer(null);
            player = null;
            if (controllerFuture != null) MediaController.releaseFuture(controllerFuture);
        } else if (player != null) { save(false); player.release(); player = null; }
        super.onDestroy();
    }
}

package io.github.calmplayer;

import android.app.Activity;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.MediaController;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.VideoView;

/** Plays a phone file in place (any size, no copy) inside Calm Player, and remembers where you stopped. */
public class PlayerActivity extends Activity {
    VideoView video;
    MediaController controls;
    SharedPreferences prefs;
    String key;
    final Handler handler = new Handler(Looper.getMainLooper());
    final Runnable tick = new Runnable() {
        @Override public void run() { save(false); handler.postDelayed(this, 5000); }
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        String id = getIntent().getStringExtra("id");
        Uri uri = getIntent().getData();
        if (id == null || uri == null) { finish(); return; }
        key = id;
        prefs = getSharedPreferences("positions", MODE_PRIVATE);
        boolean audio = id.startsWith("a");

        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        video = new VideoView(this);
        root.addView(video, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT, Gravity.CENTER));
        if (audio) {
            TextView t = new TextView(this);
            t.setText(getIntent().getStringExtra("title"));
            t.setTextColor(Color.WHITE);
            t.setTextSize(20);
            t.setGravity(Gravity.CENTER);
            t.setPadding(48, 48, 48, 48);
            root.addView(t, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        } else {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        }
        setContentView(root);

        controls = new MediaController(this);
        controls.setAnchorView(root);
        video.setMediaController(controls);
        root.setOnClickListener(v -> { if (controls.isShowing()) controls.hide(); else controls.show(4000); });

        video.setOnPreparedListener(mp -> {
            int dur = video.getDuration();
            prefs.edit().putLong(key + "_dur", dur).apply();
            long start = prefs.getLong(key + "_pos", 0);
            boolean done = prefs.getBoolean(key + "_done", false);
            if (!done && start > 0 && start < dur - 3000) video.seekTo((int) start);
            video.start();
            controls.show(3000);
            handler.postDelayed(tick, 5000);
        });
        video.setOnCompletionListener(mp -> { save(true); finish(); });
        video.setOnErrorListener((mp, what, extra) -> {
            Toast.makeText(this, "مقدرتش أشغّل الملف ده", Toast.LENGTH_LONG).show();
            finish();
            return true;
        });
        video.setVideoURI(uri);
    }

    void save(boolean done) {
        if (video == null || prefs == null) return;
        int pos = video.getCurrentPosition();
        SharedPreferences.Editor e = prefs.edit();
        if (done) e.putLong(key + "_pos", 0).putBoolean(key + "_done", true);
        else if (pos > 0) e.putLong(key + "_pos", pos).putBoolean(key + "_done", false);
        e.apply();
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(tick);
        save(false);
        if (video != null) video.pause();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(tick);
        super.onDestroy();
    }
}

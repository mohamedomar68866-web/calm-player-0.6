package io.github.calmplayer;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;

import com.google.androidbrowserhelper.trusted.LauncherActivity;

/** Turns a shared YouTube link into Calm Player's "?text=" launch URL and opens it in the Trusted Web Activity. */
public class MainActivity extends Activity {
    static final String HOME = "https://mohamedomar68866-web.github.io/calm-player-0.6/";

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        String url = HOME;
        Intent in = getIntent();
        if (in != null && Intent.ACTION_SEND.equals(in.getAction())) {
            String t = in.getStringExtra(Intent.EXTRA_TEXT);
            if (t != null && t.length() < 2000) url = HOME + "?text=" + Uri.encode(t);
        }
        Intent out = new Intent(this, LauncherActivity.class);
        out.setAction(Intent.ACTION_VIEW);
        out.setData(Uri.parse(url));
        out.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(out);
        finish();
    }
}

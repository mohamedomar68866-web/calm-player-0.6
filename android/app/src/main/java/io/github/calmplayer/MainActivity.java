package io.github.calmplayer;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.WindowManager;

import org.mozilla.geckoview.AllowOrDeny;
import org.mozilla.geckoview.ContentBlocking;
import org.mozilla.geckoview.GeckoResult;
import org.mozilla.geckoview.GeckoRuntime;
import org.mozilla.geckoview.GeckoRuntimeSettings;
import org.mozilla.geckoview.GeckoSession;
import org.mozilla.geckoview.GeckoSessionSettings;
import org.mozilla.geckoview.GeckoView;
import org.mozilla.geckoview.WebResponse;

import android.database.Cursor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Map;

/**
 * Calm Player on its own copy of Mozilla's engine (GeckoView).
 * App blockers see only this app, Google sees a real browser for sign-in,
 * and navigation is locked to the Calm Player site plus Google sign-in pages.
 */
public class MainActivity extends Activity {
    static final String HOME = "https://mohamedomar68866-web.github.io/calm-player-0.6/";
    static final int PICK = 1, SAVE = 2;
    static GeckoRuntime runtime;

    final Handler ui = new Handler(Looper.getMainLooper());
    GeckoView view;
    GeckoSession session;
    boolean canGoBack, fullscreen;

    GeckoSession.PromptDelegate.FilePrompt pendingFile;
    GeckoResult<GeckoSession.PromptDelegate.PromptResponse> pendingFileResult;
    WebResponse pendingDownload;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(Color.parseColor("#0e1311"));
        getWindow().setNavigationBarColor(Color.parseColor("#0e1311"));
        view = new GeckoView(this);
        setContentView(view);

        if (runtime == null) {
            GeckoRuntimeSettings settings = new GeckoRuntimeSettings.Builder()
                    .contentBlocking(new ContentBlocking.Settings.Builder()
                            // the YouTube player is embedded in our page, so it needs its own (YouTube) cookies to see the user's sign-in
                            .cookieBehavior(ContentBlocking.CookieBehavior.ACCEPT_ALL)
                            .antiTracking(ContentBlocking.AntiTracking.NONE)
                            .build())
                    .aboutConfigEnabled(false)
                    .build();
            runtime = GeckoRuntime.create(getApplicationContext(), settings);
            // built-in helper: reads public channel pages from YouTube for Calm Player (no API key needed)
            runtime.getWebExtensionController()
                    .ensureBuiltIn("resource://android/assets/calmext/", "calm@calmplayer")
                    .accept(ext -> {}, e -> {});
        }

        session = new GeckoSession(new GeckoSessionSettings.Builder()
                .usePrivateMode(false)
                .userAgentMode(GeckoSessionSettings.USER_AGENT_MODE_MOBILE)
                .build());
        session.setNavigationDelegate(new Nav());
        session.setContentDelegate(new Content());
        session.setPromptDelegate(new Prompts());
        session.setPermissionDelegate(new Permissions());
        session.open(runtime);
        view.setSession(session);
        session.loadUri(startUrl(getIntent()));
        clearPicked();
    }

    static String startUrl(Intent i) {
        if (i != null && Intent.ACTION_SEND.equals(i.getAction())) {
            String t = i.getStringExtra(Intent.EXTRA_TEXT);
            if (t != null && t.length() < 2000) return HOME + "?text=" + Uri.encode(t);
        }
        return HOME;
    }

    /** Pages the app may open at top level. Everything else (YouTube itself, other sites) is refused. */
    static boolean allowed(String u) {
        if (u == null) return false;
        if (u.startsWith(HOME) || u.startsWith("about:") || u.startsWith("blob:") || u.startsWith("data:")) return true;
        Uri x = Uri.parse(u);
        String h = x.getHost(), p = x.getPath() == null ? "" : x.getPath();
        if (h == null || !"https".equals(x.getScheme())) return false;
        h = h.toLowerCase();
        if (h.equals("accounts.google.com") || h.startsWith("accounts.google.")) return true;
        if (h.equals("accounts.youtube.com") || h.equals("consent.youtube.com") || h.equals("consent.google.com")) return true;
        if (h.equals("www.google.com") && (p.startsWith("/accounts") || p.startsWith("/recaptcha") || p.startsWith("/sorry"))) return true;
        if (isYouTube(h) && p.startsWith("/signin")) return true;
        return false;
    }

    static boolean isYouTube(String h) {
        return h.equals("youtube.com") || h.equals("www.youtube.com") || h.equals("m.youtube.com");
    }

    class Nav implements GeckoSession.NavigationDelegate {
        @Override
        public GeckoResult<AllowOrDeny> onLoadRequest(GeckoSession s, LoadRequest r) {
            if (allowed(r.uri)) return GeckoResult.fromValue(AllowOrDeny.ALLOW);
            Uri x = Uri.parse(r.uri);
            String h = x.getHost() == null ? "" : x.getHost().toLowerCase();
            if (isYouTube(h) || h.endsWith(".youtube.com") || h.equals("youtu.be")) {
                // never open YouTube itself; e.g. the end of Google sign-in lands here: go back to Calm Player
                ui.post(() -> s.loadUri(HOME));
            } else if ("https".equals(x.getScheme()) && r.isDirectNavigation == false) {
                // a normal link on the page (privacy terms, report a problem): open it outside the app
                ui.post(() -> { try { startActivity(new Intent(Intent.ACTION_VIEW, x)); } catch (Exception ignored) {} });
            }
            return GeckoResult.fromValue(AllowOrDeny.DENY);
        }

        @Override
        public GeckoResult<AllowOrDeny> onSubframeLoadRequest(GeckoSession s, LoadRequest r) {
            return GeckoResult.fromValue(AllowOrDeny.ALLOW); // the embedded YouTube player lives in a frame
        }

        @Override
        public GeckoResult<GeckoSession> onNewSession(GeckoSession s, String uri) {
            if (allowed(uri)) {
                ui.post(() -> s.loadUri(uri)); // open sign-in in the same screen
            } else {
                Uri x = Uri.parse(uri);
                String h = x.getHost() == null ? "" : x.getHost().toLowerCase();
                if ("https".equals(x.getScheme()) && !isYouTube(h) && !h.endsWith(".youtube.com") && !h.equals("youtu.be")) {
                    ui.post(() -> { try { startActivity(new Intent(Intent.ACTION_VIEW, x)); } catch (Exception ignored) {} });
                }
            }
            return null; // never open new windows inside the app
        }

        @Override
        public void onCanGoBack(GeckoSession s, boolean can) { canGoBack = can; }
    }

    class Content implements GeckoSession.ContentDelegate {
        @Override
        public void onFullScreen(GeckoSession s, boolean full) {
            fullscreen = full;
            View d = getWindow().getDecorView();
            if (full) {
                getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
                d.setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
                setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
            } else {
                getWindow().clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
                d.setSystemUiVisibility(0);
                setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
            }
        }

        @Override
        public void onExternalResponse(GeckoSession s, WebResponse r) {
            // a download, e.g. the backup file: ask where to save it
            if (pendingDownload != null) closeQuietly(pendingDownload.body);
            pendingDownload = r;
            String type = header(r, "Content-Type");
            if (type == null || type.isEmpty()) type = "application/octet-stream";
            type = type.split(";")[0].trim();
            String name = fileName(header(r, "Content-Disposition"));
            if (name == null) name = type.contains("json") ? "calm-player-backup.json" : "calm-player-file";
            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType(type);
            i.putExtra(Intent.EXTRA_TITLE, name);
            try { startActivityForResult(i, SAVE); } catch (Exception e) { closeQuietly(r.body); pendingDownload = null; }
        }

        @Override
        public void onCrash(GeckoSession s) { recreate(); }

        @Override
        public void onKill(GeckoSession s) { recreate(); }
    }

    class Prompts implements GeckoSession.PromptDelegate {
        @Override
        public GeckoResult<PromptResponse> onAlertPrompt(GeckoSession s, AlertPrompt p) {
            GeckoResult<PromptResponse> res = new GeckoResult<>();
            new AlertDialog.Builder(MainActivity.this)
                    .setMessage(p.message)
                    .setPositiveButton(android.R.string.ok, (d, w) -> res.complete(p.dismiss()))
                    .setOnCancelListener(d -> res.complete(p.dismiss()))
                    .show();
            return res;
        }

        @Override
        public GeckoResult<PromptResponse> onButtonPrompt(GeckoSession s, ButtonPrompt p) {
            GeckoResult<PromptResponse> res = new GeckoResult<>();
            new AlertDialog.Builder(MainActivity.this)
                    .setMessage(p.message)
                    .setPositiveButton(android.R.string.ok, (d, w) -> res.complete(p.confirm(ButtonPrompt.Type.POSITIVE)))
                    .setNegativeButton(android.R.string.cancel, (d, w) -> res.complete(p.confirm(ButtonPrompt.Type.NEGATIVE)))
                    .setOnCancelListener(d -> res.complete(p.dismiss()))
                    .show();
            return res;
        }

        @Override
        public GeckoResult<PromptResponse> onFilePrompt(GeckoSession s, FilePrompt p) {
            if (pendingFileResult != null) pendingFileResult.complete(pendingFile.dismiss());
            pendingFile = p;
            pendingFileResult = new GeckoResult<>();
            Intent i = new Intent(Intent.ACTION_GET_CONTENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            ArrayList<String> media = new ArrayList<>();
            if (p.mimeTypes != null) for (String t : p.mimeTypes) {
                if (t != null && (t.startsWith("audio/") || t.startsWith("video/"))) media.add(t);
            }
            if (!media.isEmpty()) i.putExtra(Intent.EXTRA_MIME_TYPES, media.toArray(new String[0]));
            i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, p.type == FilePrompt.Type.MULTIPLE);
            GeckoResult<PromptResponse> res = pendingFileResult;
            try {
                startActivityForResult(i, PICK);
            } catch (Exception e) {
                res.complete(p.dismiss());
                pendingFile = null;
                pendingFileResult = null;
            }
            return res;
        }
    }

    class Permissions implements GeckoSession.PermissionDelegate {
        @Override
        public GeckoResult<Integer> onContentPermissionRequest(GeckoSession s, ContentPermission perm) {
            int p = perm.permission;
            boolean ok = p == PERMISSION_AUTOPLAY_AUDIBLE || p == PERMISSION_AUTOPLAY_INAUDIBLE
                    || p == PERMISSION_PERSISTENT_STORAGE || p == PERMISSION_MEDIA_KEY_SYSTEM_ACCESS;
            return GeckoResult.fromValue(ok ? ContentPermission.VALUE_ALLOW : ContentPermission.VALUE_DENY);
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        if (req == PICK && pendingFileResult != null) {
            GeckoSession.PromptDelegate.FilePrompt p = pendingFile;
            GeckoResult<GeckoSession.PromptDelegate.PromptResponse> out = pendingFileResult;
            pendingFile = null;
            pendingFileResult = null;
            ArrayList<Uri> uris = new ArrayList<>();
            if (res == RESULT_OK && data != null) {
                if (data.getClipData() != null) {
                    for (int k = 0; k < data.getClipData().getItemCount(); k++) uris.add(data.getClipData().getItemAt(k).getUri());
                } else if (data.getData() != null) uris.add(data.getData());
            }
            if (uris.isEmpty()) { out.complete(p.dismiss()); return; }
            // the engine can't read Android content:// files directly, so copy them into the app's cache first
            new Thread(() -> {
                ArrayList<Uri> files = new ArrayList<>();
                File dir = new File(getCacheDir(), "picked");
                dir.mkdirs();
                for (Uri u : uris) {
                    try {
                        File f = new File(dir, System.currentTimeMillis() + "-" + displayName(u));
                        try (InputStream in = getContentResolver().openInputStream(u); OutputStream o = new FileOutputStream(f)) {
                            if (in == null) continue;
                            byte[] buf = new byte[262144];
                            int n;
                            while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
                        }
                        files.add(Uri.fromFile(f));
                    } catch (Exception ignored) {}
                }
                ui.post(() -> {
                    if (files.isEmpty()) out.complete(p.dismiss());
                    else if (files.size() == 1) out.complete(p.confirm(this, files.get(0)));
                    else out.complete(p.confirm(this, files.toArray(new Uri[0])));
                });
            }).start();
            return;
        }
        if (req == SAVE && pendingDownload != null) {
            WebResponse r = pendingDownload;
            pendingDownload = null;
            if (res != RESULT_OK || data == null || data.getData() == null) { closeQuietly(r.body); return; }
            Uri target = data.getData();
            new Thread(() -> {
                try (InputStream in = r.body; OutputStream out = getContentResolver().openOutputStream(target)) {
                    if (in == null || out == null) return;
                    byte[] buf = new byte[65536];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                } catch (Exception ignored) {}
            }).start();
            return;
        }
        super.onActivityResult(req, res, data);
    }

    String displayName(Uri u) {
        String name = null;
        try (Cursor c = getContentResolver().query(u, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) name = c.getString(0);
        } catch (Exception ignored) {}
        if (name == null || name.isEmpty()) name = u.getLastPathSegment();
        if (name == null || name.isEmpty()) name = "file";
        return name.replaceAll("[\\\\/:*?\"<>|]", "_");
    }

    /** Remove copies of picked files left from earlier sessions (the page keeps its own copy in its storage). */
    void clearPicked() {
        new Thread(() -> {
            File[] old = new File(getCacheDir(), "picked").listFiles();
            if (old == null) return;
            long cutoff = System.currentTimeMillis() - 60L * 60 * 1000;
            for (File f : old) if (f.lastModified() < cutoff) f.delete();
        }).start();
    }

    static String header(WebResponse r, String name) {
        if (r.headers == null) return null;
        for (Map.Entry<String, String> e : r.headers.entrySet()) {
            if (e.getKey() != null && e.getKey().equalsIgnoreCase(name)) return e.getValue();
        }
        return null;
    }

    static String fileName(String cd) {
        if (cd == null) return null;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("filename\\*?=(?:UTF-8'')?\"?([^\";]+)\"?").matcher(cd);
        if (!m.find()) return null;
        String n = Uri.decode(m.group(1)).replaceAll("[\\\\/:*?\"<>|]", "_");
        return n.isEmpty() ? null : n;
    }

    static void closeQuietly(InputStream in) {
        try { if (in != null) in.close(); } catch (Exception ignored) {}
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        if (Intent.ACTION_SEND.equals(i.getAction())) session.loadUri(startUrl(i));
    }

    @Override
    public void onBackPressed() {
        if (fullscreen) { session.exitFullScreen(); return; }
        if (canGoBack) { session.goBack(); return; }
        super.onBackPressed();
    }
}

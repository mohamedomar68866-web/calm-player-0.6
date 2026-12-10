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

import android.content.ContentUris;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.os.Build;
import android.provider.MediaStore;
import android.util.Base64;
import android.util.Size;
import java.io.ByteArrayOutputStream;
import org.json.JSONArray;
import org.json.JSONObject;
import org.mozilla.geckoview.WebExtension;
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
    static WebExtension calmExt;
    static MainActivity current;
    static final int PERM = 7;
    java.util.function.Consumer<Boolean> pendingPerm;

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
                    .accept(ext -> { calmExt = ext; if (ext != null) ext.setMessageDelegate(new Native(), "calm"); }, e -> {});
        }

        current = this;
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
        // Google sign-in hops through country domains too (google.com.eg, accounts.google.com.eg ...)
        java.util.regex.Matcher g = GOOGLE.matcher(h);
        if (g.matches()) {
            String sub = g.group(1) == null ? "" : g.group(1);
            if (sub.equals("accounts.") || sub.equals("myaccount.") || sub.equals("consent.") || sub.equals("gds.")) return true;
            if ((sub.equals("www.") || sub.isEmpty()) && (p.startsWith("/accounts") || p.startsWith("/recaptcha")
                    || p.startsWith("/sorry") || p.startsWith("/signin") || p.startsWith("/a/") || p.startsWith("/intl/"))) return true;
        }
        if (h.equals("accounts.youtube.com") || h.equals("consent.youtube.com")) return true;
        if (isYouTube(h) && (p.startsWith("/signin") || p.startsWith("/accounts"))) return true;
        return false;
    }

    static final java.util.regex.Pattern GOOGLE = java.util.regex.Pattern.compile("^([a-z0-9-]+\\.)?google\\.(com|[a-z]{2,3}|com?\\.[a-z]{2})$");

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
            } else if ("https".equals(x.getScheme()) && !r.isDirectNavigation && !r.isRedirect) {
                // a normal link on the page (privacy terms, report a problem): open it outside the app
                ui.post(() -> { try { startActivity(new Intent(Intent.ACTION_VIEW, x)); } catch (Exception ignored) {} });
            }
            else android.util.Log.w("CalmNav", "blocked " + r.uri);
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

    /** Requests from the page (through the built-in helper) that need the phone itself. */
    static class Native implements WebExtension.MessageDelegate {
        @Override
        public GeckoResult<Object> onMessage(String nativeApp, Object message, WebExtension.MessageSender sender) {
            MainActivity a = current;
            if (a == null || !(message instanceof JSONObject)) return GeckoResult.fromException(new Exception("noapp"));
            JSONObject m = (JSONObject) message;
            String op = m.optString("op");
            JSONObject args = m.optJSONObject("args");
            if (args == null) args = new JSONObject();
            final JSONObject ar = args;
            GeckoResult<Object> res = new GeckoResult<>();
            switch (op) {
                case "localList":
                    a.withMediaPermission(ok -> {
                        if (!ok) { res.completeExceptionally(new Exception("denied")); return; }
                        new Thread(() -> { try { res.complete(a.queryMedia().toString()); } catch (Exception e) { res.completeExceptionally(new Exception(String.valueOf(e))); } }).start();
                    });
                    return res;
                case "localStatus":
                    new Thread(() -> { try { res.complete(a.status(ar.optJSONArray("ids")).toString()); } catch (Exception e) { res.completeExceptionally(e); } }).start();
                    return res;
                case "thumb":
                    new Thread(() -> res.complete(a.thumb(ar.optString("id")))).start();
                    return res;
                case "localPlay": {
                    Uri u = mediaUri(ar.optString("id"));
                    if (u == null) return GeckoResult.fromException(new Exception("badid"));
                    android.content.Intent i = new android.content.Intent(a, PlayerActivity.class);
                    i.setData(u);
                    i.putExtra("id", ar.optString("id"));
                    i.putExtra("title", ar.optString("title"));
                    a.startActivity(i);
                    return GeckoResult.fromValue(Boolean.TRUE);
                }
                case "dlStart": {
                    // download a public YouTube video to the phone (NewPipe Extractor); members-only can't be fetched
                    String vid = ar.optString("id"), title = ar.optString("title"), key = ar.optString("key"), kind = ar.optString("kind");
                    if (Build.VERSION.SDK_INT >= 29) return GeckoResult.fromValue(Dl.start(a, vid, key, kind, title));
                    a.withMediaPermission(ok -> res.complete(Dl.start(a, vid, key, kind, title)));
                    return res;
                }
                case "dlOptions":
                    // every quality of the video with its size, so the user can choose
                    new Thread(() -> {
                        try { res.complete(Dl.options(ar.optString("id"))); }
                        catch (Throwable e) { res.completeExceptionally(new Exception(Dl.reason(e))); }
                    }).start();
                    return res;
                case "dlStatus":
                    try { return GeckoResult.fromValue(Dl.status(ar.optString("job")).toString()); }
                    catch (Exception e) { return GeckoResult.fromException(e); }
                case "dlCancel":
                    Dl.cancel(ar.optString("job"));
                    return GeckoResult.fromValue(Boolean.TRUE);
                default:
                    return GeckoResult.fromException(new Exception("unknown"));
            }
        }
    }

    /** "v123" = video 123, "a45" = audio 45 in the phone's media library. */
    static Uri mediaUri(String id) {
        if (id == null || id.length() < 2) return null;
        long n;
        try { n = Long.parseLong(id.substring(1)); } catch (Exception e) { return null; }
        if (id.charAt(0) == 'v') return ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, n);
        if (id.charAt(0) == 'a') return ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, n);
        return null;
    }

    String[] mediaPermissions() {
        if (Build.VERSION.SDK_INT >= 34) return new String[]{"android.permission.READ_MEDIA_VIDEO", "android.permission.READ_MEDIA_AUDIO", "android.permission.READ_MEDIA_VISUAL_USER_SELECTED"};
        if (Build.VERSION.SDK_INT >= 33) return new String[]{"android.permission.READ_MEDIA_VIDEO", "android.permission.READ_MEDIA_AUDIO"};
        if (Build.VERSION.SDK_INT <= 28) return new String[]{"android.permission.READ_EXTERNAL_STORAGE", "android.permission.WRITE_EXTERNAL_STORAGE"};
        return new String[]{"android.permission.READ_EXTERNAL_STORAGE"};
    }

    boolean hasMediaPermission() {
        for (String p : mediaPermissions()) if (checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED) return true;
        return false;
    }

    void withMediaPermission(java.util.function.Consumer<Boolean> cb) {
        ui.post(() -> {
            if (hasMediaPermission()) { cb.accept(true); return; }
            pendingPerm = cb;
            requestPermissions(mediaPermissions(), PERM);
        });
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] results) {
        super.onRequestPermissionsResult(req, perms, results);
        if (req == PERM && pendingPerm != null) {
            java.util.function.Consumer<Boolean> cb = pendingPerm;
            pendingPerm = null;
            cb.accept(hasMediaPermission());
        }
    }

    JSONArray queryMedia() throws Exception {
        ArrayList<JSONObject> all = new ArrayList<>();
        addMedia(all, MediaStore.Video.Media.EXTERNAL_CONTENT_URI, "v");
        addMedia(all, MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, "a");
        all.sort((x, y) -> Long.compare(y.optLong("date"), x.optLong("date")));
        JSONArray out = new JSONArray();
        for (int i = 0; i < all.size() && i < 600; i++) out.put(all.get(i));
        return out;
    }

    void addMedia(ArrayList<JSONObject> out, Uri base, String prefix) throws Exception {
        String[] cols = {"_id", "_display_name", "_size", "duration", "date_added"};
        try (Cursor c = getContentResolver().query(base, cols, null, null, "date_added DESC")) {
            if (c == null) return;
            int n = 0;
            while (c.moveToNext() && n++ < 600) {
                JSONObject o = new JSONObject();
                o.put("id", prefix + c.getLong(0));
                o.put("name", c.getString(1) == null ? "file" : c.getString(1));
                o.put("size", c.getLong(2));
                o.put("dur", c.getLong(3));
                o.put("date", c.getLong(4));
                o.put("kind", prefix.equals("v") ? "video" : "audio");
                out.add(o);
            }
        }
    }

    JSONObject status(JSONArray ids) throws Exception {
        JSONObject out = new JSONObject();
        if (ids == null) return out;
        SharedPreferences p = getSharedPreferences("positions", MODE_PRIVATE);
        for (int i = 0; i < ids.length() && i < 2000; i++) {
            String id = ids.optString(i);
            Uri u = mediaUri(id);
            if (u == null) continue;
            boolean exists;
            try (Cursor c = getContentResolver().query(u, new String[]{"_id"}, null, null, null)) { exists = c != null && c.getCount() > 0; }
            catch (Exception e) { exists = true; }
            JSONObject o = new JSONObject();
            o.put("exists", exists);
            o.put("pos", p.getLong(id + "_pos", 0));
            o.put("dur", p.getLong(id + "_dur", 0));
            o.put("done", p.getBoolean(id + "_done", false));
            out.put(id, o);
        }
        return out;
    }

    String thumb(String id) {
        Uri u = mediaUri(id);
        if (u == null || Build.VERSION.SDK_INT < 29) return "";
        try {
            Bitmap b = getContentResolver().loadThumbnail(u, new Size(320, 180), null);
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            b.compress(Bitmap.CompressFormat.JPEG, 70, o);
            return "data:image/jpeg;base64," + Base64.encodeToString(o.toByteArray(), Base64.NO_WRAP);
        } catch (Exception e) {
            return "";
        }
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
    protected void onDestroy() {
        if (current == this) current = null;
        super.onDestroy();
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

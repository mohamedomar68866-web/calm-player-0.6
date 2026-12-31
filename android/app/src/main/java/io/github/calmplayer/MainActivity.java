package io.github.calmplayer;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.graphics.Color;
import android.net.Uri;
import android.media.MediaScannerConnection;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.WindowManager;
import android.widget.Toast;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.view.Gravity;
import android.graphics.drawable.GradientDrawable;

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
    static final int PICK = 1;
    static GeckoRuntime runtime;
    static WebExtension calmExt;
    static MainActivity current;
    static final int PERM = 7;
    java.util.function.Consumer<Boolean> pendingPerm;

    final Handler ui = new Handler(Looper.getMainLooper());
    GeckoView view;
    GeckoSession session;
    boolean canGoBack, fullscreen;

    ScSignIn signIn;

    GeckoSession.PromptDelegate.FilePrompt pendingFile;
    GeckoResult<GeckoSession.PromptDelegate.PromptResponse> pendingFileResult;

    /* ---------- offline / online mode ---------- */
    static final String ONLINE = "online", OFFLINE = "offline";
    static String mode; // kept while the app's process lives, so a restart after a crash doesn't ask again
    View chooser;
    TextView chooserMsg;
    String pageUrl = "";
    int pageSeq;
    /** Online, a page that hasn't shown after a while (no internet, or a connection that hangs) brings the choice back. */
    final Runnable stuck = () -> { if (ONLINE.equals(mode)) showChooser("الصفحة مش راضية تفتح. لو مفيش نت، اختار «أوفلاين»."); };

    int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    View buildChooser() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setBackgroundColor(Color.parseColor("#0e1311"));
        box.setPadding(dp(28), dp(28), dp(28), dp(28));
        box.setClickable(true); // the page under it can't be touched while it shows
        TextView t = new TextView(this);
        t.setText("مشغل هادئ");
        t.setTextColor(Color.parseColor("#e6ece8"));
        t.setTextSize(26);
        t.setGravity(Gravity.CENTER);
        box.addView(t);
        TextView sub = new TextView(this);
        sub.setText("تفتح إزاي المرة دي؟");
        sub.setTextColor(Color.parseColor("#8b9993"));
        sub.setTextSize(17);
        sub.setGravity(Gravity.CENTER);
        sub.setPadding(0, dp(8), 0, dp(24));
        box.addView(sub);
        box.addView(choiceButton("أوفلاين", "ملفاتي والتحميلات، من غير نت", true, v -> openMode(OFFLINE, null)));
        box.addView(choiceButton("أونلاين", "يوتيوب والقوائم والقنوات", false, v -> openMode(ONLINE, null)));
        chooserMsg = new TextView(this);
        chooserMsg.setTextColor(Color.parseColor("#e0b45c"));
        chooserMsg.setTextSize(15);
        chooserMsg.setGravity(Gravity.CENTER);
        chooserMsg.setPadding(0, dp(20), 0, 0);
        chooserMsg.setVisibility(View.GONE);
        box.addView(chooserMsg);
        box.setVisibility(View.GONE);
        return box;
    }

    View choiceButton(String title, String hint, boolean main, View.OnClickListener click) {
        LinearLayout b = new LinearLayout(this);
        b.setOrientation(LinearLayout.VERTICAL);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(16), dp(14), dp(16), dp(14));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(8));
        if (main) bg.setColor(Color.parseColor("#5fc7ae"));
        else bg.setStroke(dp(2), Color.parseColor("#5fc7ae"));
        b.setBackground(bg);
        b.setClickable(true);
        b.setFocusable(true);
        b.setOnClickListener(click);
        int fg = Color.parseColor(main ? "#0e1311" : "#e6ece8");
        TextView a = new TextView(this);
        a.setText(title);
        a.setTextSize(20);
        a.setTextColor(fg);
        a.setGravity(Gravity.CENTER);
        b.addView(a);
        TextView h = new TextView(this);
        h.setText(hint);
        h.setTextSize(14);
        h.setTextColor(fg);
        h.setGravity(Gravity.CENTER);
        b.addView(h);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(12);
        b.setLayoutParams(lp);
        return b;
    }

    void showChooser(String why) {
        ui.removeCallbacks(stuck);
        if (fullscreen) session.exitFullScreen();
        chooserMsg.setText(why == null ? "" : why);
        chooserMsg.setVisibility(why == null ? View.GONE : View.VISIBLE);
        chooser.setVisibility(View.VISIBLE);
    }

    /** The offline copy's server. The test build (".debug") uses the next port, so both apps can be installed together. */
    boolean startLocal() {
        android.content.res.AssetManager assets = getApplicationContext().getAssets(); // not the activity, which may be recreated
        int port = getPackageName().endsWith(".debug") ? LocalServer.BASE_PORT + 1 : LocalServer.BASE_PORT;
        return LocalServer.start(port, name -> { try { return assets.open("web/" + name); } catch (Exception e) { return null; } });
    }

    /** Opens the app's own copy (offline) or the site (online). url: a page of the site to open, or null for its start. */
    void openMode(String m, String url) {
        ui.removeCallbacks(stuck);
        if (OFFLINE.equals(m) && !startLocal()) {
            showChooser("مقدرتش أفتح النسخة اللي جوّه التطبيق. ممكن تطبيق تاني شغّال واخد نفس المكان، أو اقفل التطبيق خالص وافتحه تاني.");
            return;
        }
        mode = m;
        chooser.setVisibility(View.GONE);
        session.purgeHistory(); // back never returns to the other mode
        if (OFFLINE.equals(m)) session.loadUri(LocalServer.home());
        else {
            session.loadUri(url != null ? url : HOME);
            ui.postDelayed(stuck, 12000);
        }
    }

    /** The online page's script ran, so it opened even if a slow picture or the player is still loading. */
    void pageAlive() {
        if (!ONLINE.equals(mode)) return;
        ui.removeCallbacks(stuck);
        if (chooser.getVisibility() == View.VISIBLE && chooserMsg.getVisibility() == View.VISIBLE) chooser.setVisibility(View.GONE);
    }

    class Progress implements GeckoSession.ProgressDelegate {
        @Override
        public void onPageStart(GeckoSession s, String url) {
            pageUrl = url == null ? "" : url; pageSeq++;
            if (ScService.self != null) ScService.update(MainActivity.this, scStopped()); // the page that was playing is gone
        }

        @Override
        public void onPageStop(GeckoSession s, boolean success) {
            if (!ONLINE.equals(mode) || !pageUrl.startsWith(HOME)) return;
            if (success) {
                ui.removeCallbacks(stuck);
                if (chooser.getVisibility() == View.VISIBLE && chooserMsg.getVisibility() == View.VISIBLE) chooser.setVisibility(View.GONE); // it opened after all
                return;
            }
            // a load that was only replaced by a newer one also stops "unsuccessfully", so wait to see if another started
            final int seq = pageSeq;
            ui.postDelayed(() -> {
                if (seq == pageSeq && ONLINE.equals(mode)) showChooser("الصفحة مفتحتش. لو مفيش نت، اختار «أوفلاين».");
            }, 800);
        }
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(Color.parseColor("#0e1311"));
        getWindow().setNavigationBarColor(Color.parseColor("#0e1311"));
        view = new GeckoView(this);
        FrameLayout root = new FrameLayout(this);
        root.addView(view, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        chooser = buildChooser();
        root.addView(chooser, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        signIn = new ScSignIn(this, root);
        setContentView(root);

        if (runtime == null) {
            GeckoRuntimeSettings settings = new GeckoRuntimeSettings.Builder()
                    .contentBlocking(new ContentBlocking.Settings.Builder()
                            // the YouTube player is embedded in our page, so it needs its own (YouTube) cookies to see the user's sign-in
                            .cookieBehavior(ContentBlocking.CookieBehavior.ACCEPT_ALL)
                            .antiTracking(ContentBlocking.AntiTracking.NONE)
                            .build())
                    .aboutConfigEnabled(false)
                    .consoleOutput(getPackageName().endsWith(".debug")) // the test build shows the page's messages in the log
                    .configFilePath(engineConfig())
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
        session.setProgressDelegate(new Progress());
        session.open(runtime);
        view.setSession(session);
        // offline mode: the copy of the page inside the app, served on this phone only
        startLocal();
        Intent in = getIntent();
        if (in != null && Intent.ACTION_SEND.equals(in.getAction())) openMode(ONLINE, startUrl(in)); // a shared link needs YouTube
        else if (state != null && mode != null) openMode(mode, null); // the app was only restarted (e.g. after a crash)
        else showChooser(null);
        clearPicked();
        new Thread(() -> Dl.cleanTemp(getApplicationContext())).start(); // parts left by downloads the system killed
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
        if (u.startsWith(HOME) || u.startsWith(LocalServer.home()) || u.startsWith("about:") || u.startsWith("blob:") || u.startsWith("data:")) return true;
        Uri x = Uri.parse(u);
        String h = x.getHost(), p = x.getPath() == null ? "" : x.getPath();
        if (h == null || !"https".equals(x.getScheme())) return false;
        h = h.toLowerCase();
        if (isGoogleSignIn(u)) return true;
        if (h.equals("accounts.youtube.com") || h.equals("consent.youtube.com")) return true;
        if (isYouTube(h) && (p.startsWith("/signin") || p.startsWith("/accounts"))) return true;
        return false;
    }

    /** Google sign-in hops through country domains too (google.com.eg, accounts.google.com.eg ...) */
    static boolean isGoogleSignIn(String u) {
        Uri x = Uri.parse(u);
        String h = x.getHost(), p = x.getPath() == null ? "" : x.getPath();
        if (h == null || !"https".equals(x.getScheme())) return false;
        h = h.toLowerCase();
        java.util.regex.Matcher g = GOOGLE.matcher(h);
        if (g.matches()) {
            String sub = g.group(1) == null ? "" : g.group(1);
            if (sub.equals("accounts.") || sub.equals("myaccount.") || sub.equals("consent.") || sub.equals("gds.")) return true;
            if ((sub.equals("www.") || sub.isEmpty()) && (p.startsWith("/accounts") || p.startsWith("/recaptcha")
                    || p.startsWith("/sorry") || p.startsWith("/signin") || p.startsWith("/a/") || p.startsWith("/intl/"))) return true;
        }
        return false;
    }

    static final java.util.regex.Pattern GOOGLE = java.util.regex.Pattern.compile("^([a-z0-9-]+\\.)?google\\.(com|[a-z]{2,3}|com?\\.[a-z]{2})$");

    static boolean isYouTube(String h) {
        return h.equals("youtube.com") || h.equals("www.youtube.com") || h.equals("m.youtube.com");
    }

    static final String[] YT_PAGES = {"/results", "/feed", "/watch", "/shorts", "/playlist", "/channel",
            "/c/", "/user/", "/@", "/hashtag", "/gaming", "/premium"};

    /** YouTube's own browsing pages (home, search, watch, channels ...), which must never show, not even inside a frame. */
    static boolean youTubePage(String u) {
        if (u == null) return false;
        Uri x = Uri.parse(u);
        String h = x.getHost();
        if (h == null) return false;
        h = h.toLowerCase();
        if (!isYouTube(h) && !h.equals("youtube-nocookie.com") && !h.equals("www.youtube-nocookie.com")) return false;
        String p = x.getPath() == null ? "" : x.getPath().toLowerCase();
        if (p.isEmpty() || p.equals("/")) return true;
        for (String page : YT_PAGES) if (p.startsWith(page)) return true;
        return false;
    }

    /** SoundCloud's own site (home, search, feed ...), which must never show. Its embedded player and sign-in are other hosts. */
    static boolean soundCloudPage(String u) {
        String h = u == null ? null : Uri.parse(u).getHost();
        if (h == null) return false;
        h = h.toLowerCase();
        return h.equals("soundcloud.com") || h.equals("www.soundcloud.com") || h.equals("m.soundcloud.com") || h.equals("on.soundcloud.com");
    }

    void outsideBlocked() {
        ui.post(() -> Toast.makeText(getApplicationContext(), "اللينك ده بيفتح برّه التطبيق، فاتقفل.", Toast.LENGTH_SHORT).show());
    }

    void closeSession(GeckoSession s) {
        if (s != null && s.isOpen()) s.close();
    }

    class Nav implements GeckoSession.NavigationDelegate {
        @Override
        public GeckoResult<AllowOrDeny> onLoadRequest(GeckoSession s, LoadRequest r) {
            if (allowed(r.uri)) return GeckoResult.fromValue(AllowOrDeny.ALLOW);
            // the engine asks here first about a new window, then in onNewSession: SoundCloud's sign-in goes on to its own window
            if (r.target == TARGET_WINDOW_NEW && ScSignIn.starts(r.uri)) return GeckoResult.fromValue(AllowOrDeny.ALLOW);
            android.util.Log.i("CalmNav", "not here: " + ScSignIn.host(r.uri));
            Uri x = Uri.parse(r.uri);
            String h = x.getHost() == null ? "" : x.getHost().toLowerCase();
            if (isYouTube(h) || h.endsWith(".youtube.com") || h.equals("youtu.be")) {
                // never open YouTube itself; e.g. the end of Google sign-in lands here: go back to Calm Player
                ui.post(() -> s.loadUri(HOME));
            } else if ("https".equals(x.getScheme()) && !r.isDirectNavigation && !r.isRedirect) {
                // a normal link on the page to another site: other apps are blocked on her phone, so just say so
                outsideBlocked();
            }
            else android.util.Log.w("CalmNav", "blocked " + r.uri);
            return GeckoResult.fromValue(AllowOrDeny.DENY);
        }

        @Override
        public GeckoResult<AllowOrDeny> onSubframeLoadRequest(GeckoSession s, LoadRequest r) {
            // the embedded players live in frames (YouTube's /embed/..., SoundCloud's w.soundcloud.com), but their sites' own pages may not
            if (youTubePage(r.uri) || soundCloudPage(r.uri)) {
                android.util.Log.w("CalmNav", "blocked frame " + r.uri);
                return GeckoResult.fromValue(AllowOrDeny.DENY);
            }
            return GeckoResult.fromValue(AllowOrDeny.ALLOW);
        }

        @Override
        public GeckoResult<GeckoSession> onNewSession(GeckoSession s, String uri) {
            // the sign-in of SoundCloud's own player: a window of its own, which can go nowhere else and closes when done
            if (uri == null) return null;
            if (ScSignIn.starts(uri)) return GeckoResult.fromValue(signIn.open());
            if (allowed(uri)) {
                ui.post(() -> s.loadUri(uri)); // open sign-in in the same screen
            } else {
                Uri x = Uri.parse(uri);
                String h = x.getHost() == null ? "" : x.getHost().toLowerCase();
                if ("https".equals(x.getScheme()) && !isYouTube(h) && !h.endsWith(".youtube.com") && !h.equals("youtu.be")) {
                    outsideBlocked();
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
            // a download, e.g. the backup file: save it straight into Download/Calm Player (no other app opens)
            if (r.body == null) return;
            String type = header(r, "Content-Type");
            if (type == null || type.isEmpty()) type = "application/octet-stream";
            type = type.split(";")[0].trim();
            String name = fileName(header(r, "Content-Disposition"));
            if (name == null) name = type.contains("json") ? "calm-player-backup.json" : "calm-player-file";
            // SoundCloud's own download button
            final boolean track = r.uri != null && r.uri.startsWith("https:"); // the backup comes from the page itself (blob:)
            if (track && name.lastIndexOf('.') > 0) { // the kind by the name, so Android doesn't add an ending of its own
                String known = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substring(name.lastIndexOf('.') + 1).toLowerCase());
                if (known != null) type = known;
            }
            final String mime = type, file = name;
            if (track) scUi.postDelayed(() -> scCommand("again"), 800); // see «again» in the page
            if (track) ui.post(() -> Toast.makeText(getApplicationContext(), "المقطع بينزّل…", Toast.LENGTH_SHORT).show());
            if (Build.VERSION.SDK_INT >= 29) { saveDownload(r.body, file, mime, track); return; }
            // Android 8-9 need the storage permission to write into Download
            withMediaPermission(ok -> {
                if (ok) saveDownload(r.body, file, mime, track);
                else { closeQuietly(r.body); savedToast(false, track); }
            });
        }

        @Override
        public void onCrash(GeckoSession s) { closeSession(s); recreate(); }

        @Override
        public void onKill(GeckoSession s) { closeSession(s); recreate(); }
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
        super.onActivityResult(req, res, data);
    }

    /** Writes a download (the backup file) into Download/Calm Player, then says so. */
    void saveDownload(InputStream body, String name, String mime, boolean track) {
        new Thread(() -> {
            boolean ok = false;
            try {
                if (Build.VERSION.SDK_INT >= 29) {
                    ContentResolver cr = getContentResolver();
                    ContentValues v = new ContentValues();
                    v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                    v.put(MediaStore.MediaColumns.MIME_TYPE, mime);
                    v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Calm Player");
                    v.put(MediaStore.MediaColumns.IS_PENDING, 1);
                    Uri u = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                    if (u != null) {
                        try (OutputStream out = cr.openOutputStream(u)) {
                            if (out != null) { copy(body, out); ok = true; }
                        } catch (Exception e) { ok = false; }
                        if (ok) {
                            ContentValues done = new ContentValues();
                            done.put(MediaStore.MediaColumns.IS_PENDING, 0);
                            cr.update(u, done, null, null);
                        } else cr.delete(u, null, null);
                    }
                } else {
                    File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "Calm Player");
                    dir.mkdirs();
                    File f = new File(dir, name);
                    int dot = name.lastIndexOf('.');
                    String base = dot > 0 ? name.substring(0, dot) : name, ext = dot > 0 ? name.substring(dot) : "";
                    for (int k = 1; f.exists() && k < 1000; k++) f = new File(dir, base + " (" + k + ")" + ext);
                    try (OutputStream out = new FileOutputStream(f)) { copy(body, out); ok = true; }
                    if (ok) MediaScannerConnection.scanFile(getApplicationContext(), new String[]{f.getPath()}, new String[]{mime}, null);
                }
            } catch (Exception ignored) {
            } finally {
                closeQuietly(body);
            }
            savedToast(ok, track);
        }).start();
    }

    void savedToast(boolean ok, boolean track) {
        ui.post(() -> Toast.makeText(getApplicationContext(),
                track ? (ok ? "المقطع اتحفظ في Download/Calm Player" : "المقطع مانزلش. جرّب تاني.") : ok ? "اتحفظت النسخة في Download/Calm Player" : "مقدرتش أحفظ النسخة", Toast.LENGTH_LONG).show());
    }

    static void copy(InputStream in, OutputStream out) throws java.io.IOException {
        byte[] buf = new byte[65536];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
    }

    /** Requests from the page (through the built-in helper) that need the phone itself. */
    static class Native implements WebExtension.MessageDelegate {
        @Override
        public GeckoResult<Object> onMessage(String nativeApp, Object message, WebExtension.MessageSender sender) {
            MainActivity a = current;
            if (a == null || !(message instanceof JSONObject)) return GeckoResult.fromException(new Exception("noapp"));
            JSONObject m = (JSONObject) message;
            String op = m.optString("op");
            // switching modes and the shared data are only for the app's own two pages. Every request
            // reaches the app from the built-in helper's background script (so sender.url is the helper's,
            // not the page's); the helper checks which page asked and says so in "page".
            String page = m.optString("page");
            if ((op.equals("mode") || op.equals("stateGet") || op.equals("stateSave"))
                    && !(page.equals(ONLINE) || page.equals(OFFLINE)))
                return GeckoResult.fromException(new Exception("denied"));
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
                    DownloadService.askOnce(a); // Android 13+: once, for the progress notification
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
                case "dlDone":
                    // finished downloads not yet shown by the page (kept across app restarts)
                    return GeckoResult.fromValue(Dl.doneList(a));
                case "dlAck":
                    Dl.ack(a, ar.optJSONArray("jobs"));
                    return GeckoResult.fromValue(Boolean.TRUE);
                case "scNow":
                    // what SoundCloud's player is doing, for the notification and the lock screen
                    if (!page.equals(ONLINE)) return GeckoResult.fromException(new Exception("denied"));
                    ScService.update(a, ar);
                    a.ui.post(a::scAwake);
                    if (ar.optString("state").equals("play")) DownloadService.askOnce(a);
                    return GeckoResult.fromValue(Boolean.TRUE);
                case "scWait":
                    // answered with the next button pressed there, or with nothing after a while
                    if (!page.equals(ONLINE)) return GeckoResult.fromException(new Exception("denied"));
                    a.ui.post(() -> scWait(res));
                    return res;
                case "mode": {
                    // the page's own switch between offline and online
                    String to = ar.optString("to");
                    if (!OFFLINE.equals(to) && !ONLINE.equals(to)) return GeckoResult.fromException(new Exception("badmode"));
                    a.ui.post(() -> a.openMode(to, null));
                    return GeckoResult.fromValue(Boolean.TRUE);
                }
                case "stateGet": {
                    // the page's data (history, lists, «ملفاتي» …), shared by the online site and the offline copy
                    if (ONLINE.equals(page)) a.ui.post(a::pageAlive); // the online page is up and running
                    new Thread(() -> res.complete(a.readState())).start();
                    return res;
                }
                case "stateSave": {
                    new Thread(() -> {
                        try {
                            long v = a.writeState(ar.optLong("at"), ar.has("base") ? ar.optLong("base") : -1, ar.optJSONObject("data"));
                            JSONObject out = new JSONObject();
                            out.put("saved", v > 0);
                            if (v > 0) out.put("at", v);
                            res.complete(out.toString());
                        }
                        catch (Exception e) { res.completeExceptionally(e); }
                    }).start();
                    return res;
                }
                default:
                    return GeckoResult.fromException(new Exception("unknown"));
            }
        }
    }

    /* With the screen off the engine puts a page to sleep as soon as its sound stops, so between two SoundCloud tracks the next
       one never loaded. While SoundCloud's notification is there, the page is kept awake; YouTube's side is left as it was. */
    boolean shown = true, keptAwake = false, touched = false;
    static java.lang.ref.WeakReference<MainActivity> scPage = new java.lang.ref.WeakReference<>(null);

    @Override
    protected void onStart() { super.onStart(); shown = true; if (touched && session != null && session.isOpen()) session.setActive(true); touched = keptAwake = false; }

    @Override
    protected void onStop() { super.onStop(); shown = false; ui.postDelayed(this::scAwake, 300); }

    void scAwake() {
        if (shown || session == null || !session.isOpen()) return;
        scPage = new java.lang.ref.WeakReference<>(this);
        boolean on = ScService.self != null;
        if (on || keptAwake) { touched = true; session.setActive(on); }
        keptAwake = on;
    }

    /** The notification is gone: a page still in the background may sleep again. */
    static void scOver() { scUi.post(() -> { MainActivity a = scPage.get(); if (a != null) a.scAwake(); }); }

    /* ---------- buttons of the SoundCloud notification, on their way to the page (main thread only) ---------- */
    static GeckoResult<Object> scWaiter;
    static final java.util.ArrayDeque<String> scQueue = new java.util.ArrayDeque<>();
    static final Handler scUi = new Handler(Looper.getMainLooper());
    static final Runnable scNothing = () -> { GeckoResult<Object> w = scWaiter; scWaiter = null; if (w != null) w.complete(""); };

    static void scWait(GeckoResult<Object> res) {
        scUi.removeCallbacks(scNothing);
        scNothing.run(); // an older request, e.g. of a page that was reloaded
        if (!scQueue.isEmpty()) { res.complete(scQueue.poll()); return; }
        scWaiter = res;
        scUi.postDelayed(scNothing, 18000);
    }

    static void scCommand(String cmd) {
        scUi.post(() -> {
            android.util.Log.i("CalmSc", "button " + cmd + (scWaiter != null ? "" : " (page not listening yet)"));
            GeckoResult<Object> w = scWaiter;
            if (w != null) { scWaiter = null; scUi.removeCallbacks(scNothing); w.complete(cmd); return; }
            if (scQueue.size() >= 4) scQueue.poll();
            scQueue.add(cmd);
        });
    }

    /* The online site and the offline copy are two different web origins, so each keeps its own storage.
       The page copies its data here whenever it's left, and the other one takes the newer copy when it opens. */
    synchronized String readState() {
        File f = new File(getFilesDir(), "page-state.json");
        if (!f.exists()) return "null";
        try (InputStream in = new java.io.FileInputStream(f)) {
            return new String(LocalServer.read(in), java.nio.charset.StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "null";
        }
    }

    /**
     * Saves the page's data and returns its new version number, or 0 when it was not saved because
     * the other mode saved a copy this page hasn't seen (base = the version the page last had; the page
     * then takes that copy in and saves again). The version only grows, whatever the phone's clock says.
     * base -1: an older page that doesn't send it, which keeps the old rule (newer time wins).
     */
    synchronized long writeState(long at, long base, JSONObject data) throws Exception {
        if (data == null || at <= 0) throw new Exception("bad");
        long oldAt = 0;
        try { oldAt = new JSONObject(readState()).optLong("at"); } catch (Exception ignored) {}
        if (base < 0 ? oldAt > at : (oldAt > 0 && base != oldAt)) return 0;
        long v = Math.max(at, oldAt + 1);
        JSONObject o = new JSONObject();
        o.put("at", v);
        o.put("data", data);
        File tmp = new File(getFilesDir(), "page-state.json.tmp"), f = new File(getFilesDir(), "page-state.json");
        try (OutputStream out = new FileOutputStream(tmp)) { out.write(o.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)); }
        if (!tmp.renameTo(f)) throw new Exception("save");
        return v;
    }

    /**
     * One engine setting that has no method of its own. SoundCloud's player keeps time with Web Audio, which the engine holds back
     * until the first tap on the page, so a track opened from a shared link stopped after some 14 seconds. (Media itself may
     * already start without a tap here, see Permissions.)
     */
    String engineConfig() {
        File f = new File(getFilesDir(), "engine.yaml");
        try (OutputStream out = new FileOutputStream(f)) { out.write("prefs:\n  media.autoplay.default: 0\n".getBytes(java.nio.charset.StandardCharsets.UTF_8)); }
        catch (Exception e) { return ""; }
        return f.getPath();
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
        String found = null;
        // the full name (any letters) first, then the plain one
        for (String p : new String[]{"filename\\*\\s*=\\s*\"?utf-8'[^']*'([^\";]+)", "filename\\s*=\\s*\"([^\"]+)\"", "filename\\s*=\\s*([^\";]+)"}) {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile(p, java.util.regex.Pattern.CASE_INSENSITIVE).matcher(cd);
            if (m.find()) { found = m.group(1).trim(); break; }
        }
        if (found == null) return null;
        String n = Uri.decode(found).replaceAll("[\\\\/:*?\"<>|]", "_");
        return n.isEmpty() ? null : n;
    }

    static void closeQuietly(InputStream in) {
        try { if (in != null) in.close(); } catch (Exception ignored) {}
    }

    static JSONObject scStopped() {
        JSONObject o = new JSONObject();
        try { o.put("state", "stop"); } catch (Exception ignored) {}
        return o;
    }

    @Override
    protected void onDestroy() {
        if (current == this) current = null;
        signIn.close();
        if (ScService.self != null) ScService.update(this, scStopped());
        closeSession(session);
        super.onDestroy();
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        if (Intent.ACTION_SEND.equals(i.getAction())) openMode(ONLINE, startUrl(i));
    }

    @Override
    public void onBackPressed() {
        if (signIn.back()) return;
        if (chooser.getVisibility() == View.VISIBLE) { super.onBackPressed(); return; }
        if (fullscreen) { session.exitFullScreen(); return; }
        if (canGoBack) { session.goBack(); return; }
        super.onBackPressed();
    }
}

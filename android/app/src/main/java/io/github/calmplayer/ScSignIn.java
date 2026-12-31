package io.github.calmplayer;

import android.graphics.Color;
import android.net.Uri;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.mozilla.geckoview.AllowOrDeny;
import org.mozilla.geckoview.GeckoResult;
import org.mozilla.geckoview.GeckoSession;
import org.mozilla.geckoview.GeckoSessionSettings;
import org.mozilla.geckoview.GeckoView;

import java.util.ArrayDeque;
import java.util.Locale;

/**
 * The sign-in window of SoundCloud's own embedded player. The player opens it, the user types their login on SoundCloud's
 * page (or signs in with Google, Apple or Facebook, which open one more window on top), and it closes by itself at the end.
 * It is locked to those sign-in pages: SoundCloud's site itself never opens in it. The app never sees the login.
 */
class ScSignIn {
    final MainActivity a;
    final LinearLayout box;
    final FrameLayout holder;
    final TextView where;
    final ArrayDeque<GeckoSession> windows = new ArrayDeque<>();
    GeckoView view;

    ScSignIn(MainActivity a, FrameLayout root) {
        this.a = a;
        box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(Color.parseColor("#0e1311"));
        box.setClickable(true);
        LinearLayout bar = new LinearLayout(a);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(a.dp(12), a.dp(8), a.dp(12), a.dp(8));
        TextView x = new TextView(a);
        x.setText("إلغاء");
        x.setTextSize(17);
        x.setTextColor(Color.parseColor("#5fc7ae"));
        x.setGravity(Gravity.CENTER);
        x.setMinWidth(a.dp(64));
        x.setMinHeight(a.dp(44));
        x.setOnClickListener(v -> close());
        bar.addView(x);
        where = new TextView(a);
        where.setTextSize(15);
        where.setTextColor(Color.parseColor("#8b9993"));
        where.setSingleLine(true);
        where.setTextDirection(View.TEXT_DIRECTION_LTR);
        where.setPadding(a.dp(10), 0, a.dp(10), 0);
        bar.addView(where, new LinearLayout.LayoutParams(0, -2, 1));
        box.addView(bar);
        holder = new FrameLayout(a);
        box.addView(holder, new LinearLayout.LayoutParams(-1, 0, 1));
        box.setVisibility(View.GONE);
        root.addView(box, new FrameLayout.LayoutParams(-1, -1));
    }

    static String host(String u) {
        Uri x = u == null ? null : Uri.parse(u);
        String h = x == null || !"https".equals(x.getScheme()) ? null : x.getHost();
        return h == null ? "" : h.toLowerCase(Locale.ROOT);
    }

    /** Does this address start the player's sign-in? */
    static boolean starts(String u) {
        String h = host(u), p = h.isEmpty() ? null : Uri.parse(u).getPath();
        if (h.equals("soundcloud.com") || h.equals("api.soundcloud.com")) return allowed(u);
        return h.equals("secure.soundcloud.com") && p != null && (p.startsWith("/authorize") || p.startsWith("/connect") || p.startsWith("/web-auth"));
    }

    /** A window opened empty, to be sent to the sign-in a moment later. */
    static boolean blank(String u) { return u == null || u.isEmpty() || u.equals("about:blank"); }

    static boolean allowed(String u) {
        if (u == null) return false;
        if (u.equals("about:blank")) return true;
        String h = host(u), p = Uri.parse(u).getPath() == null ? "" : Uri.parse(u).getPath();
        if (h.isEmpty()) return false;
        if (h.equals("secure.soundcloud.com") || h.equals("api-auth.soundcloud.com")) return true;
        // where the player gets its answer back
        if (h.equals("w.soundcloud.com")) return !p.startsWith("/player") || p.contains("callback");
        if (h.equals("soundcloud.com") || h.equals("api.soundcloud.com")) return p.equals("/connect") || p.startsWith("/connect/") || p.startsWith("/soundcloud-callback");
        if (h.equals("appleid.apple.com") || h.equals("account.apple.com")) return true;
        if ((h.equals("www.facebook.com") || h.equals("m.facebook.com") || h.equals("facebook.com")))
            return p.startsWith("/login") || p.startsWith("/dialog") || p.startsWith("/checkpoint") || p.startsWith("/two_") || p.startsWith("/privacy/consent") || p.startsWith("/oidc") || p.matches("/v\\d+\\.\\d+/dialog/.*");
        return MainActivity.isGoogleSignIn(u);
    }

    /** A new window for the engine to open and load. */
    GeckoSession open() {
        GeckoSession s = new GeckoSession(new GeckoSessionSettings.Builder()
                .usePrivateMode(false)
                .userAgentMode(GeckoSessionSettings.USER_AGENT_MODE_MOBILE)
                .build());
        s.setNavigationDelegate(new GeckoSession.NavigationDelegate() {
            @Override public GeckoResult<AllowOrDeny> onLoadRequest(GeckoSession x, LoadRequest r) {
                if (allowed(r.uri)) return GeckoResult.fromValue(AllowOrDeny.ALLOW);
                android.util.Log.w("CalmNav", "sign-in window refused " + host(r.uri));
                String h = host(r.uri);
                // sent on to SoundCloud's site: the sign-in is over, one way or another
                if (h.equals("soundcloud.com") || h.equals("m.soundcloud.com") || h.equals("www.soundcloud.com")) a.ui.post(() -> closeOne(x));
                return GeckoResult.fromValue(AllowOrDeny.DENY);
            }
            @Override public GeckoResult<GeckoSession> onNewSession(GeckoSession x, String uri) {
                return allowed(uri) ? GeckoResult.fromValue(open()) : null;
            }
            @Override public void onLocationChange(GeckoSession x, String url, java.util.List<GeckoSession.PermissionDelegate.ContentPermission> perms, Boolean gesture) {
                if (url != null && !allowed(url)) { a.ui.post(() -> closeOne(x)); return; } // moved on without a load
                if (x == windows.peek()) where.setText(host(url)); // whose page the login is being typed into
            }
        });
        s.setContentDelegate(new GeckoSession.ContentDelegate() {
            @Override public void onCloseRequest(GeckoSession x) { a.ui.post(() -> closeOne(x)); }
            @Override public void onCrash(GeckoSession x) { a.ui.post(ScSignIn.this::close); }
            @Override public void onKill(GeckoSession x) { a.ui.post(ScSignIn.this::close); }
        });
        s.setPromptDelegate(a.new Prompts());
        s.setPermissionDelegate(a.new Permissions());
        a.ui.post(() -> { windows.push(s); draw(); });
        a.ui.postDelayed(() -> { if (s == windows.peek() && where.getText().length() == 0) closeOne(s); }, 20000); // nothing came
        return s;
    }

    void draw() {
        if (view != null) { view.releaseSession(); holder.removeView(view); view = null; }
        GeckoSession top = windows.peek();
        if (top == null) { box.setVisibility(View.GONE); a.view.requestFocus(); return; }
        where.setText("");
        view = new GeckoView(a);
        holder.addView(view, new FrameLayout.LayoutParams(-1, -1));
        view.setSession(top);
        box.setVisibility(View.VISIBLE);
        view.requestFocus();
    }

    void closeOne(GeckoSession s) {
        if (!windows.remove(s)) return;
        draw();
        a.closeSession(s);
    }

    void close() {
        java.util.ArrayList<GeckoSession> all = new java.util.ArrayList<>(windows);
        windows.clear();
        draw();
        for (GeckoSession s : all) a.closeSession(s);
    }

    /** The phone's back button closes the top window. */
    boolean back() {
        GeckoSession top = windows.peek();
        if (top == null) return false;
        closeOne(top);
        return true;
    }
}

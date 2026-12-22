package com.ioniq6.aa;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.MutableContextWrapper;
import android.os.Handler;
import android.os.Looper;
import android.webkit.GeolocationPermissions;
import android.webkit.PermissionRequest;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Le moteur IONIQ N (page web) vit dans UNE seule WebView pour tout le processus :
 * l'écran du téléphone l'affiche quand l'appli est ouverte, et Android Auto la pilote
 * (marche / arrêt, modes, volume) même quand l'écran du téléphone est éteint.
 */
public final class Hub {
    static final Handler ui = new Handler(Looper.getMainLooper());
    static WebView web;
    static MainActivity act;
    static boolean onCar;
    static AAService svc;
    static BleBridge ble;
    static String lastState = "{}";
    static boolean ready;
    static final List<String> pending = new ArrayList<>();

    private Hub() {}

    /** Personne ne regarde l'écran du téléphone (appli fermée, ou affichage sur la voiture). */
    static volatile boolean visible;

    /* appli inutilisée (son coupé et écran fermé) : au bout de 2 min tout s'arrête, rien ne reste en arrière-plan */
    static Context appCtx0;
    static final Runnable idle = () -> {
        boolean on = lastState != null && lastState.contains("\"on\":true");
        if (on || visible) return;
        destroyWeb();
        if (appCtx0 != null) Focus.drop(appCtx0);
        if (svc != null) svc.shutdown();
        if (act != null) try { act.finishAndRemoveTask(); } catch (Exception ignored) {}
    };
    static void quit(Context c) {
        ui.removeCallbacks(idle);
        try { destroyWeb(); } catch (Exception ignored) {}
        try { Focus.drop(c); } catch (Exception ignored) {}
        try { if (svc != null) svc.shutdown(); } catch (Exception ignored) {}
        try { if (act != null) act.finishAndRemoveTask(); } catch (Exception ignored) {}
        ui.postDelayed(() -> android.os.Process.killProcess(android.os.Process.myPid()), 600);   // plus rien ne tourne
    }

    static void idleCheck(Context c) { appCtx0 = c.getApplicationContext(); ui.removeCallbacks(idle); ui.postDelayed(idle, 120000); }
    static void idleCancel() { ui.removeCallbacks(idle); }
    static boolean noScreen() { return act == null || act.isFinishing() || !visible || onCar; }

    /** Exécute du JavaScript dans la page (thread principal). */
    static void js(final String code) {
        ui.post(() -> { if (web != null) web.evaluateJavascript(code, null); });
    }

    /** Commande envoyée au moteur par Android Auto (attend que la page soit prête). */
    static void cmd(Context ctx, final String c) {
        ui.post(() -> {
            if (web == null && onCar) { pending.add("window.__aa&&window.__aa.cmd(" + org.json.JSONObject.quote(c) + ")"); return; }   // la page de la voiture arrive
            ensureWeb(ctx.getApplicationContext());
            String code = "window.__aa&&window.__aa.cmd(" + org.json.JSONObject.quote(c) + ")";
            if (ready) web.evaluateJavascript(code, null); else pending.add(code);
        });
    }

    @SuppressLint("SetJavaScriptEnabled")
    static WebView ensureWeb(Context app) {
        if (web != null) return web;
        final Context appCtx = app.getApplicationContext();
        /* la page est créée pour l'écran où elle s'affiche (sa densité) : téléphone ou voiture */
        WebView w = new WebView(new MutableContextWrapper(app));
        webOnCar = onCar;
        WebSettings s = w.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setGeolocationEnabled(true);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        w.setKeepScreenOn(true);
        if (ble == null) ble = new BleBridge(appCtx);
        w.addJavascriptInterface(ble, "IoniqBle");
        w.addJavascriptInterface(new AudioRoute(appCtx), "IoniqAudio");
        w.addJavascriptInterface(new AABridge(appCtx), "IoniqAA");
        w.setWebChromeClient(new WebChromeClient() {
            @Override public void onPermissionRequest(PermissionRequest r) { r.grant(r.getResources()); }
            @Override public void onGeolocationPermissionsShowPrompt(String origin, GeolocationPermissions.Callback cb) { cb.invoke(origin, true, false); }
        });
        w.setWebViewClient(new WebViewClient() {
            /* la page est rangée chiffrée dans l'appli : déchiffrée en mémoire, jamais écrite en clair */
            @Override public android.webkit.WebResourceResponse shouldInterceptRequest(WebView v, android.webkit.WebResourceRequest r) {
                android.net.Uri u = r.getUrl();
                if (!"nlite.local".equals(u.getHost())) return null;
                try {
                    if ("/".equals(u.getPath()) || u.getPath() == null || u.getPath().isEmpty())
                        return new android.webkit.WebResourceResponse("text/html", "utf-8", new java.io.ByteArrayInputStream(Pk.page(appCtx)));
                } catch (Exception e) { android.util.Log.w("nlite", "page", e); }
                return new android.webkit.WebResourceResponse("text/plain", "utf-8", 404, "Not Found", null, new java.io.ByteArrayInputStream(new byte[0]));
            }
            @Override public void onPageFinished(WebView v, String url) {
                ready = false;
                v.evaluateJavascript("1", x -> {
                    ready = true;
                    for (String c : pending) v.evaluateJavascript(c, null);
                    pending.clear();
                });
            }
        });
        web = w;
        w.loadUrl("https://nlite.local/");
        return w;
    }

    static boolean webOnCar;

    /** Ferme la page (changement d'écran) : la suivante est créée à la bonne taille. Rend vrai si le son tournait. */
    static boolean destroyWeb() {
        WebView w = web;
        if (w == null) return false;
        boolean wasOn = lastState != null && lastState.contains("\"on\":true");
        web = null; ready = false;
        try { if (ble != null) ble.closeAll(); } catch (Exception ignored) {}
        android.view.ViewGroup p = (android.view.ViewGroup) w.getParent();
        if (p != null) p.removeView(w);
        try { w.stopLoading(); w.loadUrl("about:blank"); w.destroy(); } catch (Exception ignored) {}
        return wasOn;
    }

    /** Place la page dans un conteneur (écran du téléphone ou de la voiture). */
    static void attach(android.view.ViewGroup parent, Context ctx) {
        if (web != null && webOnCar != onCar) {   // une page par écran : sinon elle garde la taille de l'autre
            boolean wasOn = destroyWeb();
            if (wasOn && onCar) pending.add("window.__aa&&window.__aa.cmd('on')");   // le son reprend sur la voiture
        }
        WebView w = ensureWeb(ctx);
        android.view.ViewGroup p = (android.view.ViewGroup) w.getParent();
        if (p == parent) return;
        if (p != null) p.removeView(w);
        if (w.getContext() instanceof MutableContextWrapper) ((MutableContextWrapper) w.getContext()).setBaseContext(ctx);
        parent.addView(w, new android.view.ViewGroup.LayoutParams(-1, -1));
    }

    static void detach(android.view.ViewGroup parent, Context fallback) {
        WebView w = web;
        if (w == null || w.getParent() != parent) return;
        parent.removeView(w);
        if (w.getContext() instanceof MutableContextWrapper) ((MutableContextWrapper) w.getContext()).setBaseContext(fallback.getApplicationContext());
    }

    static String asset(Context c, String name) {
        try (InputStream in = c.getAssets().open(name)) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] b = new byte[8192]; int n;
            while ((n = in.read(b)) > 0) o.write(b, 0, n);
            return o.toString("UTF-8");
        } catch (Exception e) { return ""; }
    }
}

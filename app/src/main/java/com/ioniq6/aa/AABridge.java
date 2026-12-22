package com.ioniq6.aa;

import android.content.Context;
import android.webkit.JavascriptInterface;

/** La page envoie son état (son, mode de boîte, régime, OBD2) au lecteur Android Auto. */
public class AABridge {
    final Context ctx;
    boolean wasOn;
    AABridge(Context c) { ctx = c.getApplicationContext(); }

    /** Croix de l'appli : tout fermer (son, OBD2, lecteur, écran, processus). */
    @JavascriptInterface public void quit() { Hub.ui.post(() -> Hub.quit(ctx)); }

    @JavascriptInterface public void state(final String json) {
        if (json == null || json.equals(Hub.lastState)) return;
        Hub.lastState = json;
        final boolean on = json.contains("\"on\":true");
        Hub.ui.post(() -> {
            /* son lancé (bouton du téléphone ou d'Android Auto) : la voiture passe sur le téléphone */
            if (on != wasOn) { wasOn = on; if (on) { Focus.take(ctx); Hub.idleCancel(); } else { Focus.drop(ctx); Hub.idleCheck(ctx); } }
            if (Hub.svc != null) Hub.svc.apply(json);
        });
    }
}

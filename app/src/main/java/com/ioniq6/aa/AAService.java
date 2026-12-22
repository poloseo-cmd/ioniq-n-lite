package com.ioniq6.aa;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.support.v4.media.MediaBrowserCompat;
import android.support.v4.media.MediaDescriptionCompat;
import android.support.v4.media.MediaMetadataCompat;
import android.support.v4.media.session.MediaSessionCompat;
import android.support.v4.media.session.PlaybackStateCompat;

import androidx.annotation.NonNull;
import androidx.core.app.NotificationCompat;
import androidx.media.MediaBrowserServiceCompat;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Lecteur « IONIQ N Lite » vu par Android Auto : marche / arrêt du son, modes de la boîte virtuelle
 * (Route, Auto, Sport, Manuelle, Sans boîte) et volume. Le son lui-même est produit par la page.
 */
public class AAService extends MediaBrowserServiceCompat {
    static final String[][] MODES = {
        {"route", "Route", "Passages souples · rupteur 7 000", "ic_route"},
        {"auto", "Auto", "S'adapte à ta conduite", "ic_auto"},
        {"sport", "Sport", "Rapports tirés · rupteur 7 900", "ic_sport"},
        {"off", "Sans boîte", "Régime libre", "ic_off"},
    };
    static final String CH = "ioniq_aa";
    MediaSessionCompat ses;
    boolean fg;
    Bitmap art;
    String lastMeta = "";
    boolean on;

    @Override public void onCreate() {
        super.onCreate();
        Hub.svc = this;
        ses = new MediaSessionCompat(this, "IONIQ N Lite");
        ses.setCallback(new MediaSessionCompat.Callback() {
            @Override public void onPlay() { Focus.take(AAService.this); Hub.cmd(AAService.this, "on"); }
            @Override public void onPause() { Hub.cmd(AAService.this, "off"); }
            @Override public void onStop() { Hub.cmd(AAService.this, "off"); }
            /* Lite : Sport seulement, pas de changement de mode */
            @Override public void onSkipToNext() { }
            @Override public void onSkipToPrevious() { }
            @Override public void onPlayFromMediaId(String id, Bundle extras) {
                if (id.startsWith("mode:")) return;   // Lite : Sport seulement
                if (id.equals("on")) Focus.take(AAService.this);
                Hub.cmd(AAService.this, id);
            }
            @Override public void onCustomAction(String action, Bundle extras) { if (action.startsWith("mode:")) return; Hub.cmd(AAService.this, action); }
        });
        Intent open = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        ses.setSessionActivity(PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
        setSessionToken(ses.getSessionToken());
        try { art = BitmapFactory.decodeResource(getResources(), R.mipmap.ic_launcher); } catch (Exception ignored) {}
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel c = new NotificationChannel(CH, "Son IONIQ N", NotificationManager.IMPORTANCE_LOW);
            c.setShowBadge(false);
            ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).createNotificationChannel(c);
        }
        ses.setActive(true);
        apply(Hub.lastState);
    }

    @Override public int onStartCommand(Intent i, int flags, int startId) { return START_STICKY; }

    String curStyle = "auto"; boolean curPal, shownOn; int curVol;

    Uri res(String name) { return Uri.parse("android.resource://" + getPackageName() + "/drawable/" + name); }

    @Override public BrowserRoot onGetRoot(@NonNull String pkg, int uid, Bundle hints) {
        Bundle ex = new Bundle();
        ex.putBoolean("android.media.browse.CONTENT_STYLE_SUPPORTED", true);
        ex.putInt("android.media.browse.CONTENT_STYLE_BROWSABLE_HINT", 1);   // liste
        ex.putInt("android.media.browse.CONTENT_STYLE_PLAYABLE_HINT", 1);    // liste : des cartes les unes sous les autres
        return new BrowserRoot("root", ex);
    }

    MediaBrowserCompat.MediaItem item(String id, String title, String sub, String icon, String group) {
        Bundle e = new Bundle();
        e.putString("android.media.browse.CONTENT_STYLE_GROUP_TITLE_HINT", group);
        e.putInt("android.media.browse.CONTENT_STYLE_SINGLE_ITEM", 1);
        return new MediaBrowserCompat.MediaItem(new MediaDescriptionCompat.Builder().setMediaId(id).setTitle(title).setSubtitle(sub)
            .setIconUri(res(icon)).setExtras(e).build(), MediaBrowserCompat.MediaItem.FLAG_PLAYABLE);
    }

    /* une seule liste verticale : les modes, puis les réglages */
    @Override public void onLoadChildren(@NonNull String parentId, @NonNull Result<List<MediaBrowserCompat.MediaItem>> result) {
        List<MediaBrowserCompat.MediaItem> L = new ArrayList<>();
        if ("root".equals(parentId)) {
            L.add(item(on ? "off" : "on", on ? "Couper le son" : "Connecter et démarrer", on ? "Son N en marche" : "OBD2 Bluetooth + son N", "ic_off", "Son N"));
            L.add(item("vol+", "Volume +", "Actuel : " + curVol + " %", "ic_vol_up", "Réglages"));
            L.add(item("vol-", "Volume −", "Actuel : " + curVol + " %", "ic_vol_down", "Réglages"));
        }
        result.sendResult(L);
    }

    static String modeName(String k) { for (String[] m : MODES) if (m[0].equals(k)) return m[1]; return "Auto"; }
    static int modeIcon(String k) {
        switch (k) { case "route": return R.drawable.ic_route; case "sport": return R.drawable.ic_sport; case "manu": return R.drawable.ic_manu; case "off": return R.drawable.ic_off; default: return R.drawable.ic_auto; }
    }

    /** État envoyé par la page (une fois par seconde, seulement s'il change). */
    void apply(String json) {
        JSONObject j;
        try { j = new JSONObject(json == null ? "{}" : json); } catch (Exception e) { j = new JSONObject(); }
        on = j.optBoolean("on", false);
        String style = j.optString("style", "auto");
        boolean pal = j.optBoolean("pal", false); int vol = j.optInt("vol", 0);
        if (!style.equals(curStyle) || pal != curPal || vol != curVol || on != shownOn) {
            curStyle = style; curPal = pal; curVol = vol; shownOn = on;
            try { notifyChildrenChanged("root"); } catch (Exception ignored) {}
        }
        String title = "Son N · " + modeName(style);
        StringBuilder sub = new StringBuilder();
        if (j.optBoolean("obd", false)) {
            sub.append(j.optString("rpm", "")).append(" tr/min");
            String gear = j.optString("gear", ""); if (!gear.isEmpty()) sub.append(" · ").append(gear);
            String hz = j.optString("hz", ""); if (!hz.isEmpty() && !hz.equals("—")) sub.append(" · OBD2 ").append(hz);
            sub.append(" · pédale ").append(j.optInt("pedal", 0)).append(" %");
        } else {
            String t = j.optString("obdTxt", "");
            sub.append(Hub.web == null ? "Appuie sur Lecture pour lancer le son" : t.isEmpty() ? "OBD2 non connecté" : "OBD2 : " + t.toLowerCase());
        }
        sub.append(" · volume ").append(j.optInt("vol", 0)).append(" %");
        String latency = j.optString("lat", "");
        String logLine = j.optString("log", "");

        PlaybackStateCompat.Builder pb = new PlaybackStateCompat.Builder()
            .setActions(PlaybackStateCompat.ACTION_PLAY | PlaybackStateCompat.ACTION_PAUSE | PlaybackStateCompat.ACTION_PLAY_PAUSE
                | PlaybackStateCompat.ACTION_STOP | PlaybackStateCompat.ACTION_PLAY_FROM_MEDIA_ID)
            .setState(on ? PlaybackStateCompat.STATE_PLAYING : PlaybackStateCompat.STATE_PAUSED, PlaybackStateCompat.PLAYBACK_POSITION_UNKNOWN, on ? 1f : 0f);
        pb.addCustomAction(new PlaybackStateCompat.CustomAction.Builder("vol-", "Volume −", R.drawable.ic_vol_down).build());
        pb.addCustomAction(new PlaybackStateCompat.CustomAction.Builder("vol+", "Volume +", R.drawable.ic_vol_up).build());
        ses.setPlaybackState(pb.build());

        String meta = title + "|" + sub + "|" + latency + "|" + logLine;
        if (!meta.equals(lastMeta)) {
            lastMeta = meta;
            MediaMetadataCompat.Builder mb = new MediaMetadataCompat.Builder()
                .putString(MediaMetadataCompat.METADATA_KEY_TITLE, title)
                .putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_TITLE, title)
                .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, sub.toString())
                .putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_SUBTITLE, sub.toString())
                .putString(MediaMetadataCompat.METADATA_KEY_ALBUM, !logLine.isEmpty() ? logLine : latency.isEmpty() ? "IONIQ N Lite" : "Retard total " + latency)
                .putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_DESCRIPTION, logLine)
                .putLong(MediaMetadataCompat.METADATA_KEY_DURATION, -1);
            if (art != null) mb.putBitmap(MediaMetadataCompat.METADATA_KEY_DISPLAY_ICON, art).putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, art);
            ses.setMetadata(mb.build());
        }
        foreground(title, sub.toString());
    }

    void foreground(String title, String text) {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (on) {
                Notification n = new NotificationCompat.Builder(this, CH)
                    .setSmallIcon(R.drawable.ic_notif).setContentTitle(title).setContentText(text)
                    .setLargeIcon(art).setOngoing(true).setSilent(true).setShowWhen(false)
                    .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                    .setContentIntent(ses.getController().getSessionActivity())
                    .setStyle(new androidx.media.app.NotificationCompat.MediaStyle().setMediaSession(ses.getSessionToken()))
                    .build();
                if (!fg) {
                    if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
                    else startForeground(1, n);
                    fg = true;
                } else nm.notify(1, n);
            } else if (fg) {
                if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_DETACH); else stopForeground(false);
                fg = false;
                nm.cancel(1);
            }
        } catch (Exception ignored) {}
    }

    /** Plus rien ne tourne : notification retirée, lecteur inactif, service arrêté. */
    void shutdown() {
        try { if (fg) { stopForeground(true); fg = false; } ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).cancel(1); ses.setActive(false); } catch (Exception ignored) {}
        stopSelf();
    }

    @Override public void onDestroy() {
        if (Hub.svc == this) Hub.svc = null;
        try { ses.setActive(false); ses.release(); } catch (Exception ignored) {}
        super.onDestroy();
    }
}

package com.ioniq6.aa;

import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.os.Build;

/** Prend la main sur l'audio « musique » : la voiture bascule sur le téléphone sans lancer Spotify. */
final class Focus {
    private Focus() {}
    static boolean held;
    static AudioFocusRequest req;
    static final AudioManager.OnAudioFocusChangeListener L = f -> { if (f == AudioManager.AUDIOFOCUS_LOSS) held = false; };

    /* téléphone débranché de la voiture (le son repasserait sur le haut-parleur) : on coupe tout */
    static android.content.BroadcastReceiver noisy;
    static void watch(Context a, boolean on) {
        try {
            if (on && noisy == null) {
                noisy = new android.content.BroadcastReceiver() { @Override public void onReceive(Context c, Intent i) { Hub.cmd(c, "off"); } };
                android.content.IntentFilter f = new android.content.IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
                if (Build.VERSION.SDK_INT >= 33) a.registerReceiver(noisy, f, Context.RECEIVER_EXPORTED); else a.registerReceiver(noisy, f);
            } else if (!on && noisy != null) { a.unregisterReceiver(noisy); noisy = null; }
        } catch (Exception ignored) {}
    }

    static void take(Context c) {
        Context a = c.getApplicationContext();
        watch(a, true);
        try { a.startService(new Intent(a, AAService.class)); } catch (Exception ignored) {}   // lecteur actif : la voiture affiche le Son N
        if (held) return;
        AudioManager am = (AudioManager) a.getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return;
        if (Build.VERSION.SDK_INT >= 26) {
            req = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setOnAudioFocusChangeListener(L).build();
            held = am.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
        } else held = am.requestAudioFocus(L, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
    }

    static void drop(Context c) {
        watch(c.getApplicationContext(), false);
        if (!held) return;
        AudioManager am = (AudioManager) c.getApplicationContext().getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return;
        if (Build.VERSION.SDK_INT >= 26 && req != null) am.abandonAudioFocusRequest(req); else am.abandonAudioFocus(L);
        held = false;
    }
}

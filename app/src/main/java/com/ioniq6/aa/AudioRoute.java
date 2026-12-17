package com.ioniq6.aa;

import android.app.UiModeManager;
import android.content.Context;
import android.content.res.Configuration;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Build;
import android.webkit.JavascriptInterface;

import org.json.JSONObject;

import java.lang.reflect.Method;

/** Sortie audio vue par la page : Bluetooth ou Android Auto (retard notable) ou sortie directe. */
public class AudioRoute {
    private final Context ctx;
    AudioRoute(Context c) { ctx = c; }

    @JavascriptInterface public String route() {
        JSONObject o = new JSONObject();
        try {
            AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            boolean bt = false; String name = ""; int lat = -1;
            UiModeManager um = (UiModeManager) ctx.getSystemService(Context.UI_MODE_SERVICE);
            boolean car = um != null && um.getCurrentModeType() == Configuration.UI_MODE_TYPE_CAR;
            if (car) { bt = true; name = "Android Auto"; }   // le canal Android Auto se comporte comme le Bluetooth : décalage « anticipé » à part
            else if (Build.VERSION.SDK_INT >= 23 && am != null) {
                for (AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_OUTPUTS))
                    if (d.getType() == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP) { bt = true; name = String.valueOf(d.getProductName()); }
            }
            try { Method m = AudioManager.class.getMethod("getOutputLatency", int.class); Object v = m.invoke(am, AudioManager.STREAM_MUSIC); if (v instanceof Integer) lat = (Integer) v; } catch (Exception ignored) {}
            o.put("bt", bt); o.put("name", name); o.put("lat", lat); o.put("car", car);
        } catch (Exception ignored) {}
        return o.toString();
    }
}

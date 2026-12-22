package com.ioniq6.aa;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/** Écran du téléphone : la page IONIQ N, sauf quand elle est affichée sur la voiture. Le son continue en arrière-plan. */
public class MainActivity extends Activity {
    FrameLayout root;
    TextView carNote;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        root = new FrameLayout(this);
        root.setBackgroundColor(0xFF0C1013);
        carNote = new TextView(this);
        carNote.setText("IONIQ N Lite tourne sur Android Auto.");
        carNote.setTextColor(Color.rgb(201, 206, 214)); carNote.setTextSize(18); carNote.setGravity(Gravity.CENTER); carNote.setPadding(60, 60, 60, 60);
        root.addView(carNote, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);
        Hub.act = this;
        refresh();
        askPermissions();
        try { startService(new Intent(this, AAService.class)); } catch (Exception ignored) {}
    }

    void refresh() {
        carNote.setVisibility(Hub.onCar ? View.VISIBLE : View.GONE);
        if (!Hub.onCar) Hub.attach(root, this);
    }

    void askPermissions() {
        List<String> need = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 31) { need.add(Manifest.permission.BLUETOOTH_SCAN); need.add(Manifest.permission.BLUETOOTH_CONNECT); }
        need.add(Manifest.permission.ACCESS_FINE_LOCATION);
        if (Build.VERSION.SDK_INT >= 33) need.add(Manifest.permission.POST_NOTIFICATIONS);
        List<String> ask = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 23) {
            for (String s : need) if (checkSelfPermission(s) != PackageManager.PERMISSION_GRANTED) ask.add(s);
            if (!ask.isEmpty()) requestPermissions(ask.toArray(new String[0]), 7);
        }
    }

    @Override protected void onResume() { super.onResume(); Hub.visible = true; Hub.idleCancel(); if (Hub.web == null) Hub.attach(root, this); }
    @Override protected void onPause() { Hub.visible = false; Hub.idleCheck(this); super.onPause(); }

    @Override public void onBackPressed() {
        if (!Hub.onCar && Hub.web != null && Hub.web.canGoBack()) Hub.web.goBack(); else moveTaskToBack(true);   // le son continue
    }

    @Override protected void onDestroy() {
        if (Hub.act == this) Hub.act = null;
        Hub.detach(root, this);
        super.onDestroy();
    }
}

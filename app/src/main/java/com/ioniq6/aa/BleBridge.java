package com.ioniq6.aa;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.util.Base64;
import android.webkit.JavascriptInterface;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * navigator.bluetooth de la page fourni par le Bluetooth natif (même protocole que N Son) :
 *   IoniqBle.call(id, méthode, json)  →  window.__bleResolve(id, ok, résultat)
 *   notifications                       →  window.__bleEvt('val' | 'disc', appareil, iid, base64)
 * Le dernier adaptateur choisi est mémorisé : il est repris sans liste, ce qui permet de reconnecter
 * l'OBD2 depuis Android Auto, téléphone en poche.
 */
@SuppressLint("MissingPermission")
public class BleBridge {
    static final UUID CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
    static final Pattern OBD = Pattern.compile(".*(VEEPEAK|OBD|ELM|VLINK|VGATE|ICAR|KONNWEI|CARISTA|OBDLINK).*", Pattern.CASE_INSENSITIVE);
    final Context ctx;
    final SharedPreferences prefs;
    final Map<String, Link> links = new HashMap<>();

    BleBridge(Context c) { ctx = c; prefs = c.getSharedPreferences("ble", Context.MODE_PRIVATE); }

    BluetoothAdapter adapter() {
        BluetoothManager m = (BluetoothManager) ctx.getSystemService(Context.BLUETOOTH_SERVICE);
        return m == null ? null : m.getAdapter();
    }

    boolean hasPerms() {
        if (Build.VERSION.SDK_INT >= 31)
            return ctx.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
                && ctx.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
        if (Build.VERSION.SDK_INT >= 23)
            return ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
        return true;
    }

    @JavascriptInterface public void call(final int id, final String m, final String a) {
        Hub.ui.post(() -> {
            try { dispatch(id, m, new JSONObject(a == null || a.isEmpty() ? "{}" : a)); }
            catch (Exception e) { fail(id, "NetworkError", String.valueOf(e.getMessage())); }
        });
    }

    void dispatch(int id, String m, JSONObject o) throws Exception {
        switch (m) {
            case "available": { BluetoothAdapter ad = adapter(); ok(id, ad != null && ad.isEnabled() ? "true" : "false"); break; }
            case "request": request(id); break;
            case "connect": link(o.getString("id")).connect(id); break;
            case "disconnect": { Link l = links.get(o.optString("id")); if (l != null) l.close(false); ok(id, "null"); break; }
            case "notify": { Link l = links.get(o.getString("id")); if (l == null) { lost(id); break; } l.enqueue(new Op(Op.NOTIFY, id, o.getInt("iid"), null, o.optBoolean("on", true))); break; }
            case "write": { Link l = links.get(o.getString("id")); if (l == null) { lost(id); break; } l.enqueue(new Op(Op.WRITE, id, o.getInt("iid"), Base64.decode(o.optString("data", ""), Base64.DEFAULT), o.optBoolean("resp", true))); break; }
            case "read": { Link l = links.get(o.getString("id")); if (l == null) { lost(id); break; } l.enqueue(new Op(Op.READ, id, o.getInt("iid"), null, false)); break; }
            default: fail(id, "NotSupportedError", "Méthode inconnue : " + m);
        }
    }

    /** Page fermée : on libère l'adaptateur pour la page suivante. */
    void closeAll() {
        for (Link l : new java.util.ArrayList<>(links.values())) try { l.close(true); } catch (Exception ignored) {}
        links.clear();
    }

    Link link(String addr) { Link l = links.get(addr); if (l == null) { l = new Link(addr); links.put(addr, l); } return l; }

    // ───────── réponses vers la page ─────────
    void ok(int id, String jsonValue) { if (id != 0) Hub.js("window.__bleResolve&&window.__bleResolve(" + id + ",true," + jsonValue + ")"); }
    void fail(int id, String name, String msg) {
        if (id == 0) return;
        JSONObject e = new JSONObject();
        try { e.put("name", name); e.put("message", msg); } catch (Exception ignored) {}
        Hub.js("window.__bleResolve&&window.__bleResolve(" + id + ",false," + e + ")");
    }
    void lost(int id) { fail(id, "NetworkError", "GATT Server is disconnected. Cannot perform GATT operations."); }
    void evt(String type, String dev, int key, String b64) {
        Hub.js("window.__bleEvt&&window.__bleEvt('" + type + "'," + JSONObject.quote(dev) + "," + key + "," + (b64 == null ? "null" : JSONObject.quote(b64)) + ")");
    }

    // ───────── choix de l'adaptateur ─────────
    void request(final int id) {
        final BluetoothAdapter ad = adapter();
        if (ad == null) { fail(id, "NotFoundError", "Bluetooth absent sur cet appareil."); return; }
        if (!hasPerms()) {
            if (Hub.act != null) Hub.act.askPermissions();
            fail(id, "SecurityError", "Autorisez « Appareils à proximité » pour IONIQ N Lite, puis appuyez de nouveau sur Connecter.");
            return;
        }
        if (!ad.isEnabled()) { fail(id, "NotFoundError", "Bluetooth désactivé : activez-le puis réessayez."); return; }
        final String known = prefs.getString("addr", null), knownName = prefs.getString("name", "");
        if (known != null) {   // adaptateur déjà choisi : reconnexion directe, sans liste
            JSONObject r = new JSONObject();
            try { r.put("id", known); r.put("name", knownName); } catch (Exception ignored) {}
            ok(id, r.toString());
            return;
        }
        final BluetoothLeScanner sc = ad.getBluetoothLeScanner();
        if (sc == null) { fail(id, "NotFoundError", "Recherche Bluetooth indisponible."); return; }
        final LinkedHashMap<String, String[]> found = new LinkedHashMap<>();
        final ScanCallback cb = new ScanCallback() {
            @Override public void onScanResult(int t, ScanResult r) {
                BluetoothDevice d = r.getDevice(); String n = r.getScanRecord() != null ? r.getScanRecord().getDeviceName() : null;
                if (n == null) n = d.getName();
                if (n == null || n.trim().isEmpty()) return;
                final String nm = n, ad2 = d.getAddress(), rs = String.valueOf(r.getRssi());
                Hub.ui.post(() -> found.put(ad2, new String[]{nm, rs}));
            }
        };
        try { sc.startScan(null, new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), cb); }
        catch (Exception e) { fail(id, "NotFoundError", "Recherche Bluetooth refusée : " + e.getMessage()); return; }
        Hub.ui.postDelayed(() -> {
            try { sc.stopScan(cb); } catch (Exception ignored) {}
            final List<String> addrs = new ArrayList<>(); final List<String> labels = new ArrayList<>();
            List<Map.Entry<String, String[]>> sorted = new ArrayList<>(found.entrySet());
            sorted.sort((x, y) -> Integer.parseInt(y.getValue()[1]) - Integer.parseInt(x.getValue()[1]));   // le plus proche d'abord
            int nObd = 0;
            for (int pass = 0; pass < 2; pass++)
                for (Map.Entry<String, String[]> e : sorted) {
                    boolean obd = OBD.matcher(e.getValue()[0]).matches();
                    if ((pass == 0) != obd) continue;
                    if (obd) nObd++;
                    addrs.add(e.getKey()); labels.add(e.getValue()[0] + "  ·  " + e.getValue()[1] + " dBm");
                }
            /* un seul adaptateur OBD2 à portée, ou personne devant le téléphone (écran de la voiture) : on le prend sans liste */
            if (nObd == 1 || (nObd > 1 && Hub.noScreen())) { pick(id, addrs.get(0), found.get(addrs.get(0))[0]); return; }
            if (addrs.isEmpty()) { fail(id, "NotFoundError", "Veepeak introuvable : mets le contact, et ferme N Son sur l'Ottocast (le Veepeak n'accepte qu'une connexion à la fois)."); return; }
            if (Hub.noScreen()) {
                // pas d'écran : on prend le premier adaptateur OBD2 reconnu
                if (OBD.matcher(found.get(addrs.get(0))[0]).matches()) pick(id, addrs.get(0), found.get(addrs.get(0))[0]);
                else fail(id, "NotFoundError", "Ouvre IONIQ N Lite sur le téléphone pour choisir l'adaptateur OBD2.");
                return;
            }
            final boolean[] done = {false};
            new AlertDialog.Builder(Hub.act)
                .setTitle("Choisissez l'adaptateur OBD2")
                .setItems(labels.toArray(new String[0]), (dlg, w) -> { done[0] = true; pick(id, addrs.get(w), found.get(addrs.get(w))[0]); })
                .setNegativeButton("Annuler", (dlg, w) -> { if (!done[0]) { done[0] = true; fail(id, "NotFoundError", "User cancelled the requestDevice() chooser."); } })
                .setOnDismissListener(dlg -> { if (!done[0]) { done[0] = true; fail(id, "NotFoundError", "User cancelled the requestDevice() chooser."); } })
                .show();
        }, 6000);
    }

    void pick(int id, String addr, String name) {
        prefs.edit().putString("addr", addr).putString("name", name).apply();
        JSONObject r = new JSONObject();
        try { r.put("id", addr); r.put("name", name); } catch (Exception ignored) {}
        ok(id, r.toString());
    }

    void forget() { prefs.edit().remove("addr").remove("name").apply(); }

    // ───────── opérations GATT (une à la fois) ─────────
    static final class Op {
        static final int WRITE = 1, READ = 2, NOTIFY = 3;
        final int kind, cb, iid; final byte[] data; final boolean flag;
        Op(int k, int c, int i, byte[] d, boolean f) { kind = k; cb = c; iid = i; data = d; flag = f; }
    }

    final class Link extends BluetoothGattCallback {
        final String addr;
        BluetoothGatt g;
        int connCb;
        final Map<Integer, BluetoothGattCharacteristic> chars = new HashMap<>();
        final IdentityHashMap<BluetoothGattCharacteristic, Integer> iids = new IdentityHashMap<>();
        final ArrayDeque<Op> q = new ArrayDeque<>();
        Op cur;
        final Runnable opTimeout = () -> { if (cur != null) { Op o = cur; cur = null; fail(o.cb, "NetworkError", "GATT operation timed out."); next(); } };
        final Runnable connTimeout = () -> { if (connCb != 0) retryOrFail("pas de réponse de l'adaptateur"); };
        int attempts;
        ScanCallback seek;

        Link(String a) { addr = a; }

        /* Connexion fiable : on repère d'abord l'adaptateur par radio (beaucoup de téléphones refusent de se connecter
           à une adresse pas vue récemment), puis jusqu'à 3 essais (erreur 133 fréquente sur Android). */
        void connect(int cb) {
            BluetoothAdapter ad = adapter();
            if (ad == null) { fail(cb, "NetworkError", "Bluetooth absent."); return; }
            if (g != null) close(true);
            connCb = cb; attempts = 0;
            seekThenConnect();
        }

        void seekThenConnect() {
            BluetoothAdapter ad = adapter(); BluetoothLeScanner sc = ad == null ? null : ad.getBluetoothLeScanner();
            if (sc == null) { gattConnect(); return; }
            final boolean[] gone = {false};
            final Runnable go = () -> { if (gone[0]) return; gone[0] = true; try { sc.stopScan(seek); } catch (Exception ignored) {} seek = null; if (connCb != 0) gattConnect(); };
            seek = new ScanCallback() { @Override public void onScanResult(int t, ScanResult r) { Hub.ui.post(go); } };
            try {
                List<ScanFilter> f = new ArrayList<>(); f.add(new ScanFilter.Builder().setDeviceAddress(addr).build());
                sc.startScan(f, new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), seek);
                Hub.ui.postDelayed(go, 3500);
            } catch (Exception e) { go.run(); }
        }

        void gattConnect() {
            BluetoothAdapter ad = adapter();
            if (ad == null || connCb == 0) return;
            BluetoothDevice d = ad.getRemoteDevice(addr);
            discovering = false; chars.clear(); iids.clear();
            g = Build.VERSION.SDK_INT >= 23 ? d.connectGatt(ctx, false, this, BluetoothDevice.TRANSPORT_LE) : d.connectGatt(ctx, false, this);
            Hub.ui.postDelayed(connTimeout, 12000);
        }

        void retryOrFail(String why) {
            Hub.ui.removeCallbacks(connTimeout);
            if (g != null) { try { g.disconnect(); } catch (Exception ignored) {} try { g.close(); } catch (Exception ignored) {} g = null; }
            if (++attempts < 3) { Hub.ui.postDelayed(() -> { if (connCb != 0) gattConnect(); }, 800); return; }
            int c = connCb; connCb = 0; forget();
            fail(c, "NetworkError", "Connexion au Veepeak impossible (" + why + "). Vérifie qu'aucun autre appareil (Ottocast, N Son) n'y est connecté.");
        }

        void close(boolean silent) {
            Hub.ui.removeCallbacks(connTimeout);
            failQueue();
            if (g != null) { try { g.disconnect(); } catch (Exception ignored) {} try { g.close(); } catch (Exception ignored) {} g = null; }
            if (!silent) evt("disc", addr, 0, null);
        }

        void failQueue() {
            Hub.ui.removeCallbacks(opTimeout);
            if (cur != null) { lost(cur.cb); cur = null; }
            while (!q.isEmpty()) lost(q.poll().cb);
        }

        void enqueue(Op o) { if (g == null) { lost(o.cb); return; } q.add(o); if (cur == null) next(); }

        @SuppressWarnings("deprecation")
        void next() {
            Hub.ui.removeCallbacks(opTimeout);
            while (cur == null && !q.isEmpty()) {
                Op o = q.poll();
                BluetoothGattCharacteristic ch = chars.get(o.iid);
                if (ch == null || g == null) { fail(o.cb, "NotFoundError", "Caractéristique inconnue."); continue; }
                boolean started;
                try {
                    if (o.kind == Op.WRITE) {
                        ch.setWriteType(o.flag ? BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT : BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE);
                        ch.setValue(o.data);
                        started = g.writeCharacteristic(ch);
                    } else if (o.kind == Op.READ) {
                        started = g.readCharacteristic(ch);
                    } else {
                        g.setCharacteristicNotification(ch, o.flag);
                        BluetoothGattDescriptor de = ch.getDescriptor(CCCD);
                        if (de == null) { ok(o.cb, "null"); continue; }
                        boolean ind = (ch.getProperties() & BluetoothGattCharacteristic.PROPERTY_NOTIFY) == 0 && (ch.getProperties() & BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0;
                        de.setValue(!o.flag ? BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE : ind ? BluetoothGattDescriptor.ENABLE_INDICATION_VALUE : BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
                        started = g.writeDescriptor(de);
                    }
                } catch (Exception e) { started = false; }
                if (!started) { fail(o.cb, "NetworkError", "GATT operation failed."); continue; }
                cur = o;
                Hub.ui.postDelayed(opTimeout, 5000);
            }
        }

        void finish(int status, String value) {
            Hub.ui.removeCallbacks(opTimeout);
            if (cur == null) return;
            Op o = cur; cur = null;
            if (status == BluetoothGatt.GATT_SUCCESS) ok(o.cb, value); else fail(o.cb, "NetworkError", "GATT operation failed (statut " + status + ").");
            next();
        }

        // ── rappels Bluetooth (fil Bluetooth → fil principal) ──
        @Override public void onConnectionStateChange(final BluetoothGatt gatt, final int status, final int st) {
            Hub.ui.post(() -> {
                if (gatt != g) return;
                if (st == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                    boolean mtu = false;
                    try { mtu = gatt.requestMtu(185); } catch (Exception ignored) {}
                    if (!mtu) gatt.discoverServices();
                    else Hub.ui.postDelayed(() -> { if (g == gatt && chars.isEmpty() && connCb != 0 && !discovering) { discovering = true; gatt.discoverServices(); } }, 1500);
                } else if (st == BluetoothProfile.STATE_DISCONNECTED || status != BluetoothGatt.GATT_SUCCESS) {
                    if (connCb != 0) retryOrFail("statut " + status);
                    else close(false);
                }
            });
        }
        boolean discovering;

        @Override public void onMtuChanged(final BluetoothGatt gatt, int mtu, int status) {
            Hub.ui.post(() -> { if (gatt == g && connCb != 0 && !discovering) { discovering = true; gatt.discoverServices(); } });
        }

        @Override public void onServicesDiscovered(final BluetoothGatt gatt, final int status) {
            Hub.ui.post(() -> {
                discovering = false;
                if (gatt != g || connCb == 0) return;
                int c = connCb; connCb = 0; Hub.ui.removeCallbacks(connTimeout);
                if (status != BluetoothGatt.GATT_SUCCESS) { connCb = c; retryOrFail("services illisibles, statut " + status); return; }
                chars.clear(); iids.clear();
                JSONArray svcs = new JSONArray(); int n = 1;
                try {
                    for (BluetoothGattService s : gatt.getServices()) {
                        JSONObject so = new JSONObject(); JSONArray ca = new JSONArray();
                        so.put("uuid", s.getUuid().toString().toLowerCase());
                        for (BluetoothGattCharacteristic ch : s.getCharacteristics()) {
                            int iid = n++; chars.put(iid, ch); iids.put(ch, iid);
                            int p = ch.getProperties();
                            JSONObject props = new JSONObject();
                            props.put("read", (p & BluetoothGattCharacteristic.PROPERTY_READ) != 0);
                            props.put("write", (p & BluetoothGattCharacteristic.PROPERTY_WRITE) != 0);
                            props.put("writeWithoutResponse", (p & BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0);
                            props.put("notify", (p & BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0);
                            props.put("indicate", (p & BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0);
                            JSONObject co = new JSONObject(); co.put("uuid", ch.getUuid().toString().toLowerCase()); co.put("iid", iid); co.put("props", props);
                            ca.put(co);
                        }
                        so.put("chars", ca); svcs.put(so);
                    }
                    JSONObject r = new JSONObject(); r.put("services", svcs);
                    ok(c, r.toString());
                } catch (Exception e) { fail(c, "NetworkError", "Services illisibles : " + e.getMessage()); }
            });
        }

        @SuppressWarnings("deprecation")
        @Override public void onCharacteristicChanged(BluetoothGatt gatt, BluetoothGattCharacteristic ch) {
            byte[] v = ch.getValue(); final String b = Base64.encodeToString(v == null ? new byte[0] : v, Base64.NO_WRAP);
            Hub.ui.post(() -> { Integer k = iids.get(ch); if (k != null) evt("val", addr, k, b); });
        }

        @SuppressWarnings("deprecation")
        @Override public void onCharacteristicRead(BluetoothGatt gatt, BluetoothGattCharacteristic ch, final int status) {
            byte[] v = ch.getValue(); final String b = JSONObject.quote(Base64.encodeToString(v == null ? new byte[0] : v, Base64.NO_WRAP));
            Hub.ui.post(() -> finish(status, b));
        }

        /* Android 13+ : nouvelles signatures (valeur fournie) ; l'ancienne n'est alors plus appelée. */
        @Override public void onCharacteristicChanged(BluetoothGatt gatt, BluetoothGattCharacteristic ch, byte[] value) {
            final String b = Base64.encodeToString(value == null ? new byte[0] : value, Base64.NO_WRAP);
            Hub.ui.post(() -> { Integer k = iids.get(ch); if (k != null) evt("val", addr, k, b); });
        }

        @Override public void onCharacteristicRead(BluetoothGatt gatt, BluetoothGattCharacteristic ch, byte[] value, final int status) {
            final String b = JSONObject.quote(Base64.encodeToString(value == null ? new byte[0] : value, Base64.NO_WRAP));
            Hub.ui.post(() -> finish(status, b));
        }

        @Override public void onCharacteristicWrite(BluetoothGatt gatt, BluetoothGattCharacteristic ch, final int status) {
            Hub.ui.post(() -> finish(status, "null"));
        }

        @Override public void onDescriptorWrite(BluetoothGatt gatt, BluetoothGattDescriptor d, final int status) {
            Hub.ui.post(() -> finish(status, "null"));
        }
    }
}

package dev.offport.keylink;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothHidDevice;
import android.bluetooth.BluetoothHidDeviceAppSdpSettings;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Makes the phone appear to a paired computer as a Bluetooth keyboard, mouse and media keys in one. No root needed. */
final class Bt implements Link {
    // Report 1: mouse (buttons, x, y, wheel, sideways wheel). Report 2: keyboard (modifiers, reserved, six keys). Report 3: one media key.
    static final byte[] DESC = Link.Hex.of(
        "05010902A1018501 0901A100 0509190129031500250195037501810295017505810305010930093109381581257F750895038106 050C0A380295018106 C0C0"
      + "05010906A1018502 050719E029E71500250175019508810295017508810195067508150025650507190029658100 C0"
      + "050C0901A1018503 150026FF0319002AFF03751095018100 C0");

    private final Context ctx;
    private final BluetoothAdapter adapter;
    private final ExecutorService ex = Executors.newSingleThreadExecutor(), out = Executors.newSingleThreadExecutor();
    private volatile BluetoothHidDevice hid;
    private volatile BluetoothDevice host;
    private volatile boolean registered, wanted;
    private volatile String err = "", name = "";
    private volatile long started, dialled;
    private volatile int gen;

    Bt(Context c) { ctx = c; BluetoothManager m = (BluetoothManager) c.getSystemService(Context.BLUETOOTH_SERVICE); adapter = m == null ? null : m.getAdapter(); }

    private SharedPreferences prefs() { return ctx.getSharedPreferences("bt", Context.MODE_PRIVATE); }
    /** True when no computer has ever connected: the phone then has to be made visible so one can pair. */
    boolean fresh() { return prefs().getString("host", "").isEmpty(); }

    private BluetoothHidDevice.Callback callback(final int my) {
        return new BluetoothHidDevice.Callback() {
            @Override public void onAppStatusChanged(BluetoothDevice plugged, boolean reg) {
                if (my != gen) return;
                registered = reg;
                if (reg && wanted) dial(); else if (!reg) host = null;
            }
            @Override public void onConnectionStateChanged(BluetoothDevice d, int st) {
                if (my != gen) return;
                if (st == BluetoothProfile.STATE_CONNECTED) took(d);
                else if (st == BluetoothProfile.STATE_DISCONNECTED && d.equals(host)) host = null;
            }
            @Override public void onGetReport(BluetoothDevice d, byte type, byte id, int size) {
                try { hid.replyReport(d, type, id, new byte[id == 1 ? 5 : id == 2 ? 8 : 2]); } catch (RuntimeException e) { /* nothing to answer with */ }
            }
        };
    }
    private void took(BluetoothDevice d) {
        host = d; err = "";
        try { String n = d.getName(); name = n == null ? d.getAddress() : n; } catch (SecurityException e) { name = ""; }
        prefs().edit().putString("host", d.getAddress()).apply();
    }
    private BluetoothHidDeviceAppSdpSettings sdp() { return new BluetoothHidDeviceAppSdpSettings("KeyLink", "Phone keyboard and mouse", "KeyLink", BluetoothHidDevice.SUBCLASS1_COMBO, DESC); }
    private final BluetoothProfile.ServiceListener sl = new BluetoothProfile.ServiceListener() {
        @Override public void onServiceConnected(int profile, BluetoothProfile proxy) {
            hid = (BluetoothHidDevice) proxy;
            try { if (!hid.registerApp(sdp(), null, null, ex, callback(++gen))) err = "The phone refused the keyboard role."; }
            catch (SecurityException e) { err = "noperm"; }
        }
        @Override public void onServiceDisconnected(int profile) { hid = null; registered = false; host = null; }
    };

    @Override public void start() {
        wanted = true; err = ""; started = System.currentTimeMillis();
        if (adapter == null) { err = "This phone has no Bluetooth."; return; }
        try {
            if (!adapter.isEnabled()) { err = "Bluetooth is switched off on the phone."; return; }
            if (hid == null) { if (!adapter.getProfileProxy(ctx, sl, BluetoothProfile.HID_DEVICE)) err = "This phone cannot act as a keyboard."; }
            else if (!registered) hid.registerApp(sdp(), null, null, ex, callback(++gen));
            else dial();
        } catch (SecurityException e) { err = "noperm"; }
    }
    /** Calls the computer that connected last time, so it reconnects without anything being pressed on it. */
    private void dial() {
        String a = prefs().getString("host", "");
        BluetoothHidDevice h = hid;
        if (a.isEmpty() || h == null || host != null) return;
        dialled = System.currentTimeMillis();
        try { h.connect(adapter.getRemoteDevice(a)); } catch (RuntimeException e) { /* tried again later */ }
    }
    @Override public void stop() {
        wanted = false; gen++;
        BluetoothHidDevice h = hid;
        if (h != null) {
            try { if (host != null) h.disconnect(host); h.unregisterApp(); } catch (RuntimeException e) { /* already gone */ }
            try { adapter.closeProfileProxy(BluetoothProfile.HID_DEVICE, h); } catch (RuntimeException e) { /* already gone */ }
        }
        hid = null; registered = false; host = null;
    }
    @Override public boolean host() { return wanted && registered && host != null && hid != null; }

    @Override public JSONObject state() throws Exception {
        BluetoothHidDevice h = hid; long now = System.currentTimeMillis();
        if (wanted && h != null && registered) {
            try {                                               // the phone's own Bluetooth is the truth; news can arrive out of order
                List<BluetoothDevice> on = h.getConnectedDevices();
                if (!on.isEmpty()) { if (host == null) took(on.get(0)); }
                else { host = null; if (now - dialled > 8000) dial(); }
            } catch (RuntimeException e) { /* Bluetooth went away; seen on the next round */ }
        }
        String e = "noperm".equals(err) ? "KeyLink is not allowed to use Bluetooth. Allow \"Nearby devices\" for it, then try again." : err;
        String s = !wanted ? "off" : !e.isEmpty() ? "failed" : registered ? "on"
                 : now - started > 9000 ? "failed" : "starting";
        if (s.equals("failed") && e.isEmpty()) e = "The phone did not hand over the keyboard role. Another app (such as Wand) may be holding it: close that app and try again.";
        return new JSONObject().put("state", s).put("link", "bt").put("host", host()).put("name", host() ? name : "").put("err", e);
    }

    private void send(final int id, final byte[] data) {
        out.execute(() -> { BluetoothHidDevice h = hid; BluetoothDevice d = host; if (h == null || d == null) return; try { h.sendReport(d, id, data); } catch (RuntimeException e) { /* link dropped */ } });
    }
    @Override public void key(int code, int mods) { if (host()) send(2, new byte[]{(byte) mods, 0, (byte) code, 0, 0, 0, 0, 0}); }
    @Override public void mouse(int dx, int dy, int b, int w, int pan) { if (host()) send(1, new byte[]{(byte) (b & 7), Link.Hex.clamp(dx), Link.Hex.clamp(dy), Link.Hex.clamp(w), Link.Hex.clamp(pan)}); }
    @Override public void media(final int u) {
        if (!host()) return;
        send(3, new byte[]{(byte) u, (byte) (u >> 8)});
        out.execute(() -> { try { Thread.sleep(35); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } });
        send(3, new byte[2]);
    }
}

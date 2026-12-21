package dev.offport.keylink;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.view.KeyEvent;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import android.widget.FrameLayout;

/**
 * Shows assets/index.html (a touchpad above a keyboard) and passes what is pressed to the computer, over the USB cable
 * (needs root) or over Bluetooth. Nothing that is typed is stored or logged; the log holds only the root commands used to
 * switch the USB keyboard on and off.
 */
public class MainActivity extends Activity {
    private WebView web;
    private FrameLayout box;
    private Usb usb;
    private Bt bt;
    private volatile Link link;
    private Vibrator vib;
    private volatile boolean asked, typing;
    private volatile int typeGen, typeDone, typeTotal, typeSkipped;

    /* ---------- command log: every root command this app runs, with the time, kept for review ---------- */
    static volatile java.io.File logFile;
    static final Object LOGLOCK = new Object();
    static void log(String kind, String text) {
        java.io.File f = logFile; if (f == null) return;
        String at = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).format(new java.util.Date());
        StringBuilder b = new StringBuilder();
        for (String line : text.trim().split("\n")) if (!line.trim().isEmpty()) b.append(at).append("  ").append(kind).append("  ").append(line.trim()).append('\n');
        synchronized (LOGLOCK) {
            try {
                if (f.length() > 600000) {                 // keep the newest part when the file grows large
                    byte[] all = java.nio.file.Files.readAllBytes(f.toPath()); int from = all.length - 300000;
                    while (from < all.length && all[from] != '\n') from++;
                    try (java.io.FileOutputStream o = new java.io.FileOutputStream(f)) { o.write(all, from + 1, all.length - from - 1); }
                }
                try (java.io.FileOutputStream o = new java.io.FileOutputStream(f, true)) { o.write(b.toString().getBytes("UTF-8")); }
            } catch (Exception ignored) { }
        }
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        java.io.File dir = getExternalFilesDir(null);
        logFile = new java.io.File(dir != null ? dir : getFilesDir(), "commands.log");
        usb = new Usb(getApplicationContext()); bt = new Bt(getApplicationContext());
        vib = (Vibrator) getSystemService(VIBRATOR_SERVICE);
        box = new FrameLayout(this);
        box.setFitsSystemWindows(true);
        web = new WebView(this);
        web.setOverScrollMode(WebView.OVER_SCROLL_NEVER);
        web.setHapticFeedbackEnabled(false);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);          // remembers the theme and buzz choices
        web.getSettings().setAllowContentAccess(false);
        web.addJavascriptInterface(new Bridge(), "phone");
        box.addView(web);
        setContentView(box);
        colours("phosphor");
        web.loadUrl("file:///android_asset/index.html");
    }

    private void colours(String theme) {
        boolean grey = "alu".equals(theme);
        getWindow().setStatusBarColor(grey ? 0xFF8A8B8F : 0xFF000000);
        getWindow().setNavigationBarColor(grey ? 0xFF636468 : 0xFF000000);
        box.setBackgroundColor(grey ? 0xFF6C6D71 : 0xFF000000);
        web.setBackgroundColor(grey ? 0xFF6C6D71 : 0xFF000000);
    }

    @Override public void onBackPressed() {
        web.evaluateJavascript("window.goBack ? goBack() : false", v -> { if (!"true".equals(v)) finish(); });
    }

    /** While a computer is listening, the phone's volume buttons change the computer's volume. */
    @Override public boolean onKeyDown(int code, KeyEvent e) {
        Link l = link;
        if ((code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN) && l != null && l.host()) { l.media(code == KeyEvent.KEYCODE_VOLUME_UP ? 0xE9 : 0xEA); return true; }
        return super.onKeyDown(code, e);
    }
    @Override public boolean onKeyUp(int code, KeyEvent e) {
        Link l = link;
        if ((code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN) && l != null && l.host()) return true;
        return super.onKeyUp(code, e);
    }

    @Override protected void onResume() { super.onResume(); web.onResume(); }
    @Override protected void onPause() { super.onPause(); web.onPause(); }
    /** Closing the app always takes the keyboard and mouse away from the computer. */
    @Override protected void onDestroy() { super.onDestroy(); typeGen++; usb.stop(); bt.stop(); web.destroy(); }

    @Override public void onRequestPermissionsResult(int code, String[] p, int[] r) { if (code == 7 && r.length > 0 && r[0] == PackageManager.PERMISSION_GRANTED && link == bt) bt.start(); }

    private void screenOn(boolean on) { runOnUiThread(() -> { if (on) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); }); }

    /** Asks Android to make the phone visible for two minutes so a computer can find and pair with it. Android shows its own question. */
    private void visible() {
        runOnUiThread(() -> { try { startActivity(new Intent(android.bluetooth.BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE).putExtra(android.bluetooth.BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 120)); } catch (RuntimeException ignored) { } });
    }

    /** What the page can do: switch a link on and off, read its state, and send keys, mouse movement and media keys through it. */
    final class Bridge {
        @JavascriptInterface public void enable(String way) {
            Link want = "bt".equals(way) ? bt : usb, other = want == bt ? usb : bt;
            other.stop(); link = want; asked = false;
            if (want == bt && checkSelfPermission("android.permission.BLUETOOTH_CONNECT") != PackageManager.PERMISSION_GRANTED)
                runOnUiThread(() -> requestPermissions(new String[]{"android.permission.BLUETOOTH_CONNECT", "android.permission.BLUETOOTH_ADVERTISE"}, 7));
            want.start(); screenOn(true);
        }
        @JavascriptInterface public void disable() { Link l = link; if (l != null) l.stop(); screenOn(false); }
        @JavascriptInterface public String state() {
            Link l = link;
            try {
                if (l == null) return "{\"state\":\"off\"}";
                org.json.JSONObject j = l.state();
                // first use over Bluetooth: nothing is paired yet, so offer to make the phone visible (once)
                if (l == bt && "on".equals(j.optString("state")) && !j.optBoolean("host") && bt.fresh() && !asked) { asked = true; visible(); }
                return j.toString();
            } catch (Exception e) { return "{\"state\":\"off\"}"; }
        }
        /** Bluetooth only: make the phone visible so another computer can pair. */
        @JavascriptInterface public void pair() { if (link == bt) visible(); }
        @JavascriptInterface public void key(int code, int mods) { Link l = link; if (l != null) l.key(code & 0xFF, mods & 0xFF); }
        @JavascriptInterface public void mouse(int dx, int dy, int buttons, int wheel, int pan) { Link l = link; if (l != null) l.mouse(dx, dy, buttons, wheel, pan); }
        @JavascriptInterface public void media(int usage) { Link l = link; if (l != null) l.media(usage & 0x3FF); }
        /** A short vibration under the finger: "key" light, "button" firm, "scroll" very light. */
        @JavascriptInterface public void tick(String kind) {
            try {
                if (vib == null) return;
                if ("button".equals(kind)) vib.vibrate(VibrationEffect.createOneShot(18, 210));
                else if ("key".equals(kind)) vib.vibrate(VibrationEffect.createOneShot(10, 120));
                else vib.vibrate(VibrationEffect.createOneShot(5, 60));
            } catch (RuntimeException ignored) { }
        }
        /** The text on the phone's clipboard, for the paste sheet. Read only when the page asks. */
        @JavascriptInterface public String clip() {
            try {
                android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                android.content.ClipData d = cm == null ? null : cm.getPrimaryClip();
                if (d == null || d.getItemCount() == 0) return "";
                CharSequence t = d.getItemAt(0).coerceToText(MainActivity.this);
                return t == null ? "" : t.toString();
            } catch (RuntimeException e) { return ""; }
        }
        /** Types a text on the computer, one key at a time, as a US keyboard would. The text is not stored or logged. */
        @JavascriptInterface public void type(final String text) {
            final Link l = link; final int my = ++typeGen;
            if (l == null || text == null) return;
            typeTotal = text.length(); typeDone = 0; typeSkipped = 0; typing = true;
            final int gap = l == bt ? 12 : 6;
            new Thread(() -> {
                try {
                    for (int i = 0; i < text.length() && my == typeGen && l.host(); i++) {
                        char c = text.charAt(i); int k = Link.Hex.usage(c);
                        if (k != 0) { l.key(k & 0xFF, k >> 8); Thread.sleep(gap); l.key(0, 0); Thread.sleep(c == '\n' ? gap * 4 : gap); }
                        else if (c != '\r') typeSkipped++;
                        typeDone = i + 1;
                    }
                } catch (InterruptedException ignored) { }
                l.key(0, 0);
                if (my == typeGen) typing = false;
            }, "type").start();
        }
        @JavascriptInterface public void typeStop() { typeGen++; typing = false; }
        @JavascriptInterface public String typeState() { return "{\"on\":" + typing + ",\"done\":" + typeDone + ",\"total\":" + typeTotal + ",\"skipped\":" + typeSkipped + "}"; }
        @JavascriptInterface public void theme(String name) { runOnUiThread(() -> colours(name)); }
        @JavascriptInterface public String commandLogPath() { return logFile == null ? "" : logFile.getAbsolutePath(); }
    }
}

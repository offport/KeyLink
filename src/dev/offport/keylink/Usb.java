package dev.offport.keylink;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.util.concurrent.ArrayBlockingQueue;

/**
 * Makes the phone's USB port present a keyboard and a mouse to the computer it is plugged into. Needs root.
 *
 * Two functions take the place of the phone's usual USB set-up (the debugging link is put aside meanwhile, so the computer
 * sees a keyboard and mouse and nothing else): a plain keyboard (it also works before an operating system has
 * started) and a mouse that also carries the media keys. While they are present the phone identifies itself with a test
 * product number, so the computer treats it as a new device instead of reusing what it remembers about the phone.
 * Everything is taken out again when the page asks, when the app closes, and (by a small root watchdog) if the app dies.
 */
final class Usb implements Link {
    static final String G = "/config/usb_gadget/g1", C = G + "/configs/b.1", F0 = G + "/functions/hid.kl0", F1 = G + "/functions/hid.kl1";
    static final String VID = "0x1209", PID = "0x0001";        // pid.codes test numbers, for private experiments
    // Keyboard, 8 bytes: modifiers, reserved, six keys. No report number, so firmware set-up screens understand it.
    static final byte[] KB = Link.Hex.of("05010906A101 050719E029E71500250175019508 8102 950175088101 9505750105081901290591029501750391 01 95067508150025650507190029658100 C0");
    // Mouse (report 1): buttons, x, y, wheel, sideways wheel. Media key (report 2): one 16 bit usage, padded to the same length.
    static final byte[] MS = Link.Hex.of("05010902A1018501 0901A100 0509190129031500250195037501810295017505810305010930093109381581257F750895038106 050C0A380295018106 C0C0"
                                       + "050C0901A1018502 150026FF0319002AFF03751095018100 750895038103 C0");

    private final Context ctx;
    private volatile String state = "off", err = "", udc = "a600000.dwc3", restore = "";
    private volatile boolean host, hadAdb;
    private Process sh;
    private OutputStream in;
    private Pipe kb, ms;
    private volatile int gen;

    Usb(Context c) { ctx = c; }

    @Override public synchronized void start() {
        if (state.equals("on") || state.equals("starting") || state.equals("stopping")) return;
        state = "starting"; err = ""; host = false; restore = "";
        final int my = ++gen;
        new Thread(() -> begin(my), "usb-begin").start();
    }

    private void begin(final int my) {
        try {
            File dir = ctx.getFilesDir();
            try (FileOutputStream o = new FileOutputStream(new File(dir, "kb.desc"))) { o.write(KB); }
            try (FileOutputStream o = new FileOutputStream(new File(dir, "ms.desc"))) { o.write(MS); }
            Process p = new ProcessBuilder("su", "--mount-master").redirectErrorStream(true).start();
            synchronized (this) { sh = p; in = p.getOutputStream(); }
            MainActivity.log("INFO", "USB keyboard and mouse: switching on");
            new Thread(() -> read(p, my), "usb-read").start();
            cmd("echo \"#adb $(readlink " + C + "/function0)\"");
            cmd("echo \"#info $(cat " + G + "/UDC) $(cat " + G + "/idVendor) $(cat " + G + "/idProduct) $([ -L " + C + "/kl0 ] && echo stale)\"");
            new Thread(() -> {                                  // no answer means root was not given
                nap(9000);
                if (my == gen && state.equals("starting")) fail("The app was not given root access, or the phone's USB set-up did not answer.");
            }, "usb-wait").start();
        } catch (Exception e) { fail("Root is not available: " + e.getMessage()); }
    }

    private void read(Process p, int my) {
        try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
            for (String line; (line = r.readLine()) != null; ) {
                if (my != gen) break;
                if (line.startsWith("#st ")) { host = line.contains("configured"); continue; }
                MainActivity.log("INFO", "answer: " + line);
                if (line.startsWith("#adb")) hadAdb = line.contains("ffs.adb");
                else if (line.startsWith("#info")) setUp(line.trim().split(" +"));
                else if (line.startsWith("#hid")) opened(line.trim().split(" +"), my);
                else if (line.startsWith("#off")) { state = "off"; cmd("exit"); }
            }
        } catch (Exception ignored) { }
        if (my == gen && (state.equals("on") || state.equals("starting"))) fail("The root shell closed.");
    }

    /** "#info <controller> <vendor> <product> [stale]": remember how the port was, then add the keyboard and mouse. */
    private void setUp(String[] a) {
        SharedPreferences sp = ctx.getSharedPreferences("usb", Context.MODE_PRIVATE);
        boolean named = a.length > 3 && a[1].contains(".");                       // the controller name is missing when USB is unbound
        String u = named ? a[1] : sp.getString("udc", udc);
        String v = named ? a[2] : a.length > 2 ? a[1] : "0x18d1", pr = named ? a[3] : a.length > 2 ? a[2] : "0x4e11";
        boolean stale = a[a.length - 1].equals("stale") || PID.equals(pr);
        if (stale) { v = sp.getString("vid", "0x18d1"); pr = sp.getString("pid", "0x4e11"); hadAdb = sp.getBoolean("adb", true); }        // a previous run was cut short: use what it saved
        else sp.edit().putString("udc", u).putString("vid", v).putString("pid", pr).putBoolean("adb", hadAdb).apply();
        udc = u;
        restore = "echo \"\" > " + G + "/UDC; rm -f " + C + "/kl0 " + C + "/kl1; rmdir " + F0 + " " + F1 + " 2>/dev/null; " + (hadAdb ? "ln -s " + G + "/functions/ffs.adb " + C + "/function0 2>/dev/null; " : "") + "echo " + v + " > " + G + "/idVendor; echo " + pr + " > " + G + "/idProduct; echo " + u + " > " + G + "/UDC";
        String d = ctx.getFilesDir().getAbsolutePath();
        StringBuilder s = new StringBuilder();
        if (stale) s.append(restore).append("\nsleep 1\n");
        s.append("mkdir ").append(F0).append(' ').append(F1).append('\n')
         .append("echo 1 > ").append(F0).append("/protocol; echo 1 > ").append(F0).append("/subclass; echo 8 > ").append(F0).append("/report_length; cat ").append(d).append("/kb.desc > ").append(F0).append("/report_desc\n")
         .append("echo 0 > ").append(F1).append("/protocol; echo 0 > ").append(F1).append("/subclass; echo 6 > ").append(F1).append("/report_length; cat ").append(d).append("/ms.desc > ").append(F1).append("/report_desc\n")
         .append("echo \"\" > ").append(G).append("/UDC\n")
         .append(hadAdb ? "rm -f " + C + "/function0\n" : "")
         .append("ln -s ").append(F0).append(' ').append(C).append("/kl0; ln -s ").append(F1).append(' ').append(C).append("/kl1\n")
         .append("echo ").append(VID).append(" > ").append(G).append("/idVendor; echo ").append(PID).append(" > ").append(G).append("/idProduct\n")
         .append("echo ").append(u).append(" > ").append(G).append("/UDC\n")
         // the watchdog: if this app disappears while the keyboard is still present, take it out again
         .append("setsid sh -c 'echo $$ > /sys/fs/cgroup/cgroup.procs; while [ -d /proc/").append(android.os.Process.myPid()).append(" ] && [ -L ").append(C).append("/kl0 ]; do sleep 2; done; [ -L ").append(C).append("/kl0 ] && { ").append(restore).append("; }' >/dev/null 2>&1 &\n")
         .append("sleep 1\n")
         .append("echo \"#hid $(cat ").append(F0).append("/dev) $(cat ").append(F1).append("/dev) $(ls /dev/hidg* 2>/dev/null | tr '\\n' ' ')\"");
        cmd(s.toString());
    }

    /** "#hid <major:minor> <major:minor> <device files...>": open the two device files for writing. */
    private void opened(String[] a, final int my) {
        try {
            String k = "/dev/hidg" + a[1].split(":")[1], m = "/dev/hidg" + a[2].split(":")[1];
            boolean hk = false, hm = false;
            for (String x : a) { if (x.equals(k)) hk = true; if (x.equals(m)) hm = true; }
            if (!hk || !hm) { fail("The phone did not create the keyboard and mouse (" + k + ", " + m + ")."); return; }
            synchronized (this) { kb = new Pipe(k, 8); ms = new Pipe(m, 6); }
            state = "on";
            new Thread(() -> { while (my == gen && state.equals("on")) { raw("echo \"#st $(cat /sys/class/udc/" + udc + "/state)\""); nap(1000); } }, "usb-state").start();
        } catch (Exception e) { fail("Could not open the keyboard and mouse: " + e.getMessage()); }
    }

    private void fail(String why) {
        err = why; MainActivity.log("INFO", "USB failed: " + why);
        closePipes();
        if (!restore.isEmpty()) cmd(restore);
        cmd("exit");
        state = "failed";
    }
    private synchronized void closePipes() { if (kb != null) kb.close(); if (ms != null) ms.close(); kb = ms = null; }

    @Override public synchronized void stop() {
        if (state.equals("off") || state.equals("stopping")) return;
        if (state.equals("failed")) { state = "off"; return; }
        boolean had = !restore.isEmpty();
        state = "stopping"; host = false;
        closePipes();
        MainActivity.log("INFO", "USB keyboard and mouse: switching off");
        if (had) { cmd(restore); cmd("echo '#off'"); } else { cmd("exit"); state = "off"; gen++; }
        final int my = gen;
        new Thread(() -> { nap(6000); if (my == gen && state.equals("stopping")) { state = "off"; Process p = sh; if (p != null) p.destroy(); } }, "usb-stop").start();
    }

    @Override public JSONObject state() throws Exception {
        return new JSONObject().put("state", state).put("link", "usb").put("host", host).put("name", "").put("err", err);
    }
    @Override public boolean host() { return state.equals("on") && host; }

    @Override public void key(int code, int mods) { Pipe p = kb; if (p != null && host) p.put(new byte[]{(byte) mods, 0, (byte) code, 0, 0, 0, 0, 0}, true); }
    @Override public void mouse(int dx, int dy, int b, int w, int pan) {
        Pipe p = ms; if (p == null || !host) return;
        p.put(new byte[]{1, (byte) (b & 7), Link.Hex.clamp(dx), Link.Hex.clamp(dy), Link.Hex.clamp(w), Link.Hex.clamp(pan)}, dx == 0 && dy == 0);
    }
    @Override public void media(int u) {
        Pipe p = ms; if (p == null || !host) return;
        p.put(new byte[]{2, (byte) u, (byte) (u >> 8), 0, 0, 0}, true); p.put(new byte[0], true); p.put(new byte[]{2, 0, 0, 0, 0, 0}, true);
    }

    /** A command for the root shell, written to the log. */
    private void cmd(String c) { MainActivity.log("CMD", c); raw(c); }
    private synchronized void raw(String c) { try { if (in != null) { in.write((c + "\n").getBytes("UTF-8")); in.flush(); } } catch (Exception ignored) { } }
    private static void nap(long ms) { try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } }

    /** One device file, kept open by a root helper that copies fixed-size reports from this app to it. What is typed is never logged. */
    static final class Pipe {
        private final Process p; private final OutputStream o;
        private final ArrayBlockingQueue<byte[]> q = new ArrayBlockingQueue<>(96);
        private volatile boolean alive = true; private final Thread t;
        Pipe(String dev, int len) throws Exception {
            String c = "exec /system/bin/dd of=" + dev + " bs=" + len + " 2>/dev/null";
            MainActivity.log("CMD", "su -c \"" + c + "\"   (carries the key and mouse reports; their content is not logged)");
            p = new ProcessBuilder("su", "-c", c).start(); o = p.getOutputStream();
            t = new Thread(() -> {
                try { while (alive) { byte[] r = q.take(); if (r.length == 0) { Thread.sleep(35); continue; } o.write(r); o.flush(); } } catch (Exception ignored) { }
            }, "usb-pipe"); t.start();
        }
        /** Movement may be dropped when the queue is full; presses and releases never are. */
        void put(byte[] r, boolean must) { if (!q.offer(r) && must) { q.clear(); q.offer(r); } }
        void close() { alive = false; t.interrupt(); try { o.close(); } catch (Exception ignored) { } p.destroy(); }
    }
}

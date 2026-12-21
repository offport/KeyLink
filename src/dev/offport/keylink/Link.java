package dev.offport.keylink;

import org.json.JSONObject;

/** One way of reaching the computer (USB cable or Bluetooth). Both present the same keyboard, mouse and media keys. */
interface Link {
    void start();
    void stop();
    /** state: off | starting | on | stopping | failed; link: usb | bt; host: a computer is listening; name; err. */
    JSONObject state() throws Exception;
    boolean host();
    /** One keyboard key (usage from the keyboard page) with modifier bits; code 0 means "no key held". */
    void key(int code, int mods);
    void mouse(int dx, int dy, int buttons, int wheel, int pan);
    /** One press of a media key (usage from the consumer page). */
    void media(int usage);

    final class Hex {
        static byte[] of(String s) { s = s.replace(" ", ""); byte[] b = new byte[s.length() / 2]; for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16); return b; }
        private static final String PLAIN = "-=[]\\;'`,./", SHIFT = "_+{}|:\"~<>?";
        private static final int[] PUNCT = {0x2D, 0x2E, 0x2F, 0x30, 0x31, 0x33, 0x34, 0x35, 0x36, 0x37, 0x38};
        /** The key that types this character on a US keyboard: modifier bits in the high byte, key in the low byte; 0 when there is none. */
        static int usage(char c) {
            if (c >= 'a' && c <= 'z') return 0x04 + c - 'a';
            if (c >= 'A' && c <= 'Z') return 0x200 | (0x04 + c - 'A');
            if (c >= '1' && c <= '9') return 0x1E + c - '1';
            if (c == '0') return 0x27;
            if (c == ' ') return 0x2C;
            if (c == '\n') return 0x28;
            if (c == '\t') return 0x2B;
            int i = ")!@#$%^&*(".indexOf(c);
            if (i == 0) return 0x200 | 0x27;
            if (i > 0) return 0x200 | (0x1E + i - 1);
            if ((i = PLAIN.indexOf(c)) >= 0) return PUNCT[i];
            if ((i = SHIFT.indexOf(c)) >= 0) return 0x200 | PUNCT[i];
            return 0;
        }
        static byte clamp(int v) { return (byte) Math.max(-127, Math.min(127, v)); }
    }
}

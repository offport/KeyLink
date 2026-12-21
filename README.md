# KeyLink

**Use an Android phone as a keyboard, trackpad and media keys for a computer.**

> [!IMPORTANT]
> **Root required for USB mode.** The USB cable link needs a rooted phone (Magisk) and a kernel with the USB HID gadget function. **Bluetooth mode works without root.**

KeyLink makes a phone show up on a computer as an ordinary keyboard and mouse, over a **USB cable** (rooted phones) or **Bluetooth** (no root). Nothing is installed on the computer, so it also works where you cannot install software or where USB drives are blocked.

**[Try the live demo](https://offport.github.io/KeyLink/)** (the app's real screen in your browser, with sample data).

![KeyLink: start screen, phone keyboard and full PC keyboard](screenshots/keylink-start.png)

![KeyLink: media keys and paste](screenshots/keylink-more.png)

The second look, Space grey (the THEME button switches between the two):

![KeyLink in the Space grey theme: start screen, phone keyboard, PC keyboard and media keys](screenshots/keylink-space-grey.png)

## What it does

- **Keyboard:** a compact phone layout, a full PC layout (function keys, Ctrl, Alt, Win or Cmd) and a media layout (play, next, volume, mute).
- **Trackpad:** move, tap to click, two fingers to scroll and right-click, three-finger swipes for window switching.
- **Paste:** type a block of text into the computer key by key, for machines where the clipboard cannot be shared.
- **Windows / Linux or Mac:** switches the shortcut keys.
- **Two looks:** green terminal and space grey. Optional vibration on key presses.

## The two links

| | USB cable | Bluetooth |
|---|---|---|
| Root | Needed | Not needed |
| Works before the system starts (BIOS, disk unlock, login) | Yes, as a plain boot keyboard | No |
| Set-up on the computer | None | Pair once |

**USB** adds two HID functions (keyboard, and mouse with media keys) to the phone's USB gadget through configfs. While it is on, the phone's debugging link is set aside and the phone identifies itself with test numbers `1209:0001` from pid.codes. Everything is put back when you switch it off, when the app closes, and by a small watchdog if the app is killed.

**Bluetooth** uses Android's own HID device role (`BluetoothHidDevice`), available since Android 9.

## What it needs

- Android 9 or newer.
- For USB: root (Magisk) and a kernel with the USB HID gadget function (`/config/usb_gadget`, `hid` function). Many custom kernels have it; many stock ones do not.
- For Bluetooth: the Nearby devices permission.

## What it does on the phone

- Permissions: Bluetooth connect and advertise, vibrate. No network access.
- In USB mode it runs root commands to set up and remove the gadget. Each root command is written to `commands.log` in the app's own files folder so you can see exactly what was done. **Typed keys are never logged.**

## Status

Experimental. Written for and tried on one phone (LineageOS with Magisk). USB mode depends on the phone's kernel and has not been tried across devices or computers. Use it on your own machines.

## Build

No Gradle and no Android Studio: one script compiles, packs and signs the app.

You need a JDK (17 or newer), and from the Android SDK the build tools (35) and the `android.jar` of platform 35.

```sh
ANDROID_JAR=/path/to/platforms/android-35/android.jar \
BUILD_TOOLS=/path/to/build-tools/35.0.0 \
./build.sh
```

The APK lands in `out/`. It is signed with a debug key that the script creates on first use; to use your own, set `KEYSTORE` and `KEYSTORE_PASS`.

The script also runs inside Termux on the phone itself (install a JDK plus the `d8`, `aapt`, `aapt2` and `apksigner` packages): leave `BUILD_TOOLS` unset there.

No APK is published here. Build it yourself and install it with `adb install out/keylink.apk`.

## Layout

| Path | What it is |
|---|---|
| `src/` | `Usb.java` (USB gadget), `Bt.java` (Bluetooth), `MainActivity.java` (wrapper) |
| `assets/index.html` | The whole interface; opens in a desktop browser with a pretend computer |
| `index.html` | The demo page served by GitHub Pages |
| `build.sh` | Build script |

The bundled font is IBM Plex Mono, under the SIL Open Font License (`assets/fonts/IBMPlex-OFL.txt`).

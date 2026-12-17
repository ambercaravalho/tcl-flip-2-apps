# tcl-flip-2-apps

Fixes for the TCL Flip 2 / TCL Flip Go, a flip phone running Android 11 with the locked-down
**DumbDown Launcher**. Everything here needs a rooted phone with Magisk. The LSPosed module also
needs LSPosed, which is set up in [microG and LSPosed](#microg-and-lsposed).

| Module     | Type    | What it does |
| ---------- | ------- | ------------ |
| `magisk/`  | Magisk  | Unlocks every launcher tile, skips activation, keeps the browser enabled, lets apps use Google's WebView, removes the "LSPosed loaded" notification. |
| `lsposed/` | LSPosed | Shows Magisk and the browser, hides unused tiles, adds cursor apps, lets Quack and the release notes through, keeps Settings and the browser light, drops the "fully charged" notification. |

## Installing

**Magisk module.** Build the zip, install it with Magisk and reboot:

```bash
./build.sh
adb push tcl-flip-fixes.zip /data/local/tmp/
adb shell su -c 'magisk --install-module /data/local/tmp/tcl-flip-fixes.zip'
adb reboot
```

To remove it, delete it in the Magisk app and reboot.

**LSPosed module.** Install the prebuilt APK, then open the LSPosed manager:

```bash
adb install lsposed/tcl-flip-tweaks.apk
adb shell am start -n org.lsposed.manager/.ui.activity.MainActivity
```

In **Modules**, enable TCL Flip Tweaks and tick the apps in its scope: DumbDown Launcher, Settings,
System UI and Browser. Then restart those apps or reboot. To remove it, disable it in the manager or
uninstall it.

**Rebuilding.** The prebuilt APKs are committed. `build.sh` rebuilds both APKs and the Magisk zip.
It only needs the Android SDK (build-tools 36, platform 36) and a JDK 11+, and signs with your debug
keystore.

**Upgrading from the old modules.** These replace five earlier modules. In Magisk, remove
`dumbdown_plan_unlock`, `lsposed_notif_off` and `google_webview_provider`; uninstall
`com.amber.dumbdownunhide` and `com.amber.tcltweaks`; then install the two above and reboot.

## Magisk module: TCL Flip Fixes

**Launcher unlock.** The launcher locks most of its tiles behind a subscription and a pairing step
whose server no longer exists. At every boot, the module writes the launcher's own settings so it
believes the subscription is active and setup is done. Every tile opens, and the phone boots
straight to the home screen. It also blocks the dead server, so nothing can re-lock the tiles
later. Since v6.50.0 the launcher also disables the browser once. The module stops that from
happening, and re-enables the browser at the next boot if it was disabled anyway.

**LSPosed notification off.** LSPosed posts a permanent "LSPosed loaded" notification. The manager
has a switch to turn it off, but on this phone the switch is greyed out, so the module sets it
directly in LSPosed's settings at boot. Other LSPosed notifications are unaffected. The setting
stays after you remove the module; to get the notification back, run this once and reboot:

```bash
adb shell su -c "magisk --sqlite \"ATTACH DATABASE '/data/adb/lspd/config/modules_config.db' AS lspd; DELETE FROM lspd.configs WHERE module_pkg_name='lspd' AND key='enable_status_notification'; DETACH DATABASE lspd\""
```

**Google WebView.** Apps that show web pages use the system WebView. The phone's is version 83 from
2020, which some sites refuse; Proton Mail's settings pages, for example, say the browser is out of
date. The stock WebView can't be updated, so the module lets Google's **Android System WebView**
take over. It doesn't need Google Play services, and the stock WebView stays as the fallback.

1. Install Android System WebView from Aurora Store. Aurora's search only shows the beta, dev and
   canary versions, so open the stable one directly:

   ```bash
   adb shell am start -a android.intent.action.VIEW -d 'market://details?id=com.google.android.webview' com.aurora.store
   ```

2. Reboot if the module was already installed.
3. Check: `adb shell dumpsys webviewupdate | grep Current` should name `com.google.android.webview`.

Aurora Store keeps it updated from then on. Without it, the stock WebView stays in use.

Log: `/data/local/tmp/tcl_flip_fixes.log`. Removing the module leaves the launcher's last settings
in place; delete `/data/data/com.offlineinc.dumbdownlauncher/shared_prefs/device_pairing.xml` for a
clean start.

## LSPosed module: TCL Flip Tweaks

**Scope:** DumbDown Launcher, Settings, System UI and Browser. Untick an app to drop its fixes.

### DumbDown Launcher

The launcher decides what appears in its app drawer and home grid, and which apps get the
on-screen cursor. The module changes those choices. Each one is a list at the top of
[`UnhideHook.java`](lsposed/src/com/amber/tclflip/UnhideHook.java). Edit the lists, run
`./build.sh`, reinstall and restart the launcher.

- **`UNHIDE`**: apps the launcher deliberately hides, to show anyway. Currently Magisk, Chrome and
  Chromium.
- **`HIDE`**: tiles to hide. Currently dumb keys, 2-factor auth, device setup, rideshare, signal
  (the launcher's own client, not the Signal app), smart cal, free up space, smart txt, contact
  sync and roulette (the server only allows Offline's own lines). Hiding dumb keys only hides its
  settings tile; the keyboard keeps working.
- **`RENAME`**: tiles to relabel. Currently smart music becomes "spotify".
- **`MOUSE_APPS`**: apps that turn the cursor on when opened from the launcher, like the browser
  does. Currently Aurora Store, Aurral, Home Assistant, Immich, LSPosed, Lyft, Magisk, My Tello,
  Pebble, Proton Mail, Signal and Telegram.

**Quack and release notes.** The Magisk module blocks Offline's server entirely. The LSPosed module
lets exactly two kinds of request through, listed in `ALLOWED` in
[`BackendFilter.java`](lsposed/src/com/amber/tclflip/BackendFilter.java): Quack posts and the
release notes. Quack posts go out without your phone number, and Quack locations are rounded to
about 11 km. Everything else on that server (registration, plan checks, contact sync, roulette)
stays blocked. If any part of the filter fails to load, the whole server stays blocked.

The launcher's code is obfuscated and changes with every update, so the module finds what it needs
by content rather than by name, which usually survives updates. If an update does break a step,
the log says `not found`, and the other steps keep working.

### Settings, browser and System UI

- **Settings stays in light mode.** TCL's dark mode for Settings is only half done, leaving black
  text on dark backgrounds, so Settings stays light while the rest of the phone is dark.
- **The browser stays in light mode.** Its dark mode has the same problem, so the module sets the
  browser's own Theme setting to Light every time it starts.
- **No "Battery is fully charged" notification.** Low-battery and battery saver warnings still
  show.

Log:

```bash
adb shell su -c 'cat /data/adb/lspd/log/modules_*.log' | grep TclFlip
```

## Troubleshooting

**Magisk only installed `module.prop`.** This happens on this phone now and then. Copy the rest of
the `magisk/` folder into `/data/adb/modules/tcl_flip_fixes/` by hand and reboot.

**The cursor stopped working after restarting the launcher.** Force-stopping the launcher kills its
cursor service, and Android doesn't restart it. Reboot, or:

```bash
adb shell su -c 'settings delete secure enabled_accessibility_services && settings put secure enabled_accessibility_services com.offlineinc.dumbdownlauncher/com.offlineinc.dumbdownlauncher.MouseAccessibilityService && settings put secure accessibility_enabled 1'
```

**Web pages draw partly or entirely white.** Logos, icons or even text go missing. The phone's GPU
driver sometimes chokes on cached graphics data, and clearing the cache fixes it. For the browser:

```bash
adb shell am force-stop org.chromium.chrome
adb shell su -c 'cd /data/data/org.chromium.chrome/app_chrome && rm -rf ShaderCache GrShaderCache GraphiteDawnCache Default/GPUCache Default/DawnCache'
```

For web pages inside another app, force-stop that app and delete
`/data/data/<app package>/app_webview/Default/GPUCache`.

**Tapping through screens over adb.** There's no touchscreen, but injected taps work. Find
coordinates with `adb shell uiautomator dump /sdcard/ui.xml && adb shell cat /sdcard/ui.xml`
(look for `bounds=`), then `adb shell input tap X Y`.

## microG and LSPosed

<details>
<summary><b>Setup steps</b></summary>

The phone has no Google services, so apps that need them (Uber Lite, push notifications) don't
work. [microG](https://microg.org) replaces them, but it needs *signature spoofing*, which the stock
ROM lacks. LSPosed with the FakeGApps module adds it. Nothing here is in this repo; download:

- **GmsCore** and **Companion** from `microg` on GitHub
- **`microg_installer_revived_again`** from `spacealtctrl`
- **LSPosed v1.11.0** from `JingMatrix`. Not Vector: Vector v2.x says "Activated" but never loads
  any modules.
- **FakeGApps 6.6** from `whew-inc`

**1. Install microG as a system app.** First check the download wasn't truncated (microG's releases
have a history of that). The signer should be `O=NOGAPPS Project`:

```bash
unzip -p com.google.android.gms-*.apk META-INF/CERT.RSA \
  | openssl pkcs7 -inform DER -print_certs | openssl x509 -noout -subject
```

Install both APKs as normal apps *before* the module, because the module only promotes what's
already installed:

```bash
adb install com.google.android.gms-250932030.apk
adb install com.android.vending-84022630.apk
adb push microg_installer_revived_again-v1.1.2.zip /data/local/tmp/
adb shell su -c 'magisk --install-module /data/local/tmp/microg_installer_revived_again-v1.1.2.zip'
adb reboot
```

**2. Enable Zygisk, then install LSPosed and FakeGApps:**

```bash
adb push microg/enable_zygisk.sh /data/local/tmp/
adb shell su -c 'sh /data/local/tmp/enable_zygisk.sh'
adb reboot
adb push LSPosed-v1.11.0-7209-zygisk-release.zip /data/local/tmp/
adb shell su -c 'magisk --install-module /data/local/tmp/LSPosed-v1.11.0-7209-zygisk-release.zip'
adb install app-release.apk      # FakeGApps
adb reboot
```

LSPosed's usual way into its manager (a notification) doesn't work on this phone, so install the
manager from the LSPosed zip:

```bash
unzip -j LSPosed-v1.11.0-7209-zygisk-release.zip manager.apk && adb install manager.apk
adb shell am start -n org.lsposed.manager/.ui.activity.MainActivity
```

In the manager, enable **FakeGapps** with only **System Framework** ticked, and reboot.

**3. Check and finish.** Open microG's settings; under *Self-Check*, "System spoofs signature" must
be ticked:

```bash
adb shell am start -n com.google.android.gms/org.microg.gms.ui.SettingsActivity
```

Grant microG location access, which it doesn't get automatically:

```bash
for p in ACCESS_COARSE_LOCATION ACCESS_FINE_LOCATION ACCESS_BACKGROUND_LOCATION; do
  adb shell su -c "pm grant com.google.android.gms android.permission.$p"
done
```

For push notifications, turn on Device Registration and Cloud Messaging in microG's settings. The
launcher doesn't show microG or the LSPosed manager, so open them with the `am start` commands
above.

**Removing it:** delete `microg_installer_revived_again` and `zygisk_lsposed` in Magisk, reboot,
then `adb uninstall` `com.google.android.gms`, `com.android.vending`,
`inc.whew.android.fakegapps` and `org.lsposed.manager`.

</details>

## Stock apps

To reinstall one of the phone's own apps, download it from the official releases and
`adb install` it. Each release lists a `sha256` to check. Take the release tagged *Latest*, not a
*Pre-release*.

| App               | Releases                                                                                   |
| ----------------- | ------------------------------------------------------------------------------------------ |
| DumbDown Launcher | [Offline-DC/dumb-down-launcher](https://github.com/Offline-DC/dumb-down-launcher/releases) |
| DumbTT9 keyboard  | [Offline-DC/dumbtt9](https://github.com/Offline-DC/dumbtt9/releases)                       |
| Voice to Text     | [Offline-DC/voicetotextapp](https://github.com/Offline-DC/voicetotextapp/releases)         |

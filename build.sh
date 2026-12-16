#!/bin/sh
# Builds everything with plain SDK tools - no Gradle, no Maven:
#   lsposed/tcl-flip-tweaks.apk                         the LSPosed module
#   magisk/system/product/overlay/WebViewProviders.apk  the WebView overlay
#   tcl-flip-fixes.zip                                  the Magisk module
#
# The Xposed API classes under lsposed/stubs/ are compile-only: they are on
# javac's classpath but never dexed, because LSPosed supplies the real ones at
# runtime and a module that bundles its own copy fails to load.
#
# Overrides: ANDROID_HOME / ANDROID_SDK_ROOT, BUILD_TOOLS, PLATFORM, KEYSTORE,
# KS_ALIAS, KS_PASS (defaults to the standard Android debug keystore).
set -eu

cd "$(dirname "$0")"

SDK=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}}
BT=$SDK/build-tools/${BUILD_TOOLS:-36.0.0}
ANDROID_JAR=$SDK/platforms/${PLATFORM:-android-36}/android.jar
KEYSTORE=${KEYSTORE:-$HOME/.android/debug.keystore}
KS_ALIAS=${KS_ALIAS:-androiddebugkey}
KS_PASS=${KS_PASS:-android}
export KS_PASS

LSPOSED_APK=lsposed/tcl-flip-tweaks.apk
OVERLAY_APK=magisk/system/product/overlay/WebViewProviders.apk
MAGISK_ZIP=tcl-flip-fixes.zip
B=build

for f in "$BT/d8" "$BT/aapt2" "$BT/zipalign" "$BT/apksigner" "$ANDROID_JAR" "$KEYSTORE"; do
    [ -e "$f" ] || { echo "missing: $f" >&2; exit 1; }
done

# sign <unsigned apk> <out>
sign() {
    "$BT/zipalign" -f -p 4 "$1" "$1.aligned"
    "$BT/apksigner" sign --ks "$KEYSTORE" --ks-key-alias "$KS_ALIAS" \
        --ks-pass env:KS_PASS --key-pass env:KS_PASS \
        --v4-signing-enabled false \
        --out "$2" "$1.aligned"
    "$BT/apksigner" verify "$2"
    echo "built $2"
}

rm -rf "$B"
mkdir -p "$B/stubs" "$B/classes" "$B/dex" "$B/overlay"

# LSPosed module
javac --release 8 -d "$B/stubs" -cp "$ANDROID_JAR" $(find lsposed/stubs -name '*.java')
javac --release 8 -Xlint:all -d "$B/classes" -cp "$ANDROID_JAR:$B/stubs" $(find lsposed/src -name '*.java')
"$BT/d8" --release --min-api 30 --lib "$ANDROID_JAR" --classpath "$B/stubs" \
    --output "$B/dex" $(find "$B/classes" -name '*.class')
"$BT/aapt2" link -o "$B/lsposed.apk" -I "$ANDROID_JAR" \
    --manifest lsposed/AndroidManifest.xml -A lsposed/assets \
    --min-sdk-version 30 --target-sdk-version 30 \
    --version-code 1 --version-name 1.0.0
(cd "$B/dex" && zip -q -X ../lsposed.apk classes.dex)
sign "$B/lsposed.apk" "$LSPOSED_APK"

# WebView overlay. Target SDK 28: see the comment in webview-overlay/AndroidManifest.xml.
"$BT/aapt2" compile --dir webview-overlay/res -o "$B/overlay/res.zip"
"$BT/aapt2" link -o "$B/overlay.apk" -I "$ANDROID_JAR" \
    --manifest webview-overlay/AndroidManifest.xml \
    --min-sdk-version 28 --target-sdk-version 28 \
    --version-code 1 --version-name 1.0.0 \
    "$B/overlay/res.zip"
sign "$B/overlay.apk" "$OVERLAY_APK"

# Magisk module
rm -f "$MAGISK_ZIP"
(cd magisk && zip -q -r -X "../$MAGISK_ZIP" . -x '.DS_Store' '*/.DS_Store')
echo "built $MAGISK_ZIP"

#!/system/bin/sh
# Runs in Magisk's late_start service mode, after the user unlocks, so the
# launcher's credential-encrypted /data/data is readable.
#
# The launcher locks features behind a backend that no longer exists
# (offline-dc-backend-...herokuapp.com, null-routed in system/etc/hosts). This
# writes the app's own "unlocked / activated" values into its SharedPreferences:
#
#   1. Plan/subscription gate - device_pairing:
#        has_subscription=true, hide_smart_txt=false, hide_audio_bundle=false
#   2. Boot SIM-check / activation (MainActivity's "boot_registration" step) -
#      device_pairing: is_paired=true, device_registered=true
#      and launcher_prefs: setup_skipped=true
#
# These are exactly the values the app itself writes on a successful pairing or
# when the user taps "skip pairing" / "skip setup", so no app code is modified.
# With the backend null-routed, the background refresh fails and hits the app's
# "skipped" branch, leaving these values intact.
#
# It also keeps the browser available. Since v6.50.0 the launcher runs a one-time
# "browser switch off" at start-up - `pm disable-user` on every browser in
# BROWSERS - and records it as launcher_prefs: browser_disabled_once=true. That
# flag is set here so the switch-off is skipped, and any browser left disabled
# (by a data wipe that let the switch-off win the race, or by the diagnostics
# screen's "browser off" toggle) is re-enabled.

PKG=com.offlineinc.dumbdownlauncher
PREFDIR=/data/data/$PKG/shared_prefs
PAIRING=$PREFDIR/device_pairing.xml
LAUNCHER=$PREFDIR/launcher_prefs.xml
BROWSERS="com.android.chrome org.chromium.chrome"
LOG=/data/local/tmp/tcl_flip_fixes.log

CHANGED=0

log() { echo "$(date '+%Y-%m-%d %H:%M:%S') $*" >> "$LOG" 2>/dev/null; }

# set_bools <prefs-file> <key>=<value>...
# Replaces each existing <boolean name="key" .../> or inserts it before </map>,
# in one pass. Only patches a file that already exists (so we never create one
# with the wrong owner/SELinux context), and writes back in place - preserving
# the inode, owner, mode and context - only when the content actually changes.
set_bools() {
    f=$1
    shift
    if [ ! -f "$f" ]; then
        log "skip $*: $(basename "$f") does not exist yet"
        return 0
    fi
    tmp="$f.unlock.tmp"
    awk -v pairs="$*" -v changes="$tmp.keys" '
        BEGIN {
            n = split(pairs, kv, " ")
            for (i = 1; i <= n; i++) { split(kv[i], p, "="); want[p[1]] = p[2] }
        }
        function put(k,  line) {
            line = "    <boolean name=\"" k "\" value=\"" want[k] "\" />"
            if ($0 != line) print k "=" want[k] > changes
            print line
            seen[k] = 1
        }
        match($0, /<boolean name="[^"]*"/) {
            k = substr($0, RSTART + 15, RLENGTH - 16)
            if (k in want) { put(k); next }
        }
        /<\/map>/ {
            for (k in want) if (!(k in seen)) { $0 = ""; put(k) }
            print "</map>"; next
        }
        { print }
    ' "$f" > "$tmp" 2>/dev/null
    if [ ! -s "$tmp" ]; then
        log "awk produced empty output for $(basename "$f") - skipping"
        rm -f "$tmp" "$tmp.keys"
        return 0
    fi
    if cmp -s "$tmp" "$f"; then
        rm -f "$tmp" "$tmp.keys"
        return 0
    fi
    cat "$tmp" > "$f"
    restorecon "$f" 2>/dev/null
    log "set $(tr '\n' ' ' < "$tmp.keys" 2>/dev/null)in $(basename "$f")"
    rm -f "$tmp" "$tmp.keys"
    CHANGED=1
}

# Wait for CE storage / the primary prefs file to become readable (FBE unlock timing).
i=0
while [ ! -r "$PAIRING" ] && [ "$i" -lt 180 ]; do
    sleep 2
    i=$((i + 2))
done
if [ ! -r "$PAIRING" ]; then
    log "launcher prefs not accessible after ${i}s - skipping this boot"
    exit 0
fi

set_bools "$PAIRING" has_subscription=true hide_smart_txt=false hide_audio_bundle=false \
    is_paired=true device_registered=true
set_bools "$LAUNCHER" setup_skipped=true browser_disabled_once=true

DISABLED=$(pm list packages -d 2>/dev/null)
for p in $BROWSERS; do
    if echo "$DISABLED" | grep -qx "package:$p"; then
        if pm enable "$p" >/dev/null 2>&1; then
            log "re-enabled $p"
            CHANGED=1
        else
            log "couldn't re-enable $p"
        fi
    fi
done

# Force-stop so the launcher reloads its prefs and rebuilds its onboarding and
# tile state on next launch.
if [ "$CHANGED" -eq 1 ]; then
    am force-stop "$PKG" 2>/dev/null
    log "applied changes and force-stopped $PKG"
else
    log "launcher prefs already in place"
fi
exit 0

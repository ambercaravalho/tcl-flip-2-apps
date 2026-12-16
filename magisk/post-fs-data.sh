#!/system/bin/sh
# Turns off LSPosed's persistent "LSPosed loaded" notification by setting its
# own enable_status_notification preference to false.
#
# LSPosed keeps that preference in /data/adb/lspd/config/modules_config.db and
# reads it at BOOT_COMPLETED: when false, it cancels the notification instead of
# posting it. The manager's toggle for it is greyed out on this phone. The value
# is a serialized java.lang.Boolean, written through Magisk's own SQLite
# connection. This runs before system_server starts, well before BOOT_COMPLETED.

DB=/data/adb/lspd/config/modules_config.db
BOOL_FALSE=ACED0005737200116A6176612E6C616E672E426F6F6C65616ECD207280D59CFAEE0200015A000576616C7565787000
ROW="module_pkg_name='lspd' AND user_id=0 AND \"group\"='config' AND key='enable_status_notification'"
LOG=/data/local/tmp/tcl_flip_fixes.log

log() { echo "$(date '+%Y-%m-%d %H:%M:%S') $*" >> "$LOG" 2>/dev/null; }

# lspd_sql <statements>
lspd_sql() {
    magisk --sqlite "ATTACH DATABASE '$DB' AS lspd; $1; DETACH DATABASE lspd" 2>&1
}

if [ ! -f "$DB" ]; then
    log "no $DB yet (LSPosed not installed?) - skipping the notification setting"
    exit 0
fi

if [ "$(lspd_sql "SELECT hex(data) AS v FROM lspd.configs WHERE $ROW")" = "v=$BOOL_FALSE" ]; then
    log "LSPosed notification already off"
    exit 0
fi

out=$(lspd_sql "INSERT OR REPLACE INTO lspd.configs (module_pkg_name,user_id,\"group\",key,data) VALUES ('lspd',0,'config','enable_status_notification',X'$BOOL_FALSE')")
restorecon "$DB" "$DB-wal" "$DB-shm" 2>/dev/null

if [ "$(lspd_sql "SELECT hex(data) AS v FROM lspd.configs WHERE $ROW")" = "v=$BOOL_FALSE" ]; then
    log "turned the LSPosed notification off"
else
    log "couldn't turn the LSPosed notification off: $out"
fi
exit 0

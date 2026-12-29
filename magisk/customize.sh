SKIPUNZIP=0
ui_print "- android-pkill early boot watcher"
ui_print "- Log and rules: /data/adb/pkill"
ui_print "- Recovery: if something you denied breaks boot, boot Magisk safe mode"
ui_print "  (hold Volume Down) or create /data/adb/pkill/disable"
mkdir -p /data/adb/pkill
set_perm_recursive "$MODPATH" 0 0 0755 0755

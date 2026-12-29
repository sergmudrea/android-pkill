#!/system/bin/sh
# late_start: starts the watcher if post-fs-data did not (e.g. KernelSU/APatch configs).
MODDIR=${0%/*}
[ -f /data/adb/pkill/disable ] && exit 0
if [ ! -f /data/adb/pkill/pkilld.pid ] || ! kill -0 "$(cat /data/adb/pkill/pkilld.pid 2>/dev/null)" 2>/dev/null; then
  nohup sh "$MODDIR/pkilld.sh" service >/dev/null 2>&1 &
fi

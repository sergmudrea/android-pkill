#!/system/bin/sh
# Earliest stage Magisk offers: before zygote and before most of Android starts.
# Must not block, so the watcher is started in the background.
MODDIR=${0%/*}
[ -f /data/adb/pkill/disable ] && exit 0
mkdir -p /data/adb/pkill
if [ ! -f /data/adb/pkill/pkilld.pid ] || ! kill -0 "$(cat /data/adb/pkill/pkilld.pid 2>/dev/null)" 2>/dev/null; then
  nohup sh "$MODDIR/pkilld.sh" post-fs-data >/dev/null 2>&1 &
fi

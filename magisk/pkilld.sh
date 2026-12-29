#!/system/bin/sh
# android-pkill early boot watcher. Pure shell builtins in the hot loop: no fork per process
# except reading the command line of a NEW process. RAM: one sh (~1 MB) + one logcat after boot.
D=/data/adb/pkill
LOG=$D/boot.log
mkdir -p $D
echo $$ > $D/pkilld.pid
[ -f $LOG ] && mv -f $LOG $D/boot.prev.log
MAXLOG=524288

log() {
  echo "$(date '+%m-%d %H:%M:%S') $*" >> $LOG
}

# Never killed even if listed: killing these makes the phone unbootable.
PROTECT=" init ueventd logd servicemanager hwservicemanager vndservicemanager vold zygote zygote64 \
system_server surfaceflinger lmkd magiskd magisk ksud apd adbd installd netd keystore2 keystore \
gatekeeperd tombstoned statsd android.hardware.boot@1.0-service sh su "

up=$(cut -d' ' -f1 /proc/uptime 2>/dev/null)
log "START stage=$1 uptime=${up}s android=$(getprop ro.build.version.release) sdk=$(getprop ro.build.version.sdk)"

LAST=0
scan() {
  DL=""
  [ -f $D/deny.list ] && DL=$(cat $D/deny.list)
  NEWMAX=$LAST
  for d in /proc/[0-9]*; do
    p=${d#/proc/}
    [ "$p" -le "$LAST" ] 2>/dev/null && continue
    [ "$p" -gt "$NEWMAX" ] && NEWMAX=$p
    [ -r "$d/status" ] || continue
    n=; pp=; u=
    while read -r k v; do
      case "$k" in
        Name:) n=$v ;;
        PPid:) pp=$v ;;
        Uid:) u=${v%%[!0-9]*}; break ;;
      esac
    done < "$d/status" 2>/dev/null
    [ -z "$n" ] && continue
    c=$(tr '\0' ' ' < "$d/cmdline" 2>/dev/null)
    log "NEW pid=$p ppid=$pp uid=$u name=$n cmd=$c"
    if [ -n "$DL" ]; then
      b=${c%% *}; b=${b##*/}; pk=${b%%:*}
      case "$PROTECT" in *" $n "*|*" $b "*) continue ;; esac
      for x in $DL; do
        if [ "$x" = "$n" ] || [ "$x" = "$b" ] || [ "$x" = "$pk" ]; then
          kill -9 "$p" 2>/dev/null && log "KILL pid=$p name=$b rule=$x"
          break
        fi
      done
    fi
  done
  # PID wrap-around: start over from the bottom.
  [ "$NEWMAX" -lt "$LAST" ] && NEWMAX=0
  LAST=$NEWMAX
}

# Phase 1: until Android reports boot completed, scan every second.
i=0
while [ "$(getprop sys.boot_completed)" != "1" ] && [ $i -lt 600 ]; do
  [ -f $D/disable ] && exit 0
  scan
  sleep 1
  i=$((i+1))
done
log "BOOT_COMPLETED after ${i}s of watching"

# Phase 2: passive recording of system events with built-in rotation (2 x 256 KB).
logcat -b events -v epoch -f $D/events.log -r 256 -n 2 \
  -s am_proc_start am_proc_died am_kill am_crash am_anr screen_toggled am_on_resume_called wm_on_resume_called \
  >/dev/null 2>&1 &

# Phase 3: keep enforcing deny.list cheaply (new PIDs only) every 5 s.
while true; do
  [ -f $D/disable ] && break
  scan
  if [ "$(stat -c %s $LOG 2>/dev/null || echo 0)" -gt $MAXLOG ]; then
    mv -f $LOG $D/boot.prev.log
    log "log rotated"
  fi
  sleep 5
done

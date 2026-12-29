# Quick scan: process table with memory, command lines, ActivityManager state, recent starts.
echo "@@PS"
ps -A -o PID,PPID,UID,S,RSS,COMM 2>/dev/null
echo "@@ARGS"
ps -A -o PID,ARGS 2>/dev/null
echo "@@LRU"
dumpsys activity lru 2>/dev/null
echo "@@EV"
L=$(logcat -b events -d -v epoch -s am_proc_start 2>/dev/null)
[ -z "$L" ] && L=$(logcat -b events -d -v time -s am_proc_start 2>/dev/null)
echo "$L" | tail -n 2000
echo "@@END"

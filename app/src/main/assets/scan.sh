# Quick scan: process table, command lines, ActivityManager state, recent process starts.
echo "@@PS"
ps -A -o PID,PPID,UID,S,COMM 2>/dev/null
echo "@@ARGS"
ps -A -o PID,ARGS 2>/dev/null
echo "@@LRU"
dumpsys activity lru 2>/dev/null
echo "@@EV"
logcat -b events -d -v epoch -s am_proc_start 2>/dev/null | tail -n 3000
echo "@@END"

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
echo "@@CPU"
# pid and utime+stime (clock ticks) of every process; fields counted after the ") " that ends the name
awk '{s=$0; i=index(s,") "); if (i>0) { n=split(substr(s,i+2),a," "); print $1, a[12]+a[13] } }' /proc/[0-9]*/stat 2>/dev/null
echo "@@UP"
cat /proc/uptime 2>/dev/null
echo "@@END"

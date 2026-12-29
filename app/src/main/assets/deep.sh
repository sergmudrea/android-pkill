# Deep scan. MAX is prepended by the app (highest PID to probe).
# Three independent views of the process table are compared:
#   ps (already collected), readdir of /proc (glob below), and brute-force PID probing.
# A process that a rootkit hides from readdir is still reachable as /proc/<pid>.
echo "@@LS"
for d in /proc/[0-9]*; do echo "${d#/proc/}"; done
echo "@@EXE"
for d in /proc/[0-9]*; do
  l=$(readlink "$d/exe" 2>/dev/null) && echo "${d#/proc/} $l"
done
echo "@@BRUTE"
p=1
while [ "$p" -le "$MAX" ]; do
  if [ -d "/proc/$p" ]; then
    # Threads also exist as /proc/<tid>; keep only thread-group leaders.
    while read -r k v rest; do
      if [ "$k" = "Tgid:" ]; then
        [ "$v" = "$p" ] && echo "$p"
        break
      fi
    done < "/proc/$p/status"
  fi
  p=$((p+1))
done
echo "@@END"

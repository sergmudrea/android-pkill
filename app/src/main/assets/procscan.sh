# Fallback for Android 6-7 (toolbox ps without -A/-o): same columns, read straight from /proc
# using shell builtins only (no fork per process except cmdline).
echo "@@PS"
for d in /proc/[0-9]*; do
  n=; pp=0; u=-1; s=?; r=0
  while read -r k v; do
    case "$k" in
      Name:) n=$v ;;
      State:) s=${v%% *} ;;
      PPid:) pp=$v ;;
      Uid:) u=${v%%[!0-9]*} ;;
      VmRSS:) r=${v%% *} ;;
    esac
  done < "$d/status" 2>/dev/null
  [ -n "$n" ] && echo "${d#/proc/} $pp $u $s $r $n"
done
echo "@@ARGS"
for d in /proc/[0-9]*; do
  echo "${d#/proc/} $(tr '\0' ' ' < "$d/cmdline" 2>/dev/null)"
done
echo "@@END"

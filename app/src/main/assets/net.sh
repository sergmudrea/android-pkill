# Sockets of every process. FD=1 (root) also maps socket inodes to PIDs.
for f in tcp tcp6 udp udp6; do
  echo "@@N$f"
  cat /proc/net/$f 2>/dev/null
done
if [ "$FD" = "1" ]; then
  echo "@@FD"
  ls -l /proc/[0-9]*/fd/ 2>/dev/null | grep -E '^/proc/|socket:'
fi
echo "@@Q"
cat /proc/net/xt_qtaguid/stats 2>/dev/null
echo "@@END"

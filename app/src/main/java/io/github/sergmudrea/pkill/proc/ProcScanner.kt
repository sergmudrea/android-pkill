package io.github.sergmudrea.pkill.proc

import io.github.sergmudrea.pkill.tr
import android.content.Context
import io.github.sergmudrea.pkill.Graph
import io.github.sergmudrea.pkill.shell.BackendType
import io.github.sergmudrea.pkill.shell.ShellManager
import io.github.sergmudrea.pkill.shell.ShellResult

data class ScanResult(
    val procs: List<ProcInfo>,
    val events: Map<Int, StartEvent>,
    val hiddenCount: Int = 0,
    val deep: Boolean = false,
    val error: String? = null,
    val net: NetSnapshot? = null,
)

class ProcScanner(private val ctx: Context) {

    private val scripts = HashMap<String, String>()
    private fun asset(name: String) = scripts.getOrPut(name) {
        ctx.assets.open(name).bufferedReader().use { it.readText() }
    }

    @Volatile private var lastTicks: Map<Int, Long> = emptyMap()
    @Volatile private var lastUptime = 0.0

    suspend fun scan(deep: Boolean): ScanResult {
        val r = ShellManager.exec(asset("scan.sh"), 60_000)
        if (r.out.isBlank()) return ScanResult(emptyList(), emptyMap(), error = r.err.trim().ifBlank { tr("scan.001") })

        val s = ProcParser.sections(r.out)
        var rows = ProcParser.parsePs(s["PS"].orEmpty()).toMutableList()
        val args = ProcParser.parseArgs(s["ARGS"].orEmpty()).toMutableMap()
        // Android 6-7: toolbox ps has no -A/-o, read /proc directly instead.
        if (rows.size < 5) {
            val f = ProcParser.sections(ShellManager.exec(asset("procscan.sh"), 90_000).out)
            rows = ProcParser.parsePs(f["PS"].orEmpty()).toMutableList()
            args.clear()
            args.putAll(ProcParser.parseArgs(f["ARGS"].orEmpty()))
        }
        val lru = ProcParser.parseLru(s["LRU"].orEmpty())
        val events = s["EV"].orEmpty().mapNotNull(EventParser::parse).associateBy { it.pid }
        if (rows.isEmpty()) return ScanResult(emptyList(), events, error = tr("scan.002", r.err.trim()))

        val exe = HashMap<Int, String>()
        val hidden = HashSet<Int>()
        if (deep) {
            val maxPid = rows.maxOf { it.pid } + 2000
            val d = ProcParser.sections(ShellManager.exec("MAX=$maxPid\n" + asset("deep.sh"), 180_000).out)
            exe.putAll(ProcParser.parseExe(d["EXE"].orEmpty()))
            val readdir = ProcParser.parsePids(d["LS"].orEmpty())
            val brute = ProcParser.parsePids(d["BRUTE"].orEmpty())
            val psPids = rows.map { it.pid }.toSet()
            val candidates = ((readdir + brute) - psPids).take(400)
            if (candidates.isNotEmpty()) {
                // inspect() re-runs ps and drops processes that were simply born during the scan.
                for ((row, cmd, path) in inspect(candidates)) {
                    rows += row
                    args[row.pid] = cmd
                    if (path != null) exe[row.pid] = path
                    hidden += row.pid
                }
            }
        }
        val net = runCatching { scanNet(perPid = deep && ShellManager.type == BackendType.ROOT) }.getOrNull()
        // CPU load: compare process CPU time with the previous refresh.
        val ticks = ProcParser.parseCpu(s["CPU"].orEmpty())
        val up = ProcParser.parseUptime(s["UP"].orEmpty())
        val cpu = if (up != null && lastUptime > 0 && ticks.isNotEmpty())
            ProcParser.cpuPercent(lastTicks, ticks, up - lastUptime, Runtime.getRuntime().availableProcessors())
        else emptyMap()
        if (up != null && ticks.isNotEmpty()) { lastTicks = ticks; lastUptime = up }
        val procs = withConns(ProcParser.build(rows, args, lru, exe, hidden), net)
            .map { p -> cpu[p.pid]?.let { p.copy(cpuPct = it) } ?: p }
            .sortedWith(compareByDescending<ProcInfo> { it.suspicious }.thenBy { it.kind.ordinal }.thenBy { it.name })
        return ScanResult(procs, events, hidden.size, deep, net = net)
    }

    private fun withConns(procs: List<ProcInfo>, net: NetSnapshot?): List<ProcInfo> {
        if (net == null || net.conns.isEmpty()) return procs
        return if (net.perPid) {
            val byPid = net.conns.groupingBy { it.pid ?: -1 }.eachCount()
            procs.map { p -> byPid[p.pid]?.let { p.copy(conns = it) } ?: p }
        } else {
            val byUid = net.conns.groupingBy { it.uid }.eachCount()
            // without root only the uid is known: attribute app sockets to the app's main process
            procs.map { p ->
                if (p.isApp && !p.name.contains(':')) byUid[p.uid]?.let { p.copy(conns = it) } ?: p else p
            }
        }
    }

    suspend fun scanNet(perPid: Boolean): NetSnapshot {
        val out = ShellManager.exec((if (perPid) "FD=1\n" else "") + asset("net.sh"), 45_000).out
        val s = ProcParser.sections(out)
        val conns = ArrayList<Conn>()
        for (p in listOf("tcp", "tcp6", "udp", "udp6")) conns += NetParser.parseProcNet(s["N$p"].orEmpty(), p)
        val fd = if (perPid) NetParser.parseFdMap(s["FD"].orEmpty()) else emptyMap()
        val withPid = if (fd.isEmpty()) conns else conns.map { c -> fd[c.inode]?.let { c.copy(pid = it) } ?: c }
        return NetSnapshot(withPid, NetParser.parseQtaguid(s["Q"].orEmpty()), perPid = fd.isNotEmpty())
    }

    private data class Found(val row: ProcParser.PsRow, val cmd: String, val exe: String?)

    private suspend fun inspect(pids: List<Int>): List<Found> {
        val sb = StringBuilder("echo @@PS2\nps -A -o PID 2>/dev/null || ls /proc\n")
        for (p in pids) {
            sb.append("echo @@H$p\ncat /proc/$p/status 2>/dev/null\n")
            sb.append("echo @@C$p\ntr '\\0' ' ' < /proc/$p/cmdline 2>/dev/null; echo\n")
            sb.append("echo @@X$p\nreadlink /proc/$p/exe 2>/dev/null\n")
        }
        sb.append("echo @@END\n")
        val s = ProcParser.sections(ShellManager.exec(sb.toString(), 60_000).out)
        val visibleNow = ProcParser.parsePids(s["PS2"].orEmpty())
        return pids.filter { it !in visibleNow }.mapNotNull { p ->
            val row = ProcParser.parseStatus(p, s["H$p"].orEmpty()) ?: return@mapNotNull null
            val cmd = s["C$p"].orEmpty().joinToString(" ").trim()
            val path = s["X$p"].orEmpty().firstOrNull { it.isNotBlank() }?.trim()
            Found(row, cmd, path)
        }
    }

    suspend fun explain(
        p: ProcInfo,
        all: Map<Int, ProcInfo>,
        events: Map<Int, StartEvent>,
        net: NetSnapshot?,
    ): Explanation {
        val chain = ProcParser.chain(p.pid, all)
        val start = Graph.events.lastFor(p.pid)?.ev?.takeIf { it.tag == "am_proc_start" } ?: events[p.pid]
        val pkg = p.pkg?.takeIf { Names.safe(it) }

        val sb = StringBuilder()
        sb.append("echo @@ALIVE\n[ -d /proc/${p.pid} ] && { tr '\\0' ' ' < /proc/${p.pid}/cmdline 2>/dev/null; echo; echo PRESENT; }\n")
        sb.append("echo @@MEM\ngrep -E '^(Rss|Pss|Swap|SwapPss|Private_Dirty|Shared_Clean):' /proc/${p.pid}/smaps_rollup 2>/dev/null\n")
        if (p.isApp) sb.append("dumpsys meminfo ${p.pid} 2>/dev/null | grep -E 'TOTAL|Java Heap|Native Heap|Graphics' | head -n 6\n")
        sb.append("grep -E '^(VmRSS|VmSwap|VmPeak|Threads):' /proc/${p.pid}/status 2>/dev/null\n")
        if (pkg != null) {
            sb.append("echo @@SVC\ndumpsys activity services $pkg 2>/dev/null\n")
            sb.append("echo @@BC\ndumpsys activity broadcasts history 2>/dev/null | grep -E 'BroadcastRecord\\{|caller=|$pkg' | tail -n 800\n")
            if (net?.traffic.isNullOrEmpty()) {
                // Sum this uid's buckets on the phone instead of shipping megabytes of netstats text.
                sb.append(
                    "echo @@NS\ndumpsys netstats detail 2>/dev/null | awk -v U='uid=${p.uid} ' " +
                        "'/UID stats/{s=1;next} /UID tag stats|Dev stats|Xt stats/{s=0} " +
                        "s && /uid=/{c=(index(\$0,U)>0 && index(\$0,\"tag=0x0\")>0);next} " +
                        "s && c {for(i=1;i<=NF;i++){if(\$i~/^rb=/)rx+=substr(\$i,4);if(\$i~/^tb=/)tx+=substr(\$i,4)}} " +
                        "END{print \"NSUM \" rx+0 \" \" tx+0}'\n",
                )
            }
        }
        sb.append("echo @@END\n")
        val s = ProcParser.sections(ShellManager.exec(sb.toString(), 45_000).out)

        val snap = net ?: runCatching { scanNet(ShellManager.type == BackendType.ROOT) }.getOrNull()
        val conns = snap?.conns.orEmpty().filter { c ->
            if (snap?.perPid == true) c.pid == p.pid else c.uid == p.uid
        }.sortedWith(compareByDescending<Conn> { it.isRemote && !it.isLoopback }.thenBy { it.state })
        val traffic = snap?.traffic?.get(p.uid) ?: s["NS"].orEmpty().firstOrNull { it.startsWith("NSUM ") }?.let { l ->
            val f = l.split(' ')
            Traffic(f.getOrNull(1)?.toLongOrNull() ?: 0, f.getOrNull(2)?.toLongOrNull() ?: 0)
        }?.takeIf { it.rxBytes + it.txBytes > 0 }

        return Explanation(
            chain = chain,
            start = start,
            boundBy = ProcParser.boundClients(s["SVC"].orEmpty(), p.pid),
            broadcasts = if (pkg != null) ProcParser.broadcastsFor(s["BC"].orEmpty(), pkg) else emptyList(),
            note = when {
                !p.isApp -> tr("scan.003")
                start == null -> tr("scan.004")
                else -> null
            },
            memory = s["MEM"].orEmpty().map { it.trim().replace(Regex("\\s+"), " ") }.filter { it.isNotBlank() }.distinct(),
            conns = conns,
            traffic = traffic,
            alive = isSame(p, s["ALIVE"]),
        )
    }

    /**
     * The row is from the last refresh: the process may have exited since, and its PID may already
     * belong to a new process. Only a clear "gone" or a different command line counts as not alive.
     */
    private fun isSame(p: ProcInfo, lines: List<String>?): Boolean {
        if (lines == null) return true // the check itself did not run
        if (lines.none { it.trim() == "PRESENT" }) return false
        if (p.kind == ProcKind.KERNEL) return true
        val cmd = lines.firstOrNull { it.isNotBlank() && it.trim() != "PRESENT" }?.trim() ?: return true
        val now = cmd.substringBefore(' ').substringAfterLast('/')
        val was = p.name.substringAfterLast('/')
        return now.startsWith(was.take(15)) || was.startsWith(now.take(15)) || cmd.startsWith(p.name)
    }

    /** True when [pid] still runs the same program as in the list ([name]). */
    suspend fun stillRunning(pid: Int, name: String, kernel: Boolean): Boolean {
        val r = ShellManager.exec("[ -d /proc/$pid ] && { tr '\\0' ' ' < /proc/$pid/cmdline 2>/dev/null; echo; echo PRESENT; }", 10_000)
        val fake = ProcInfo(pid, 0, 0, "", name, name, "", null, if (kernel) ProcKind.KERNEL else ProcKind.NATIVE, emptySet(), null)
        return isSame(fake, r.out.lines())
    }

    /** Packet capture with tcpdump (root, tcpdump must be on the device). */
    suspend fun capture(ips: List<String>, seconds: Int, toFile: Boolean): ShellResult {
        val hosts = ips.filter { Names.safeIp(it) }.distinct().take(16)
        val filter = if (hosts.isEmpty()) "" else "'(" + hosts.joinToString(" or ") { "host $it" } + ")'"
        val find = "T=\$(command -v tcpdump 2>/dev/null); [ -z \"\$T\" ] && for x in /system/bin/tcpdump /system/xbin/tcpdump " +
            "/data/adb/modules/*/system/bin/tcpdump /data/adb/modules/*/system/xbin/tcpdump /data/local/tmp/tcpdump; do " +
            "[ -x \"\$x\" ] && T=\$x && break; done; " +
            "[ -z \"\$T\" ] && { echo 'tcpdump not found on the device' >&2; exit 3; }\n"
        val sec = seconds.coerceIn(5, 300)
        val cmd = if (toFile) {
            val path = "/sdcard/Download/pkill_${System.currentTimeMillis() / 1000}.pcap"
            "timeout $sec \$T -n -i any -s 0 -w $path $filter >/dev/null 2>&1; ls -l $path"
        } else {
            "timeout $sec \$T -n -l -tt -i any -c 400 $filter 2>/dev/null"
        }
        return ShellManager.exec(find + cmd, (sec + 15) * 1000L)
    }
}

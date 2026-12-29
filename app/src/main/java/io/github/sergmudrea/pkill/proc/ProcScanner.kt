package io.github.sergmudrea.pkill.proc

import android.content.Context
import io.github.sergmudrea.pkill.Graph
import io.github.sergmudrea.pkill.shell.ShellManager

data class ScanResult(
    val procs: List<ProcInfo>,
    val events: Map<Int, StartEvent>,
    val hiddenCount: Int = 0,
    val deep: Boolean = false,
    val error: String? = null,
)

class ProcScanner(private val ctx: Context) {

    private fun asset(name: String) = ctx.assets.open(name).bufferedReader().use { it.readText() }

    suspend fun scan(deep: Boolean): ScanResult {
        val r = ShellManager.exec(asset("scan.sh"), 60_000)
        if (r.out.isBlank()) return ScanResult(emptyList(), emptyMap(), error = r.err.trim().ifBlank { "пустой вывод" })

        val s = ProcParser.sections(r.out)
        val rows = ProcParser.parsePs(s["PS"].orEmpty()).toMutableList()
        val args = ProcParser.parseArgs(s["ARGS"].orEmpty()).toMutableMap()
        val lru = ProcParser.parseLru(s["LRU"].orEmpty())
        val events = s["EV"].orEmpty().mapNotNull(EventParser::parse).associateBy { it.pid }
        if (rows.isEmpty()) return ScanResult(emptyList(), events, error = "ps не вернул процессов: ${r.err.trim()}")

        val exe = HashMap<Int, String>()
        val hidden = HashSet<Int>()
        if (deep) {
            val maxPid = (rows.maxOf { it.pid }) + 2000
            val d = ProcParser.sections(ShellManager.exec("MAX=$maxPid\n" + asset("deep.sh"), 180_000).out)
            exe.putAll(ProcParser.parseExe(d["EXE"].orEmpty()))
            val readdir = ProcParser.parsePids(d["LS"].orEmpty())
            val brute = ProcParser.parsePids(d["BRUTE"].orEmpty())
            val psPids = rows.map { it.pid }.toSet()
            val candidates = ((readdir + brute) - psPids).take(400)
            if (candidates.isNotEmpty()) {
                // inspect() re-runs ps and drops processes that were simply born during the scan.
                val found = inspect(candidates)
                for ((row, cmd, path) in found) {
                    rows += row
                    args[row.pid] = cmd
                    if (path != null) exe[row.pid] = path
                    hidden += row.pid
                }
            }
        }
        val procs = ProcParser.build(rows, args, lru, exe, hidden)
            .sortedWith(compareByDescending<ProcInfo> { it.suspicious }.thenBy { it.kind.ordinal }.thenBy { it.name })
        return ScanResult(procs, events, hidden.size, deep)
    }

    private data class Found(val row: ProcParser.PsRow, val cmd: String, val exe: String?)

    private suspend fun inspect(pids: List<Int>): List<Found> {
        val sb = StringBuilder("echo @@PS2\nps -A -o PID 2>/dev/null\n")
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

    suspend fun explain(p: ProcInfo, all: Map<Int, ProcInfo>, events: Map<Int, StartEvent>): Explanation {
        val chain = ProcParser.chain(p.pid, all)
        val start = Graph.events.lastFor(p.pid)?.ev ?: events[p.pid]
        val pkg = p.pkg
        if (pkg == null || !Names.safe(pkg)) {
            return Explanation(chain, start, emptyList(), emptyList(),
                note = if (p.isApp) null else "Нативный процесс: запускается init/демоном — смотри цепочку родителей.")
        }
        val r = ShellManager.exec(
            "echo @@SVC\ndumpsys activity services $pkg 2>/dev/null\n" +
                "echo @@BC\ndumpsys activity broadcasts history 2>/dev/null\necho @@END\n",
            30_000,
        )
        val s = ProcParser.sections(r.out)
        return Explanation(
            chain = chain,
            start = start,
            boundBy = ProcParser.boundClients(s["SVC"].orEmpty(), p.pid),
            broadcasts = ProcParser.broadcastsFor(s["BC"].orEmpty(), pkg),
            note = if (start == null) "Событие старта не найдено в логе (процесс старше буфера logcat)." else null,
        )
    }
}

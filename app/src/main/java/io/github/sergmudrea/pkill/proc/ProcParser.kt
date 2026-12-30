package io.github.sergmudrea.pkill.proc

/** Pure parsing of shell output. No Android dependencies, so it is unit-tested on the JVM. */
object ProcParser {

    data class PsRow(val pid: Int, val ppid: Int, val uid: Int, val state: String, val comm: String, val rssKb: Long = 0)

    private val WS = Regex("\\s+")

    /** Splits output into sections that start with a line "@@NAME" and end at the next marker. */
    fun sections(text: String): Map<String, List<String>> {
        val map = LinkedHashMap<String, MutableList<String>>()
        var cur: MutableList<String>? = null
        for (line in text.lineSequence()) {
            if (line.startsWith("@@")) {
                val key = line.removePrefix("@@").trim()
                cur = if (key == "END") null else mutableListOf<String>().also { map[key] = it }
            } else {
                cur?.add(line)
            }
        }
        return map
    }

    /**
     * `ps -A -o PID,PPID,UID,S,RSS,COMM` (or the /proc fallback with the same columns).
     * COMM is last because it may contain spaces. A 5-column form without RSS is accepted too.
     */
    /** "pid ticks" lines from scan.sh @@CPU. */
    fun parseCpu(lines: List<String>): Map<Int, Long> = lines.mapNotNull { l ->
        val p = l.trim().split(' ')
        val pid = p.getOrNull(0)?.toIntOrNull() ?: return@mapNotNull null
        val t = p.getOrNull(1)?.toLongOrNull() ?: return@mapNotNull null
        pid to t
    }.toMap()

    /** First number of /proc/uptime, seconds. */
    fun parseUptime(lines: List<String>): Double? = lines.firstOrNull()?.trim()?.substringBefore(' ')?.toDoubleOrNull()

    /**
     * CPU % per pid between two samples: ticks are 1/100 s; the result is the share of all cores,
     * like Windows Task Manager shows it.
     */
    fun cpuPercent(prev: Map<Int, Long>, now: Map<Int, Long>, dtSec: Double, cores: Int): Map<Int, Float> {
        if (dtSec <= 0.0 || cores <= 0) return emptyMap()
        val cap = dtSec * 100.0 * cores
        return now.mapNotNull { (pid, t) ->
            val p = prev[pid] ?: return@mapNotNull null
            val d = t - p
            if (d < 0) null else pid to (d * 100.0 / cap).toFloat().coerceIn(0f, 100f)
        }.toMap()
    }

    fun parsePs(lines: List<String>): List<PsRow> = lines.mapNotNull { l ->
        val t = l.trim().split(WS, limit = 6)
        if (t.size < 5) return@mapNotNull null
        val pid = t[0].toIntOrNull() ?: return@mapNotNull null
        val rss = if (t.size == 6) t[4].toLongOrNull() else null
        val comm = if (rss != null) t[5] else t.drop(4).joinToString(" ")
        PsRow(pid, t[1].toIntOrNull() ?: 0, t[2].toIntOrNull() ?: -1, t[3].take(1), comm.trim(), rss ?: 0)
    }

    /** `ps -A -o PID,ARGS` */
    fun parseArgs(lines: List<String>): Map<Int, String> {
        val m = HashMap<Int, String>()
        for (l in lines) {
            val t = l.trim().split(WS, limit = 2)
            val pid = t.getOrNull(0)?.toIntOrNull() ?: continue
            m[pid] = t.getOrNull(1)?.trim().orEmpty()
        }
        return m
    }

    /** "<pid> <exe path>" lines. */
    fun parseExe(lines: List<String>): Map<Int, String> {
        val m = HashMap<Int, String>()
        for (l in lines) {
            val t = l.trim().split(' ', limit = 2)
            val pid = t.getOrNull(0)?.toIntOrNull() ?: continue
            val path = t.getOrNull(1)?.trim().orEmpty()
            if (path.isNotEmpty()) m[pid] = path
        }
        return m
    }

    fun parsePids(lines: List<String>): Set<Int> = lines.mapNotNull { it.trim().toIntOrNull() }.toSet()

    private val LRU_PROC = Regex("""(\d+):([^\s/]+)/\S+""")

    /** `dumpsys activity lru` -> pid to state line ("fg TOP LCM ... act:activities"). */
    fun parseLru(lines: List<String>): Map<Int, String> {
        val m = HashMap<Int, String>()
        for (l in lines) {
            val s = l.trim()
            if (!s.startsWith("#")) continue
            val r = LRU_PROC.find(s) ?: continue
            val pid = r.groupValues[1].toIntOrNull() ?: continue
            m[pid] = s.substringAfter(':').trim()
        }
        return m
    }

    /** Parses /proc/<pid>/status into a PsRow. */
    fun parseStatus(pid: Int, lines: List<String>): PsRow? {
        var name: String? = null
        var ppid = 0
        var uid = -1
        var state = "?"
        var rss = 0L
        for (l in lines) {
            val k = l.substringBefore(':')
            val v = l.substringAfter(':', "").trim()
            when (k) {
                "Name" -> name = v
                "PPid" -> ppid = v.toIntOrNull() ?: 0
                "Uid" -> uid = v.split(WS).firstOrNull()?.toIntOrNull() ?: -1
                "State" -> state = v.take(1)
                "VmRSS" -> rss = v.split(WS).firstOrNull()?.toLongOrNull() ?: 0
            }
        }
        return name?.let { PsRow(pid, ppid, uid, state, it, rss) }
    }

    private val ZYGOTES = setOf("zygote", "zygote64", "usap32", "usap64", "webview_zygote")
    fun isZygote(name: String): Boolean = name in ZYGOTES || name.endsWith("_zygote")

    private val WRITABLE = listOf(
        "/data/local/tmp", "/sdcard", "/storage", "/data/data/", "/data/user/",
        "/data/media", "/mnt/", "/dev/", "/tmp",
    )

    fun build(
        rows: List<PsRow>,
        args: Map<Int, String>,
        lru: Map<Int, String>,
        exe: Map<Int, String>,
        hidden: Set<Int>,
    ): List<ProcInfo> {
        val byPid = rows.associateBy { it.pid }
        fun argv0(pid: Int) = args[pid].orEmpty().trim().substringBefore(' ')
        fun displayName(r: PsRow): String =
            argv0(r.pid).substringAfterLast('/').takeIf { it.isNotBlank() && !it.startsWith("[") } ?: r.comm

        return rows.map { r ->
            val a = args[r.pid].orEmpty().trim()
            val parent = byPid[r.ppid]
            val parentName = parent?.let { displayName(it) }
            val kind = when {
                r.pid == 2 || r.ppid == 2 || (r.pid != 1 && r.ppid == 0) -> ProcKind.KERNEL
                parentName != null && isZygote(parentName) ->
                    if (Names.appId(r.uid) >= 10_000) ProcKind.APP else ProcKind.SYSTEM_APP
                else -> ProcKind.NATIVE
            }
            val name = when (kind) {
                ProcKind.KERNEL -> r.comm
                ProcKind.APP, ProcKind.SYSTEM_APP -> argv0(r.pid).ifBlank { r.comm }
                ProcKind.NATIVE -> displayName(r)
            }

            val flags = mutableSetOf<Flag>()
            if (r.pid in hidden) flags += Flag.HIDDEN_FROM_LIST
            val e = exe[r.pid]
            if (e != null) {
                if (e.endsWith("(deleted)")) flags += Flag.EXE_DELETED
                if (e.contains("memfd:")) flags += Flag.FILELESS
                else if (WRITABLE.any { e.startsWith(it) }) flags += Flag.EXE_IN_WRITABLE
            }
            if (kind == ProcKind.NATIVE && a.isNotBlank() && !a.startsWith("[")) {
                val base = argv0(r.pid).substringAfterLast('/').take(15)
                val comm = r.comm.take(15)
                // zygote/app_process legitimately rename themselves ("main").
                val legit = isZygote(base) || base.startsWith("app_process") || comm == "main"
                if (!legit && base.isNotEmpty() && !base.startsWith(comm) && !comm.startsWith(base)) {
                    flags += Flag.NAME_MISMATCH
                }
            }
            if (r.ppid == 1 && Names.appId(r.uid) >= 10_000) flags += Flag.ORPHAN_APP
            if (r.uid == 0 && parent != null && Names.appId(parent.uid) >= 10_000) flags += Flag.ROOT_FROM_APP
            val st = lru[r.pid]
            if ((kind == ProcKind.APP || kind == ProcKind.SYSTEM_APP) && st?.contains("TOP") != true) {
                flags += Flag.BACKGROUND
            }

            ProcInfo(
                pid = r.pid, ppid = r.ppid, uid = r.uid, state = r.state, comm = r.comm,
                name = name, args = a, exe = e, kind = kind, flags = flags, amState = st, rssKb = r.rssKb,
            )
        }
    }

    fun chain(pid: Int, byPid: Map<Int, ProcInfo>): List<Pair<Int, String>> {
        val out = ArrayList<Pair<Int, String>>()
        var cur = byPid[pid]
        val seen = HashSet<Int>()
        while (cur != null && seen.add(cur.pid) && out.size < 24) {
            out += cur.pid to cur.name
            cur = byPid[cur.ppid]
        }
        return out.reversed()
    }

    private val PROC_RECORD = Regex("""ProcessRecord\{\w+ (\d+):([^/\s}]+)/""")

    /** Processes that bind to / hold services of the package (`dumpsys activity services <pkg>`). */
    fun boundClients(lines: List<String>, selfPid: Int): List<String> {
        val out = LinkedHashSet<String>()
        for (l in lines) {
            for (m in PROC_RECORD.findAll(l)) {
                val pid = m.groupValues[1].toIntOrNull() ?: continue
                if (pid == selfPid) continue
                out += "${m.groupValues[2]} (pid $pid)"
            }
        }
        return out.toList()
    }

    private val CALLER = Regex("""caller(?:Package)?=(\S+)""")

    /** Recent broadcasts that reached the package, best effort (`dumpsys activity broadcasts history`). */
    fun broadcastsFor(lines: List<String>, pkg: String): List<String> {
        val out = LinkedHashSet<String>()
        var action: String? = null
        var caller: String? = null
        var hit = false
        fun flush() {
            if (hit && action != null) out += "$action ← ${caller ?: "?"}"
        }
        for (l in lines) {
            val bi = l.indexOf("BroadcastRecord{")
            if (bi >= 0) {
                flush()
                hit = false
                caller = null
                action = l.substring(bi).substringBefore('}').split(' ').drop(2).joinToString(" ").trim()
                    .ifBlank { null }
                continue
            }
            if (caller == null) CALLER.find(l)?.let { caller = it.groupValues[1] }
            if (l.contains(pkg)) hit = true
        }
        flush()
        return out.toList().takeLast(8)
    }
}

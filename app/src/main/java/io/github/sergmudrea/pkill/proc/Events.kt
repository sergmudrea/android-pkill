package io.github.sergmudrea.pkill.proc

import io.github.sergmudrea.pkill.tr
import java.util.Calendar

/**
 * Parses lines of `logcat -b events` in both `-v epoch` (Android 7+) and `-v time` (Android 6) formats.
 * am_proc_start gets full structure; other tags are mapped to the same StartEvent shape with
 * `type` = tag so the journal can show every action on the phone.
 */
object EventParser {
    /** Tags followed by the monitor. Unknown tags on a given Android version simply never appear. */
    val TAGS = listOf(
        "am_proc_start", "am_proc_died", "am_kill", "am_crash", "am_anr",
        "am_on_resume_called", "wm_on_resume_called", "screen_toggled", "notification_enqueue",
        "am_low_memory", "boot_progress_enable_screen",
    )

    // 1735512345.123  1000  1500  1520 I am_proc_start: [0,5678,10123,com.foo,service,{com.foo/.Svc}]
    private val EPOCH = Regex("""^\s*(\d{9,})\.(\d+)\s+.*?\s([A-Za-z_][\w]*)\s*:\s*(.*)$""")
    // 12-30 01:02:03.456 I/am_proc_start( 1500): [0,5678,...]
    private val TIME = Regex("""^(\d\d)-(\d\d) (\d\d):(\d\d):(\d\d)\.(\d+)\s+\w/([\w]+)\s*\(\s*\d+\):\s*(.*)$""")
    private val PKG = Regex("""^[A-Za-z][\w]*(\.[\w]+)+(:[\w.]+)?$""")

    /** Only process starts. */
    fun parse(line: String): StartEvent? = parseAny(line)?.takeIf { it.tag == "am_proc_start" }

    fun parseAny(line: String): StartEvent? {
        var timeMs: Long
        val tag: String
        val payload: String
        val e = EPOCH.find(line)
        if (e != null) {
            timeMs = e.groupValues[1].toLong() * 1000 + e.groupValues[2].take(3).padEnd(3, '0').toLong()
            tag = e.groupValues[3]
            payload = e.groupValues[4]
        } else {
            val t = TIME.find(line) ?: return null
            val c = Calendar.getInstance()
            val nowYear = c.get(Calendar.YEAR)
            c.set(nowYear, t.groupValues[1].toInt() - 1, t.groupValues[2].toInt(),
                t.groupValues[3].toInt(), t.groupValues[4].toInt(), t.groupValues[5].toInt())
            c.set(Calendar.MILLISECOND, t.groupValues[6].take(3).padEnd(3, '0').toInt())
            timeMs = c.timeInMillis
            if (timeMs > System.currentTimeMillis() + 86_400_000L) {
                c.set(Calendar.YEAR, nowYear - 1)
                timeMs = c.timeInMillis
            }
            tag = t.groupValues[7]
            payload = t.groupValues[8]
        }
        val inner = payload.trim().removePrefix("[").removeSuffix("]")
        val parts = inner.split(',').map { it.trim() }
        fun int(i: Int) = parts.getOrNull(i)?.toIntOrNull()

        return when (tag) {
            "am_proc_start" -> {
                if (parts.size < 5) return null
                StartEvent(
                    timeMs, int(0) ?: 0, int(1) ?: return null, int(2) ?: return null,
                    parts[3], parts[4],
                    parts.drop(5).joinToString(",").trim().removePrefix("{").removeSuffix("}"),
                    tag,
                )
            }
            // [User,PID,Process,...]
            "am_proc_died", "am_kill", "am_crash", "am_anr" -> StartEvent(
                timeMs, int(0) ?: 0, int(1) ?: -1, -1, parts.getOrNull(2) ?: "?", tag,
                parts.drop(3).joinToString(", ").take(300), tag,
            )
            "am_on_resume_called", "wm_on_resume_called" -> {
                val comp = parts.firstOrNull { it.contains('/') } ?: parts.getOrNull(1) ?: inner
                StartEvent(timeMs, 0, -1, -1, comp.substringBefore('/'), tag, comp, tag)
            }
            "notification_enqueue" -> StartEvent(
                timeMs, 0, int(1) ?: -1, int(0) ?: -1, parts.getOrNull(2) ?: "?", tag,
                parts.drop(3).joinToString(", ").take(200), tag,
            )
            "screen_toggled" -> StartEvent(
                timeMs, 0, -1, -1, "screen", tag,
                when (inner.trim()) { "0" -> tr("events.001"); "1" -> tr("events.002"); "2" -> tr("events.003"); else -> inner },
                tag,
            )
            else -> StartEvent(
                timeMs, 0, -1, -1, parts.firstOrNull { PKG.matches(it) } ?: tag, tag, inner.take(300), tag,
            )
        }
    }

    /** Journal category of an event tag (the user can switch categories off). */
    fun category(tag: String): io.github.sergmudrea.pkill.rules.LogCat = when (tag) {
        "am_proc_start", "native", "u_fgs_start", "u_fgs_stop" -> io.github.sergmudrea.pkill.rules.LogCat.STARTS
        "am_proc_died", "am_kill", "am_crash", "am_anr", "am_low_memory" -> io.github.sergmudrea.pkill.rules.LogCat.DEATHS
        "net" -> io.github.sergmudrea.pkill.rules.LogCat.NET
        "dns" -> io.github.sergmudrea.pkill.rules.LogCat.DNS
        "sec_proc_start", "sec_adb", "sec_media" -> io.github.sergmudrea.pkill.rules.LogCat.SECURITY
        "bt" -> io.github.sergmudrea.pkill.rules.LogCat.AUDIO
        "xposed" -> io.github.sergmudrea.pkill.rules.LogCat.STARTS
        else -> io.github.sergmudrea.pkill.rules.LogCat.UI
    }

    fun ru(type: String): String = when (type) {
        "am_proc_start" -> tr("events.004")
        "am_proc_died" -> tr("events.005")
        "am_kill" -> tr("events.006")
        "am_crash" -> tr("events.007")
        "am_anr" -> tr("events.008")
        "am_on_resume_called", "wm_on_resume_called" -> tr("events.009")
        "screen_toggled" -> tr("events.010")
        "notification_enqueue" -> tr("events.011")
        "am_low_memory" -> tr("events.012")
        "boot_progress_enable_screen" -> tr("events.013")
        "net" -> tr("events.014")
        "dns" -> "DNS"
        "u_open" -> tr("events.015")
        "u_fgs_start" -> tr("events.016")
        "u_fgs_stop" -> tr("events.017")
        "u_screen_on" -> tr("events.002")
        "u_screen_off" -> tr("events.001")
        "u_lock" -> tr("events.018")
        "u_unlock" -> tr("events.019")
        "u_shutdown" -> tr("events.020")
        "u_boot" -> tr("events.021")
        "sec_proc_start" -> tr("events.022")
        "sec_adb" -> tr("events.023")
        "sec_media" -> tr("events.024")
        "bt" -> tr("events.025")
        "xposed" -> tr("xp.tag")
        "native" -> tr("events.026")
        else -> type
    }
}

/** Pure parsing of /proc/net/{tcp,udp}[6], socket inode → pid maps, and traffic counters. */
object NetParser {
    private val WS = Regex("\\s+")

    private val TCP_STATES = mapOf(
        "01" to "ESTABLISHED", "02" to "SYN_SENT", "03" to "SYN_RECV", "04" to "FIN_WAIT1",
        "05" to "FIN_WAIT2", "06" to "TIME_WAIT", "07" to "CLOSE", "08" to "CLOSE_WAIT",
        "09" to "LAST_ACK", "0A" to "LISTEN", "0B" to "CLOSING",
    )

    /** "0100007F:13AD" -> ("127.0.0.1", 5037); v6 = 32 hex chars of four little-endian words. */
    fun decodeAddr(s: String): Pair<String, Int>? {
        val hex = s.substringBefore(':')
        val port = s.substringAfter(':', "").toIntOrNull(16) ?: return null
        val bytes = when (hex.length) {
            8 -> ByteArray(4) { i -> hex.substring((3 - i) * 2, (3 - i) * 2 + 2).toInt(16).toByte() }
            32 -> ByteArray(16) { i ->
                val word = i / 4
                val b = 3 - i % 4
                val off = word * 8 + b * 2
                hex.substring(off, off + 2).toInt(16).toByte()
            }
            else -> return null
        }
        return ipString(bytes) to port
    }

    /** Formats without java.net (no DNS, works identically on JVM and Android). */
    fun ipString(b: ByteArray): String {
        fun u(i: Int) = b[i].toInt() and 0xff
        if (b.size == 4) return "${u(0)}.${u(1)}.${u(2)}.${u(3)}"
        val mapped = (0 until 10).all { b[it].toInt() == 0 } && u(10) == 0xff && u(11) == 0xff
        if (mapped) return "${u(12)}.${u(13)}.${u(14)}.${u(15)}"
        val groups = (0 until 8).map { (u(it * 2) shl 8) or u(it * 2 + 1) }
        // compress the longest run of zero groups
        var bestStart = -1
        var bestLen = 0
        var i = 0
        while (i < 8) {
            if (groups[i] == 0) {
                var j = i
                while (j < 8 && groups[j] == 0) j++
                if (j - i > bestLen && j - i >= 2) { bestStart = i; bestLen = j - i }
                i = j
            } else i++
        }
        if (bestStart < 0) return groups.joinToString(":") { Integer.toHexString(it) }
        val left = groups.subList(0, bestStart).joinToString(":") { Integer.toHexString(it) }
        val right = groups.subList(bestStart + bestLen, 8).joinToString(":") { Integer.toHexString(it) }
        return "$left::$right"
    }

    fun parseProcNet(lines: List<String>, proto: String): List<Conn> = lines.mapNotNull { l ->
        val f = l.trim().split(WS)
        if (f.size < 10 || !f[0].endsWith(":")) return@mapNotNull null
        val (lip, lport) = decodeAddr(f[1]) ?: return@mapNotNull null
        val (rip, rport) = decodeAddr(f[2]) ?: return@mapNotNull null
        val st = f[3].uppercase()
        val state = if (proto.startsWith("tcp")) TCP_STATES[st] ?: st
        else if (st == "01") "ESTABLISHED" else "UNCONN"
        Conn(
            proto = proto.uppercase(), localIp = lip, localPort = lport, remoteIp = rip, remotePort = rport,
            state = state, uid = f[7].toIntOrNull() ?: -1, inode = f[9].toLongOrNull() ?: 0,
        )
    }

    private val FD_HEADER = Regex("""^/proc/(\d+)/fd/?:""")
    private val SOCKET = Regex("""socket:\[(\d+)]""")

    /** Output of `ls -l /proc/[0-9]* /fd/` filtered to headers and sockets -> inode to pid. */
    fun parseFdMap(lines: List<String>): Map<Long, Int> {
        val m = HashMap<Long, Int>()
        var pid = -1
        for (l in lines) {
            val h = FD_HEADER.find(l)
            if (h != null) {
                pid = h.groupValues[1].toInt()
                continue
            }
            if (pid < 0) continue
            SOCKET.find(l)?.groupValues?.get(1)?.toLongOrNull()?.let { m.putIfAbsent(it, pid) }
        }
        return m
    }

    /** /proc/net/xt_qtaguid/stats (Android ≤ 9): idx iface acct_tag uid cnt_set rx_bytes rx_packets tx_bytes ... */
    fun parseQtaguid(lines: List<String>): Map<Int, Traffic> {
        val m = HashMap<Int, LongArray>()
        for (l in lines) {
            val f = l.trim().split(WS)
            if (f.size < 8 || f[2] != "0x0") continue
            val uid = f[3].toIntOrNull() ?: continue
            val a = m.getOrPut(uid) { LongArray(2) }
            a[0] += f[5].toLongOrNull() ?: 0
            a[1] += f[7].toLongOrNull() ?: 0
        }
        return m.mapValues { Traffic(it.value[0], it.value[1]) }
    }

    private val NS_UID = Regex("""\buid=(-?\d+)\s+set=\S+\s+tag=0x0\b""")
    private val NS_OTHER = Regex("""\buid=-?\d+\s+set=""")
    private val NS_BUCKET = Regex("""\brb=(\d+).*?\btb=(\d+)""")

    /** `dumpsys netstats detail` (Android 10+, eBPF) — totals for one uid from the "UID stats" section. */
    fun parseNetstats(lines: List<String>, uid: Int): Traffic? {
        var inUid = false
        var cur = false
        var rx = 0L
        var tx = 0L
        var found = false
        for (l in lines) {
            val t = l.trim()
            if (t.startsWith("UID stats")) { inUid = true; continue }
            if (t.startsWith("UID tag stats") || t.startsWith("Dev stats") || t.startsWith("Xt stats")) {
                inUid = false; cur = false; continue
            }
            if (!inUid) continue
            val h = NS_UID.find(t)
            if (h != null) { cur = h.groupValues[1].toInt() == uid; if (cur) found = true; continue }
            if (NS_OTHER.containsMatchIn(t)) { cur = false; continue }
            if (cur) NS_BUCKET.find(t)?.let {
                rx += it.groupValues[1].toLong(); tx += it.groupValues[2].toLong()
            }
        }
        return if (found) Traffic(rx, tx) else null
    }
}

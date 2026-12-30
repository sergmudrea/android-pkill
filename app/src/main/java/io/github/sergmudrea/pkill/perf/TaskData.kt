package io.github.sergmudrea.pkill.perf

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.TrafficStats
import android.os.BatteryManager
import android.os.Environment
import android.os.StatFs
import android.os.SystemClock
import io.github.sergmudrea.pkill.proc.ProcParser
import io.github.sergmudrea.pkill.shell.ShellManager
import java.io.File

/** One point of the "Performance" graphs. Null = not readable on this phone / with this access. */
data class PerfSample(
    val time: Long,
    val cpuPct: Float?,
    val coreMhz: List<Int?>,
    val memTotalKb: Long,
    val memAvailKb: Long,
    val swapTotalKb: Long,
    val swapFreeKb: Long,
    val cachedKb: Long,
    val rxBps: Long,
    val txBps: Long,
    val batteryPct: Int?,
    val batteryTempC: Float?,
    val batteryMa: Int?,
    val charging: Boolean,
    val storageTotal: Long,
    val storageFree: Long,
    val uptimeMs: Long,
)

/** Reads the same counters Windows Task Manager's Performance tab shows, as far as Android allows. */
class PerfSampler(private val ctx: Context) {
    private var lastCpu: LongArray? = null
    private var lastRx = -1L
    private var lastTx = -1L
    private var lastT = 0L

    private fun readLocal(path: String): String? = runCatching { File(path).readText() }.getOrNull()

    /**
     * Apps may not read /proc/stat since Android 8, so CPU load comes through the shell when there is
     * access (one tiny command per sample); per-core frequency and memory are usually readable directly.
     */
    suspend fun sample(): PerfSample {
        val now = System.currentTimeMillis()
        val cores = Runtime.getRuntime().availableProcessors()
        var stat = readLocal("/proc/stat")
        var freqs: List<Int?> = (0 until cores).map { i ->
            readLocal("/sys/devices/system/cpu/cpu$i/cpufreq/scaling_cur_freq")?.trim()?.toIntOrNull()?.div(1000)
        }
        if ((stat == null || freqs.all { it == null }) && ShellManager.backend.value != null) {
            val out = ShellManager.exec(
                "echo @@STAT; head -1 /proc/stat; echo @@F; for c in /sys/devices/system/cpu/cpu[0-9]*; do " +
                    "cat \$c/cpufreq/scaling_cur_freq 2>/dev/null || echo -; done; echo @@END",
                5_000,
                quiet = true,
            ).out
            val s = ProcParser.sections(out)
            if (stat == null) stat = s["STAT"]?.firstOrNull()
            if (freqs.all { it == null }) freqs = s["F"].orEmpty().map { it.trim().toIntOrNull()?.div(1000) }
        }
        val cpu = stat?.lineSequence()?.firstOrNull { it.startsWith("cpu ") }?.let { line ->
            val v = line.trim().split(Regex("\\s+")).drop(1).mapNotNull { it.toLongOrNull() }.toLongArray()
            val prev = lastCpu
            lastCpu = v
            if (prev == null || prev.size != v.size) null else {
                val idle = { a: LongArray -> a.getOrElse(3) { 0 } + a.getOrElse(4) { 0 } }
                val total = v.sum() - prev.sum()
                val idleD = idle(v) - idle(prev)
                if (total <= 0) null else ((total - idleD) * 100f / total).coerceIn(0f, 100f)
            }
        }

        val mem = parseMeminfo(readLocal("/proc/meminfo").orEmpty())
        val rx = TrafficStats.getTotalRxBytes()
        val tx = TrafficStats.getTotalTxBytes()
        val dt = (now - lastT).coerceAtLeast(1)
        val rxBps = if (lastRx >= 0 && rx >= lastRx) (rx - lastRx) * 1000 / dt else 0
        val txBps = if (lastTx >= 0 && tx >= lastTx) (tx - lastTx) * 1000 / dt else 0
        lastRx = rx; lastTx = tx; lastT = now

        val bat = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = bat?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = bat?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val temp = bat?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: Int.MIN_VALUE
        val status = bat?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val bm = ctx.getSystemService(BatteryManager::class.java)
        val ua = runCatching { bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) }.getOrNull()
            ?.takeIf { it != Int.MIN_VALUE && it != 0 }
        // Some phones report µA, some mA.
        val ma = ua?.let { if (kotlin.math.abs(it) > 20_000) it / 1000 else it }

        val fs = runCatching { StatFs(Environment.getDataDirectory().path) }.getOrNull()
        return PerfSample(
            time = now,
            cpuPct = cpu,
            coreMhz = freqs,
            memTotalKb = mem["MemTotal"] ?: 0,
            memAvailKb = mem["MemAvailable"] ?: mem["MemFree"] ?: 0,
            swapTotalKb = mem["SwapTotal"] ?: 0,
            swapFreeKb = mem["SwapFree"] ?: 0,
            cachedKb = mem["Cached"] ?: 0,
            rxBps = rxBps,
            txBps = txBps,
            batteryPct = if (level >= 0 && scale > 0) level * 100 / scale else null,
            batteryTempC = if (temp != Int.MIN_VALUE) temp / 10f else null,
            batteryMa = ma,
            charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL,
            storageTotal = fs?.totalBytes ?: 0,
            storageFree = fs?.availableBytes ?: 0,
            uptimeMs = SystemClock.elapsedRealtime(),
        )
    }

    companion object {
        fun parseMeminfo(text: String): Map<String, Long> = text.lineSequence().mapNotNull { l ->
            val k = l.substringBefore(':').trim()
            val v = l.substringAfter(':', "").trim().substringBefore(' ').toLongOrNull()
            if (k.isEmpty() || v == null) null else k to v
        }.toMap()
    }
}

/** An Android user or profile (owner, work profile, Secure Folder, guest …). */
data class UserInfoRow(val id: Int, val name: String, val running: Boolean)

/** A running service: an app's Service or a native service started by init. */
data class ServiceRow(
    val name: String,
    val pkg: String?,
    val pid: Int?,
    val process: String?,
    val foreground: Boolean,
    val started: Boolean,
    val native: Boolean,
    val state: String,
)

object TaskData {
    /** `pm list users`: "UserInfo{0:Owner:c13} running" */
    fun parseUsers(lines: List<String>): List<UserInfoRow> {
        val re = Regex("""UserInfo\{(\d+):([^:}]*):[^}]*\}(.*)""")
        return lines.mapNotNull { l ->
            val m = re.find(l) ?: return@mapNotNull null
            UserInfoRow(m.groupValues[1].toInt(), m.groupValues[2].ifBlank { "user ${m.groupValues[1]}" }, "running" in m.groupValues[3])
        }
    }

    suspend fun users(): List<UserInfoRow> {
        if (ShellManager.backend.value == null) return emptyList()
        return parseUsers(ShellManager.exec("pm list users 2>/dev/null", 10_000).out.lines())
    }

    private val SVC_RECORD = Regex("""\* ServiceRecord\{\w+ u(\d+) ([\w.]+)/([\w.$]+)\}""")
    private val SVC_APP = Regex("""app=ProcessRecord\{\w+ (\d+):([^/\s}]+)/""")
    private val INIT = Regex("""^\[init\.svc\.([^\]]+)\]: \[([^\]]*)\]""")

    /** `dumpsys activity services` (filtered) and `getprop` init.svc.* lines. */
    fun parseServices(app: List<String>, init: List<String>): List<ServiceRow> {
        val out = ArrayList<ServiceRow>()
        var cur: ServiceRow? = null
        fun flush() { cur?.let { out += it }; cur = null }
        for (l in app) {
            val r = SVC_RECORD.find(l)
            if (r != null) {
                flush()
                val pkg = r.groupValues[2]
                val cls = r.groupValues[3]
                val short = if (cls.startsWith(".")) cls else cls.removePrefix("$pkg.").let { if (it != cls) ".$it" else cls }
                cur = ServiceRow("$pkg/$short", pkg, null, null, foreground = false, started = false, native = false, state = "")
                continue
            }
            val c = cur ?: continue
            SVC_APP.find(l)?.let { cur = c.copy(pid = it.groupValues[1].toIntOrNull(), process = it.groupValues[2]) }
            if ("isForeground=true" in l) cur = cur!!.copy(foreground = true)
            if ("startRequested=true" in l) cur = cur!!.copy(started = true)
        }
        flush()
        val apps = out.distinctBy { it.name }.map { s ->
            s.copy(state = if (s.pid != null) "running" else "stopped")
        }
        val natives = init.mapNotNull { l ->
            val m = INIT.find(l.trim()) ?: return@mapNotNull null
            ServiceRow(m.groupValues[1], null, null, null, false, false, native = true, state = m.groupValues[2])
        }
        return apps + natives
    }

    suspend fun services(): List<ServiceRow> {
        val init: List<String>
        val app: List<String>
        if (ShellManager.backend.value != null) {
            val out = ShellManager.exec(
                "echo @@INIT; getprop | grep '^\\[init.svc\\.'; echo @@APP; " +
                    "dumpsys activity services 2>/dev/null | grep -E '\\* ServiceRecord\\{|app=ProcessRecord|isForeground=|startRequested='; echo @@END",
                30_000,
            ).out
            val s = ProcParser.sections(out)
            init = s["INIT"].orEmpty()
            app = s["APP"].orEmpty()
        } else {
            // getprop itself runs fine without any access; app services need adb/root.
            init = runCatching {
                ProcessBuilder("getprop").redirectErrorStream(true).start().inputStream.bufferedReader().readLines()
                    .filter { it.startsWith("[init.svc.") }
            }.getOrDefault(emptyList())
            app = emptyList()
        }
        return parseServices(app, init)
    }
}

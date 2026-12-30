package io.github.sergmudrea.pkill.monitor

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import io.github.sergmudrea.pkill.Graph
import io.github.sergmudrea.pkill.net.NoRoot
import io.github.sergmudrea.pkill.proc.EventParser
import io.github.sergmudrea.pkill.proc.NetParser
import io.github.sergmudrea.pkill.proc.ProcParser
import io.github.sergmudrea.pkill.proc.StartEvent
import io.github.sergmudrea.pkill.rules.Decider
import io.github.sergmudrea.pkill.rules.LoggedEvent
import io.github.sergmudrea.pkill.rules.Policy
import io.github.sergmudrea.pkill.shell.BackendType
import io.github.sergmudrea.pkill.shell.ShellManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Listens to the logcat events buffer (one long-lived `logcat` process, no polling) and:
 *  - logs every action of interest: process starts and deaths, kills by the system, crashes, ANRs,
 *    screens opened, screen on/off, notifications;
 *  - in active mode applies rules to process starts (am_proc_start);
 *  - optionally logs new network endpoints (polls /proc/net every 20 s);
 *  - in active mode with root enforces rules for native binaries by a cheap ps sweep.
 * Runs before the first unlock (Direct Boot) when started by LOCKED_BOOT_COMPLETED.
 */
class MonitorService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var jobs: List<Job> = emptyList()
    @Volatile private var logcat: Process? = null
    private var protectedPkgs: Set<String> = emptySet()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Graph.init(this)
        if (intent?.action == ACTION_STOP) {
            Graph.settings.update { it.copy(monitorEnabled = false) }
            stopSelf()
            return START_NOT_STICKY
        }
        val n = Notifications.monitor(this, "Запуск…")
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(Notifications.ID_MONITOR, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(Notifications.ID_MONITOR, n)
        }
        AudioWatch.start(this)
        if (jobs.none { it.isActive }) {
            protectedPkgs = runCatching { Protected.compute(this) }.getOrDefault(emptySet())
            jobs = listOf(
                scope.launch { followLoop() },
                scope.launch { sweepLoop() },
                scope.launch { netLoop() },
            )
        }
        return START_STICKY
    }

    override fun onDestroy() {
        AudioWatch.stop()
        runCatching { logcat?.destroy() }
        scope.cancel()
        super.onDestroy()
    }

    private suspend fun ensureBackend(): Boolean {
        if (ShellManager.backend.value == null) ShellManager.detect(Graph.settings.state.value.backendPref)
        return ShellManager.backend.value != null
    }

    private fun status(): String {
        val s = Graph.settings.state.value
        val mode = if (s.passive) "пассивно слушает" else "применяет правила"
        return "${ShellManager.type.label}, $mode. Правил: ${Graph.rules.rules.value.size}"
    }

    private suspend fun followLoop() {
        val startedAt = System.currentTimeMillis()
        val tags = EventParser.TAGS.joinToString(" ")
        var usageFrom = startedAt
        while (currentCoroutineContext().isActive) {
            if (!ensureBackend()) {
                // No root / Shizuku: fall back to Usage access (app opened, foreground services, screen).
                if (NoRoot.hasUsageAccess(this)) {
                    Notifications.updateMonitor(this, "Без root: история использования. Режим root/Shizuku включится сам, когда появится доступ")
                    val now = System.currentTimeMillis()
                    val evs = runCatching { NoRoot.events(this, usageFrom, now) }.getOrDefault(emptyList())
                    for (ev in evs) Graph.events.add(LoggedEvent(ev, null, "наблюдение", EventParser.ru(ev.tag)))
                    if (evs.isNotEmpty()) usageFrom = evs.maxOf { it.timeMs } + 1
                } else {
                    Notifications.updateMonitor(this, "Нет доступа: нужен root, Shizuku или «Доступ к истории использования»")
                }
                delay(15_000)
                continue
            }
            val b = ShellManager.backend.value ?: continue
            Notifications.updateMonitor(this, status())
            try {
                // -v epoch is Android 7+; Android 6 falls back to -v time.
                val p = b.start(
                    "logcat -b events -v epoch -T 1 -s $tags 2>/dev/null || exec logcat -b events -v time -T 1 -s $tags",
                )
                logcat = p
                p.inputStream.bufferedReader().useLines { lines ->
                    for (line in lines) {
                        if (!currentCoroutineContext().isActive) break
                        val ev = EventParser.parseAny(line) ?: continue
                        if (ev.timeMs < startedAt - 2000) continue
                        runCatching { handle(ev) }.onFailure { Log.w(TAG, "handle failed", it) }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "logcat stream failed", e)
            }
            delay(3000)
        }
    }

    private suspend fun handle(ev: StartEvent) {
        if (ev.tag != "am_proc_start") {
            Graph.events.add(LoggedEvent(ev, null, "наблюдение", EventParser.ru(ev.tag)))
            return
        }
        val s = Graph.settings.state.value
        val d = Decider.decide(
            ev.process, ev.uid, Graph.rules.rules.value, s.defaultPolicy, s.protectSystem,
            protectedPkgs, TempAllow.active(),
        )
        if (s.passive) {
            val would = if (d.policy == Policy.ALLOW) "" else " (в активном режиме: ${d.policy.ru})"
            Graph.events.add(LoggedEvent(ev, null, "наблюдение$would", d.reason))
            return
        }
        val action = when (d.policy) {
            Policy.ALLOW -> "разрешено"
            Policy.DENY -> if (Enforcer.deny(ev.pid, ev.process).ok) "убит" else "не удалось убить"
            Policy.ASK -> {
                Asker.ask(this, ev, s.askTimeoutSec, s.askFallback)
                "ждёт решения"
            }
        }
        if (d.policy == Policy.DENY) {
            Graph.rules.get(d.ruleKey ?: "")?.takeIf { it.harden }?.let { Enforcer.harden(it.key, true) }
        }
        Graph.events.add(LoggedEvent(ev, d.policy, action, d.reason))
    }

    /** Native binaries (no am_proc_start): enforce DENY/ASK rules by name every 10 s. Active mode + root. */
    private suspend fun sweepLoop() {
        val asked = HashSet<Int>()
        val ws = Regex("\\s+")
        while (currentCoroutineContext().isActive) {
            delay(Graph.settings.state.value.sweepSec * 1000L)
            val s = Graph.settings.state.value
            if (s.passive || ShellManager.type != BackendType.ROOT) continue
            val native = Graph.rules.rules.value.filterValues { it.policy != Policy.ALLOW && !it.key.contains('.') }
            if (native.isEmpty()) continue
            val out = ShellManager.exec("ps -A -o PID,UID,ARGS 2>/dev/null || ps", 15_000).out
            for (l in out.lineSequence()) {
                val t = l.trim().split(ws, limit = 3)
                val pid = t.getOrNull(0)?.toIntOrNull() ?: continue
                val uid = t.getOrNull(1)?.toIntOrNull() ?: -1
                val name = t.getOrNull(2)?.substringBefore(' ')?.substringAfterLast('/') ?: continue
                val rule = native[name] ?: continue
                val ev = StartEvent(System.currentTimeMillis(), 0, pid, uid, name, "native", "обнаружен обходом ps", "native")
                when (rule.policy) {
                    Policy.DENY -> {
                        val ok = Enforcer.signal(pid, Sig.KILL).ok
                        Graph.events.add(LoggedEvent(ev, Policy.DENY, if (ok) "убит" else "не удалось убить", "правило процесса"))
                    }
                    Policy.ASK -> if (asked.add(pid)) {
                        Asker.ask(this, ev, s.askTimeoutSec, s.askFallback)
                        Graph.events.add(LoggedEvent(ev, Policy.ASK, "ждёт решения", "правило процесса"))
                    }
                    Policy.ALLOW -> Unit
                }
            }
            if (asked.size > 3000) asked.clear()
        }
    }

    /** Logs each new (uid, remote endpoint) once. Off by default to save battery. */
    private suspend fun netLoop() {
        val seen = HashSet<String>()
        var first = true
        while (currentCoroutineContext().isActive) {
            delay(if (first) 5_000 else Graph.settings.state.value.netLogSec * 1000L)
            if (!Graph.settings.state.value.netLog || ShellManager.backend.value == null) continue
            val out = ShellManager.exec(
                "for f in tcp tcp6 udp udp6; do echo \"@@N\$f\"; cat /proc/net/\$f 2>/dev/null; done; echo @@END",
                15_000,
            ).out
            val sec = ProcParser.sections(out)
            val pm = packageManager
            for (p in listOf("tcp", "tcp6", "udp", "udp6")) {
                for (c in NetParser.parseProcNet(sec["N$p"].orEmpty(), p)) {
                    if (!c.isRemote || c.isLoopback) continue
                    val key = "${c.uid}|${c.proto}|${c.remoteIp}|${c.remotePort}"
                    if (!seen.add(key) || first) continue
                    val who = runCatching { pm.getNameForUid(c.uid) }.getOrNull() ?: "uid ${c.uid}"
                    Graph.events.add(
                        LoggedEvent(
                            StartEvent(System.currentTimeMillis(), 0, -1, c.uid, who, "net", "${c.proto} → ${c.remote} ${c.state}", "net"),
                            null, "наблюдение", "новое сетевое соединение",
                        ),
                    )
                }
            }
            first = false
            if (seen.size > 4000) seen.clear()
        }
    }

    companion object {
        const val ACTION_STOP = "io.github.sergmudrea.pkill.STOP"
        private const val TAG = "pkill-monitor"
    }
}

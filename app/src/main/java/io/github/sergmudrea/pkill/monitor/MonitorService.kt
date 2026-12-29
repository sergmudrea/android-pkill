package io.github.sergmudrea.pkill.monitor

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import io.github.sergmudrea.pkill.Graph
import io.github.sergmudrea.pkill.proc.EventParser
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
 * Follows ActivityManager's `am_proc_start` events (logcat events buffer) — every app
 * process start, with the reason (activity / service / broadcast / provider) and the
 * component that triggered it — and applies the rules. Native processes do not produce
 * these events, so a periodic sweep enforces rules for them (root only).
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
        if (jobs.none { it.isActive }) {
            protectedPkgs = Protected.compute(this)
            jobs = listOf(scope.launch { followLoop() }, scope.launch { sweepLoop() })
        }
        return START_STICKY
    }

    override fun onDestroy() {
        runCatching { logcat?.destroy() }
        scope.cancel()
        super.onDestroy()
    }

    private suspend fun ensureBackend(): Boolean {
        if (ShellManager.backend.value == null) ShellManager.detect(Graph.settings.state.value.backendPref)
        return ShellManager.backend.value != null
    }

    private suspend fun followLoop() {
        val startedAt = System.currentTimeMillis()
        while (currentCoroutineContext().isActive) {
            if (!ensureBackend()) {
                Notifications.updateMonitor(this, "Нет root/Shizuku — жду доступа")
                delay(15_000)
                continue
            }
            val b = ShellManager.backend.value ?: continue
            Notifications.updateMonitor(this, "Через ${b.type.label}. Правил: ${Graph.rules.rules.value.size}")
            try {
                val p = b.start("exec logcat -b events -v epoch -T 1 -s am_proc_start")
                logcat = p
                p.inputStream.bufferedReader().useLines { lines ->
                    for (line in lines) {
                        if (!currentCoroutineContext().isActive) break
                        val ev = EventParser.parse(line) ?: continue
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
        val s = Graph.settings.state.value
        val d = Decider.decide(
            ev.process, ev.uid, Graph.rules.rules.value, s.defaultPolicy, s.protectSystem,
            protectedPkgs, TempAllow.active(),
        )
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

    /** Native binaries (no am_proc_start): enforce DENY/ASK rules by name every 10 s. */
    private suspend fun sweepLoop() {
        val asked = HashSet<Int>()
        while (currentCoroutineContext().isActive) {
            delay(10_000)
            if (ShellManager.type != BackendType.ROOT) continue
            val native = Graph.rules.rules.value.filterValues { it.policy != Policy.ALLOW && !it.key.contains('.') }
            if (native.isEmpty()) continue
            val out = ShellManager.exec("ps -A -o PID,UID,ARGS", 15_000).out
            val s = Graph.settings.state.value
            for (l in out.lineSequence()) {
                val t = l.trim().split(Regex("\\s+"), limit = 3)
                val pid = t.getOrNull(0)?.toIntOrNull() ?: continue
                val uid = t.getOrNull(1)?.toIntOrNull() ?: -1
                val name = t.getOrNull(2)?.substringBefore(' ')?.substringAfterLast('/') ?: continue
                val rule = native[name] ?: continue
                val ev = StartEvent(System.currentTimeMillis(), 0, pid, uid, name, "native", "обнаружен обходом ps")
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
            if (asked.size > 5000) asked.clear()
        }
    }

    companion object {
        const val ACTION_STOP = "io.github.sergmudrea.pkill.STOP"
        private const val TAG = "pkill-monitor"
    }
}

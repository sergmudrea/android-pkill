package io.github.sergmudrea.pkill.monitor

import io.github.sergmudrea.pkill.tr
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import io.github.sergmudrea.pkill.Graph
import io.github.sergmudrea.pkill.proc.StartEvent
import io.github.sergmudrea.pkill.rules.LoggedEvent
import io.github.sergmudrea.pkill.rules.Policy
import io.github.sergmudrea.pkill.rules.Rule
import io.github.sergmudrea.pkill.shell.BackendType
import io.github.sergmudrea.pkill.shell.ShellManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

enum class Choice { ALLOW_ONCE, ALWAYS_ALLOW, DENY_ONCE, ALWAYS_DENY }

/**
 * ASK policy. With root the new process is frozen with SIGSTOP the moment its start is
 * logged, so it cannot do anything until the user decides; "allow" sends SIGCONT.
 * With Shizuku (adb uid) signals to other apps are not permitted, so the app is
 * force-stopped and "allow" lets its next start through for 5 minutes.
 */
object Asker {
    private data class Pending(val ev: StartEvent, val paused: Boolean)

    private val pending = ConcurrentHashMap<Int, Pending>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    suspend fun ask(ctx: Context, ev: StartEvent, timeoutSec: Int, fallback: Policy) {
        if (pending.containsKey(ev.pid)) return
        val paused = ShellManager.type == BackendType.ROOT &&
            Enforcer.signal(ev.pid, Sig.STOP).ok
        if (!paused) Enforcer.forceStop(ev.pkg)
        pending[ev.pid] = Pending(ev, paused)
        Notifications.ask(ctx, ev, paused, timeoutSec)
        scope.launch {
            delay(timeoutSec * 1000L)
            if (pending.containsKey(ev.pid)) {
                resolve(ctx, ev.pid, if (fallback == Policy.ALLOW) Choice.ALLOW_ONCE else Choice.DENY_ONCE, timedOut = true)
            }
        }
    }

    suspend fun resolve(ctx: Context, pid: Int, choice: Choice, timedOut: Boolean = false) {
        val p = pending.remove(pid) ?: return
        Notifications.cancelAsk(ctx, pid)
        val key = p.ev.pkg
        when (choice) {
            Choice.ALWAYS_ALLOW -> Graph.rules.put(Rule(key, Policy.ALLOW))
            Choice.ALWAYS_DENY -> Graph.rules.put(Rule(key, Policy.DENY, Graph.rules.get(key)?.harden ?: false))
            else -> Unit
        }
        val allow = choice == Choice.ALLOW_ONCE || choice == Choice.ALWAYS_ALLOW
        val action = if (allow) {
            if (p.paused) Enforcer.signal(pid, Sig.CONT) else TempAllow.add(key)
            if (p.paused) tr("asker.001") else tr("asker.002")
        } else {
            Enforcer.deny(pid, p.ev.process)
            tr("asker.003")
        }
        Graph.events.add(
            LoggedEvent(
                p.ev,
                if (allow) Policy.ALLOW else Policy.DENY,
                action,
                if (timedOut) tr("asker.004") else tr("asker.005", choice.name),
            ),
        )
    }
}

class DecisionReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        Graph.init(ctx)
        val pid = intent.getIntExtra(EXTRA_PID, -1)
        val choice = intent.getStringExtra(EXTRA_CHOICE)?.let { runCatching { Choice.valueOf(it) }.getOrNull() } ?: return
        val pr = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                if (ShellManager.backend.value == null) ShellManager.detect(Graph.settings.state.value.backendPref)
                Asker.resolve(ctx.applicationContext, pid, choice)
            } finally {
                pr.finish()
            }
        }
    }

    companion object {
        const val EXTRA_PID = "pid"
        const val EXTRA_CHOICE = "choice"
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        // LOCKED_BOOT_COMPLETED (API 24+) arrives before the first unlock; BOOT_COMPLETED after it.
        // QUICKBOOT_POWERON covers some vendor fast-boot ROMs.
        if (intent.action !in setOf(
                Intent.ACTION_BOOT_COMPLETED, "android.intent.action.LOCKED_BOOT_COMPLETED",
                "android.intent.action.QUICKBOOT_POWERON", Intent.ACTION_MY_PACKAGE_REPLACED,
            )
        ) return
        Graph.init(ctx)
        if (Graph.settings.state.value.monitorEnabled) {
            ContextCompat.startForegroundService(ctx, Intent(ctx, MonitorService::class.java))
        }
        // The DNS VPN needs credential storage and a granted VPN consent: only after unlock.
        if (intent.action != "android.intent.action.LOCKED_BOOT_COMPLETED" &&
            Graph.settings.state.value.dnsVpn && android.net.VpnService.prepare(ctx) == null
        ) {
            runCatching { ctx.startService(Intent(ctx, io.github.sergmudrea.pkill.net.DnsVpnService::class.java)) }
        }
        // Blocked internet stays blocked after a reboot.
        if (intent.action != "android.intent.action.LOCKED_BOOT_COMPLETED" &&
            !Graph.settings.state.value.dnsVpn && Graph.settings.state.value.netBlocked.isNotEmpty() &&
            android.net.VpnService.prepare(ctx) == null
        ) {
            io.github.sergmudrea.pkill.net.FirewallVpnService.apply(ctx)
        }
    }
}

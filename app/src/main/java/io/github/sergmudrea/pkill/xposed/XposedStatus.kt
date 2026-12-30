package io.github.sergmudrea.pkill.xposed

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.github.sergmudrea.pkill.Graph
import io.github.sergmudrea.pkill.proc.StartEvent
import io.github.sergmudrea.pkill.rules.LoggedEvent
import io.github.sergmudrea.pkill.rules.Policy
import io.github.sergmudrea.pkill.tr

/** Whether the LSPosed module is active in this app. The module replaces [moduleVersion]. */
object XposedStatus {
    @JvmStatic
    fun moduleVersion(): Int = 0

    val active: Boolean get() = moduleVersion() > 0

    /**
     * Writes the deny list and switches where the module (inside system_server) can read them.
     * World-readable prefs only work while LSPosed is active; otherwise this quietly does nothing.
     */
    fun sync(ctx: Context) {
        if (!active) return
        runCatching {
            val s = Graph.settings.state.value
            val deny = Graph.rules.rules.value.values.filter { it.policy == Policy.DENY }.map { it.key }.toSet()
            @Suppress("DEPRECATION", "WorldReadableFiles")
            ctx.applicationContext.getSharedPreferences(HookEntry.PREFS, Context.MODE_WORLD_READABLE).edit()
                .putBoolean("enabled", s.xposedBlock)
                .putBoolean("blockOpen", s.xposedBlockOpen)
                .putStringSet("deny", deny)
                .apply()
        }
    }
}

/** A start the module blocked: put it in the journal. Only the system may send it (see the manifest). */
class XposedBlockedReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != HookEntry.ACTION_BLOCKED) return
        Graph.init(ctx)
        val pkg = intent.getStringExtra("pkg") ?: return
        val process = intent.getStringExtra("process") ?: pkg
        val type = intent.getStringExtra("type").orEmpty()
        val ev = StartEvent(intent.getLongExtra("time", System.currentTimeMillis()), 0, -1, -1, process, type, pkg, "xposed")
        runCatching { Graph.events.add(LoggedEvent(ev, Policy.DENY, tr("xp.blocked_action"), tr("xp.blocked_reason", type.ifBlank { "?" }))) }
    }
}

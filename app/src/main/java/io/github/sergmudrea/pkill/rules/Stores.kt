package io.github.sergmudrea.pkill.rules

import android.content.Context
import io.github.sergmudrea.pkill.proc.StartEvent
import io.github.sergmudrea.pkill.shell.BackendPref
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class RuleStore(private val file: File) {
    private val _rules = MutableStateFlow(load())
    val rules: StateFlow<Map<String, Rule>> = _rules.asStateFlow()

    fun get(key: String): Rule? = _rules.value[key]

    @Synchronized
    fun put(rule: Rule) {
        _rules.update { it + (rule.key to rule) }
        save()
    }

    @Synchronized
    fun remove(key: String) {
        _rules.update { it - key }
        save()
    }

    private fun load(): Map<String, Rule> = runCatching {
        val a = JSONArray(file.readText())
        (0 until a.length()).map { a.getJSONObject(it) }.map {
            Rule(it.getString("key"), Policy.valueOf(it.getString("policy")), it.optBoolean("harden"))
        }.associateBy { it.key }
    }.getOrDefault(emptyMap())

    private fun save() {
        val a = JSONArray()
        _rules.value.values.sortedBy { it.key }.forEach {
            a.put(JSONObject().put("key", it.key).put("policy", it.policy.name).put("harden", it.harden))
        }
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(a.toString(2))
        tmp.renameTo(file)
    }
}

/** policy == null means a passive observation (no decision was taken). */
data class LoggedEvent(
    val ev: StartEvent,
    val policy: Policy?,
    val action: String,
    val reason: String,
)

class EventLog(private val file: File) {
    private val _items = MutableStateFlow(load())
    val items: StateFlow<List<LoggedEvent>> = _items.asStateFlow()

    fun lastFor(pid: Int): LoggedEvent? = _items.value.firstOrNull { it.ev.pid == pid }

    @Synchronized
    fun add(e: LoggedEvent) {
        _items.update { (listOf(e) + it).take(MAX) }
        runCatching { file.appendText(encode(e) + "\n") }
    }

    @Synchronized
    fun clear() {
        _items.value = emptyList()
        runCatching { file.delete() }
    }

    private fun clean(s: String) = s.replace('\t', ' ').replace('\n', ' ')

    private fun encode(e: LoggedEvent) = with(e.ev) {
        listOf(timeMs, user, pid, uid, process, type, component, e.policy?.name ?: "-", e.action, e.reason, tag)
            .joinToString("\t") { clean(it.toString()) }
    }

    private fun load(): List<LoggedEvent> = runCatching {
        val lines = file.readLines()
        if (lines.size > MAX * 3) file.writeText(lines.takeLast(MAX).joinToString("\n", postfix = "\n"))
        lines.takeLast(MAX).mapNotNull { l ->
            val t = l.split('\t')
            if (t.size < 10) return@mapNotNull null
            LoggedEvent(
                StartEvent(
                    t[0].toLong(), t[1].toInt(), t[2].toInt(), t[3].toInt(), t[4], t[5], t[6],
                    t.getOrNull(10) ?: "am_proc_start",
                ),
                if (t[7] == "-") null else Policy.valueOf(t[7]), t[8], t[9],
            )
        }.reversed()
    }.getOrDefault(emptyList())

    companion object {
        const val MAX = 400
    }
}

data class SettingsState(
    val backendPref: BackendPref = BackendPref.AUTO,
    val monitorEnabled: Boolean = false,
    /** What to do with an app that has no rule. ALLOW = learning mode. */
    val defaultPolicy: Policy = Policy.ALLOW,
    val askTimeoutSec: Int = 30,
    /** Applied when an ASK prompt is not answered in time. */
    val askFallback: Policy = Policy.DENY,
    /** Do not apply the default policy to uid < 10000 (system services). */
    val protectSystem: Boolean = true,
    /** Passive: only listen and log, never kill/freeze. */
    val passive: Boolean = true,
    /** Log new network endpoints (polls /proc/net every 20 s while the monitor runs). */
    val netLog: Boolean = false,
    /** DNS journal through the local VPN (no root needed); restarted after reboot. */
    val dnsVpn: Boolean = false,
)

class Settings(ctx: Context) {
    private val p = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(read())
    val state: StateFlow<SettingsState> = _state.asStateFlow()

    @Synchronized
    fun update(f: (SettingsState) -> SettingsState) {
        val n = f(_state.value)
        _state.value = n
        p.edit()
            .putString("backend", n.backendPref.name)
            .putBoolean("monitor", n.monitorEnabled)
            .putString("default", n.defaultPolicy.name)
            .putInt("timeout", n.askTimeoutSec)
            .putString("fallback", n.askFallback.name)
            .putBoolean("protectSystem", n.protectSystem)
            .putBoolean("passive", n.passive)
            .putBoolean("netLog", n.netLog)
            .putBoolean("dnsVpn", n.dnsVpn)
            .apply()
    }

    private fun read(): SettingsState {
        val d = SettingsState()
        return SettingsState(
            backendPref = enumOr(p.getString("backend", null), d.backendPref),
            monitorEnabled = p.getBoolean("monitor", d.monitorEnabled),
            defaultPolicy = enumOr(p.getString("default", null), d.defaultPolicy),
            askTimeoutSec = p.getInt("timeout", d.askTimeoutSec),
            askFallback = enumOr(p.getString("fallback", null), d.askFallback),
            protectSystem = p.getBoolean("protectSystem", d.protectSystem),
            passive = p.getBoolean("passive", d.passive),
            netLog = p.getBoolean("netLog", d.netLog),
            dnsVpn = p.getBoolean("dnsVpn", d.dnsVpn),
        )
    }

    private inline fun <reified T : Enum<T>> enumOr(v: String?, def: T): T =
        v?.let { runCatching { enumValueOf<T>(it) }.getOrNull() } ?: def
}

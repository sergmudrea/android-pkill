package io.github.sergmudrea.pkill.rules

import io.github.sergmudrea.pkill.tr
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

    fun toJson(): JSONArray = JSONArray().also { a ->
        _rules.value.values.sortedBy { it.key }.forEach {
            a.put(JSONObject().put("key", it.key).put("policy", it.policy.name).put("harden", it.harden))
        }
    }

    /** Replaces all rules with those in [a]; invalid entries are skipped. */
    @Synchronized
    fun replaceFrom(a: JSONArray) {
        val m = (0 until a.length()).mapNotNull { i ->
            runCatching {
                val o = a.getJSONObject(i)
                Rule(o.getString("key"), Policy.valueOf(o.getString("policy")), o.optBoolean("harden"))
            }.getOrNull()
        }.associateBy { it.key }
        _rules.value = m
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

    /** Journal size and which observation categories are kept; set from Settings. */
    @Volatile var maxProvider: () -> Int = { DEFAULT_MAX }
    private val max: Int get() = maxProvider().coerceIn(50, HARD_MAX)
    @Volatile var keep: (LoggedEvent) -> Boolean = { true }

    fun lastFor(pid: Int): LoggedEvent? = _items.value.firstOrNull { it.ev.pid == pid }

    @Synchronized
    fun add(e: LoggedEvent) {
        // Decisions (policy != null) are always kept; observations follow the user's categories.
        if (e.policy == null && !keep(e)) return
        _items.update { (listOf(e) + it).take(max) }
        runCatching { file.appendText(encode(e) + "\n") }
    }

    @Synchronized
    fun clear() {
        _items.value = emptyList()
        runCatching { file.delete() }
    }

    @Synchronized
    fun trim() {
        _items.update { it.take(max) }
    }

    /** Human-readable export. */
    fun asText(fmt: (Long) -> String): String = _items.value.joinToString("\n") { e ->
        listOf(
            fmt(e.ev.timeMs), e.ev.tag, e.ev.process, "pid=${e.ev.pid}", "uid=${e.ev.uid}",
            e.ev.type, e.ev.component, e.policy?.name ?: "-", e.action, e.reason,
        ).joinToString(" | ")
    }

    private fun clean(s: String) = s.replace('\t', ' ').replace('\n', ' ')

    private fun encode(e: LoggedEvent) = with(e.ev) {
        listOf(timeMs, user, pid, uid, process, type, component, e.policy?.name ?: "-", e.action, e.reason, tag)
            .joinToString("\t") { clean(it.toString()) }
    }

    private fun load(): List<LoggedEvent> = runCatching {
        val lines = file.readLines()
        if (lines.size > HARD_MAX * 2) file.writeText(lines.takeLast(HARD_MAX).joinToString("\n", postfix = "\n"))
        lines.takeLast(HARD_MAX).mapNotNull { l ->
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
        const val DEFAULT_MAX = 400
        const val HARD_MAX = 2000
    }
}

/** Journal categories the user can switch on/off. */
enum class LogCat(val ru: String) {
    STARTS(tr("stores.001")),
    DEATHS(tr("stores.002")),
    UI(tr("stores.003")),
    NET(tr("stores.004")),
    DNS(tr("stores.005")),
    SECURITY(tr("stores.006")),
    AUDIO(tr("stores.007")),
}

data class SettingsState(
    // --- access & monitor
    val backendPref: BackendPref = BackendPref.AUTO,
    val monitorEnabled: Boolean = false,
    /** Passive: only listen and log, never kill/freeze. */
    val passive: Boolean = true,
    // --- rules
    /** What to do with an app that has no rule. ALLOW = learning mode. */
    val defaultPolicy: Policy = Policy.ALLOW,
    val askTimeoutSec: Int = 30,
    /** Applied when an ASK prompt is not answered in time. */
    val askFallback: Policy = Policy.DENY,
    /** Do not apply the default policy to uid < 10000 (system services). */
    val protectSystem: Boolean = true,
    // --- network
    /** Log new network endpoints (polls /proc/net while the monitor runs). */
    val netLog: Boolean = false,
    val netLogSec: Int = 20,
    val netRefreshSec: Int = 4,
    /** DNS journal through the local VPN (no root needed); restarted after reboot. */
    val dnsVpn: Boolean = false,
    // --- journal
    val journalMax: Int = EventLog.DEFAULT_MAX,
    val logCats: Set<LogCat> = LogCat.entries.toSet(),
    // --- processes
    val defaultFilter: String = "HIDDEN",
    val defaultSort: String = "RISK",
    val showKernel: Boolean = true,
    val sweepSec: Int = 10,
    /** Show processes in groups (essential / opened / services / by event ...) instead of a flat list. */
    val groupProcs: Boolean = true,
    val collapsedGroups: Set<String> = setOf("KERNEL", "NATIVE", "ESSENTIAL"),
    // --- "Clean memory"
    /** Extra packages never closed by "Очистить память". */
    val cleanKeep: Set<String> = emptySet(),
    /** Apps seen coming straight back after being closed (Android restarts them). */
    val respawners: Set<String> = emptySet(),
    /** Apps with no internet (local firewall VPN). */
    val netBlocked: Set<String> = emptySet(),
    /** Apps the "Freeze" tile and button freeze together. */
    val freezeList: Set<String> = emptySet(),
    /** Apps that got "ask" from the one-tap button (so the same button can undo exactly these). */
    val bulkAsk: Set<String> = emptySet(),
    /** Show the technical parts: PIDs, native/kernel processes, services, users, signals. */
    val expertMode: Boolean = false,
    /** Xposed module: block background starts before the process is created. */
    val xposedBlock: Boolean = true,
    /** Xposed module: also block a denied app when the user opens it. */
    val xposedBlockOpen: Boolean = false,
    /** Apps with the rule "запускать автоматом" are kept too. */
    val cleanKeepAllowRules: Boolean = true,
    /** Keep apps running a foreground service right now (music, navigation, calls). */
    val cleanKeepFgs: Boolean = true,
    /** Afterwards also ask Android to drop all cached background processes (am kill-all). */
    val cleanKillAll: Boolean = true,
    /** Also close preinstalled background helpers without an icon (off: they restart anyway and may matter). */
    val cleanSystemApps: Boolean = false,
    // --- look
    /** 0 = as system, 1 = light, 2 = dark */
    val theme: Int = 0,
    /** "en", "ru", a code of an imported translation, or "system" (the phone's language). */
    val language: String = DEFAULT_LANGUAGE,
    val dynamicColor: Boolean = true,
    /** 0.85 compact, 1.0 normal, 1.15 large */
    val textScale: Float = 1f,
    val startTab: Int = 0,
    val hints: Boolean = true,
    val dismissedHints: Set<String> = emptySet(),
    // --- first run
    val onboarded: Boolean = false,
) {
    companion object {
        const val DEFAULT_LANGUAGE = "en"
    }
}

class Settings(ctx: Context) {

    private val p = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(read())
    val state: StateFlow<SettingsState> = _state.asStateFlow()

    @Synchronized
    fun update(f: (SettingsState) -> SettingsState) {
        val n = f(_state.value)
        _state.value = n
        p.edit().putString("json", toJson(n).toString()).apply()
    }

    /** Writes to disk right now (before the app restarts itself; update() saves in the background). */
    @Synchronized
    fun flush() {
        p.edit().putString("json", toJson(_state.value).toString()).commit()
    }

    fun reset(keepAccess: Boolean = true) = update { old ->
        SettingsState().let { if (keepAccess) it.copy(backendPref = old.backendPref, onboarded = true) else it }
    }

    private fun read(): SettingsState {
        p.getString("json", null)?.let { j -> runCatching { return fromJson(JSONObject(j)) } }
        // v0.1–0.5 stored separate keys: migrate them once
        val d = SettingsState()
        return d.copy(
            backendPref = enumOr(p.getString("backend", null), d.backendPref),
            monitorEnabled = p.getBoolean("monitor", d.monitorEnabled),
            defaultPolicy = enumOr(p.getString("default", null), d.defaultPolicy),
            askTimeoutSec = p.getInt("timeout", d.askTimeoutSec),
            askFallback = enumOr(p.getString("fallback", null), d.askFallback),
            protectSystem = p.getBoolean("protectSystem", d.protectSystem),
            passive = p.getBoolean("passive", d.passive),
            netLog = p.getBoolean("netLog", d.netLog),
            dnsVpn = p.getBoolean("dnsVpn", d.dnsVpn),
            onboarded = p.contains("monitor"),
        )
    }

    companion object {
        /** The saved language, read without touching any enum (texts must be loaded first). */
        fun savedLanguage(ctx: Context): String = runCatching {
            val raw = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).getString("json", null)
            raw?.let { org.json.JSONObject(it).optString("language", "") }?.ifBlank { null }
        }.getOrNull() ?: SettingsState.DEFAULT_LANGUAGE

        fun toJson(s: SettingsState): JSONObject = JSONObject()
            .put("backendPref", s.backendPref.name)
            .put("monitorEnabled", s.monitorEnabled)
            .put("passive", s.passive)
            .put("defaultPolicy", s.defaultPolicy.name)
            .put("askTimeoutSec", s.askTimeoutSec)
            .put("askFallback", s.askFallback.name)
            .put("protectSystem", s.protectSystem)
            .put("netLog", s.netLog)
            .put("netLogSec", s.netLogSec)
            .put("netRefreshSec", s.netRefreshSec)
            .put("dnsVpn", s.dnsVpn)
            .put("journalMax", s.journalMax)
            .put("logCats", JSONArray(s.logCats.map { it.name }))
            .put("logCatsKnown", JSONArray(LogCat.entries.map { it.name }))
            .put("defaultFilter", s.defaultFilter)
            .put("defaultSort", s.defaultSort)
            .put("showKernel", s.showKernel)
            .put("sweepSec", s.sweepSec)
            .put("groupProcs", s.groupProcs)
            .put("collapsedGroups", JSONArray(s.collapsedGroups.toList()))
            .put("cleanKeep", JSONArray(s.cleanKeep.toList()))
            .put("respawners", JSONArray(s.respawners.toList()))
            .put("netBlocked", JSONArray(s.netBlocked.toList()))
            .put("freezeList", JSONArray(s.freezeList.toList()))
            .put("bulkAsk", JSONArray(s.bulkAsk.toList()))
            .put("expertMode", s.expertMode)
            .put("xposedBlock", s.xposedBlock)
            .put("xposedBlockOpen", s.xposedBlockOpen)
            .put("cleanKeepAllowRules", s.cleanKeepAllowRules)
            .put("cleanKeepFgs", s.cleanKeepFgs)
            .put("cleanKillAll", s.cleanKillAll)
            .put("cleanSystemApps", s.cleanSystemApps)
            .put("theme", s.theme)
            .put("language", s.language)
            .put("dynamicColor", s.dynamicColor)
            .put("textScale", s.textScale.toDouble())
            .put("startTab", s.startTab)
            .put("hints", s.hints)
            .put("dismissedHints", JSONArray(s.dismissedHints.toList()))
            .put("onboarded", s.onboarded)

        fun fromJson(j: JSONObject): SettingsState {
            val d = SettingsState()
            fun arr(k: String): List<String>? = j.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.getString(it) } }
            return SettingsState(
                backendPref = enumOr(j.optString("backendPref"), d.backendPref),
                monitorEnabled = j.optBoolean("monitorEnabled", d.monitorEnabled),
                passive = j.optBoolean("passive", d.passive),
                defaultPolicy = enumOr(j.optString("defaultPolicy"), d.defaultPolicy),
                askTimeoutSec = j.optInt("askTimeoutSec", d.askTimeoutSec).coerceIn(5, 300),
                askFallback = enumOr(j.optString("askFallback"), d.askFallback),
                protectSystem = j.optBoolean("protectSystem", d.protectSystem),
                netLog = j.optBoolean("netLog", d.netLog),
                netLogSec = j.optInt("netLogSec", d.netLogSec).coerceIn(5, 600),
                netRefreshSec = j.optInt("netRefreshSec", d.netRefreshSec).coerceIn(1, 60),
                dnsVpn = j.optBoolean("dnsVpn", d.dnsVpn),
                journalMax = j.optInt("journalMax", d.journalMax).coerceIn(50, EventLog.HARD_MAX),
                logCats = arr("logCats")?.let { saved ->
                    // Categories added in a newer version than the saved settings start switched on.
                    val known = arr("logCatsKnown")?.toSet() ?: setOf("STARTS", "DEATHS", "UI", "NET", "DNS", "SECURITY")
                    val added = LogCat.entries.filter { it.name !in known }
                    (saved.mapNotNull { n -> LogCat.entries.firstOrNull { it.name == n } } + added).toSet()
                } ?: d.logCats,
                defaultFilter = j.optString("defaultFilter", d.defaultFilter),
                defaultSort = j.optString("defaultSort", d.defaultSort),
                showKernel = j.optBoolean("showKernel", d.showKernel),
                sweepSec = j.optInt("sweepSec", d.sweepSec).coerceIn(3, 300),
                groupProcs = j.optBoolean("groupProcs", d.groupProcs),
                collapsedGroups = arr("collapsedGroups")?.toSet() ?: d.collapsedGroups,
                cleanKeep = arr("cleanKeep")?.toSet() ?: d.cleanKeep,
                respawners = arr("respawners")?.toSet() ?: d.respawners,
                netBlocked = arr("netBlocked")?.toSet() ?: d.netBlocked,
                freezeList = arr("freezeList")?.toSet() ?: d.freezeList,
                bulkAsk = arr("bulkAsk")?.toSet() ?: d.bulkAsk,
                expertMode = j.optBoolean("expertMode", d.expertMode),
                xposedBlock = j.optBoolean("xposedBlock", d.xposedBlock),
                xposedBlockOpen = j.optBoolean("xposedBlockOpen", d.xposedBlockOpen),
                cleanKeepAllowRules = j.optBoolean("cleanKeepAllowRules", d.cleanKeepAllowRules),
                cleanKeepFgs = j.optBoolean("cleanKeepFgs", d.cleanKeepFgs),
                cleanKillAll = j.optBoolean("cleanKillAll", d.cleanKillAll),
                cleanSystemApps = j.optBoolean("cleanSystemApps", d.cleanSystemApps),
                theme = j.optInt("theme", d.theme).coerceIn(0, 2),
                language = j.optString("language", d.language).ifBlank { d.language },
                dynamicColor = j.optBoolean("dynamicColor", d.dynamicColor),
                textScale = j.optDouble("textScale", d.textScale.toDouble()).toFloat().coerceIn(0.7f, 1.5f),
                startTab = j.optInt("startTab", d.startTab).coerceIn(0, 4),
                hints = j.optBoolean("hints", d.hints),
                dismissedHints = arr("dismissedHints")?.toSet() ?: d.dismissedHints,
                onboarded = j.optBoolean("onboarded", d.onboarded),
            )
        }

        private inline fun <reified T : Enum<T>> enumOr(v: String?, def: T): T =
            v?.takeIf { it.isNotEmpty() }?.let { runCatching { enumValueOf<T>(it) }.getOrNull() } ?: def
    }
}

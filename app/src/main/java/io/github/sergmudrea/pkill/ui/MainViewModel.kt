package io.github.sergmudrea.pkill.ui

import io.github.sergmudrea.pkill.tr
import android.app.Application
import android.content.Intent
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.sergmudrea.pkill.Graph
import io.github.sergmudrea.pkill.monitor.Enforcer
import io.github.sergmudrea.pkill.monitor.MonitorService
import io.github.sergmudrea.pkill.monitor.Sig
import io.github.sergmudrea.pkill.net.AppUsage
import io.github.sergmudrea.pkill.net.DnsLog
import io.github.sergmudrea.pkill.net.DnsVpnService
import io.github.sergmudrea.pkill.net.NoRoot
import io.github.sergmudrea.pkill.proc.Explanation
import io.github.sergmudrea.pkill.proc.Names
import io.github.sergmudrea.pkill.proc.NetSnapshot
import io.github.sergmudrea.pkill.proc.ProcInfo
import io.github.sergmudrea.pkill.proc.ProcScanner
import io.github.sergmudrea.pkill.proc.StartEvent
import io.github.sergmudrea.pkill.rules.Policy
import io.github.sergmudrea.pkill.rules.Rule
import io.github.sergmudrea.pkill.rules.SettingsState
import io.github.sergmudrea.pkill.shell.BackendType
import io.github.sergmudrea.pkill.shell.ShellManager
import io.github.sergmudrea.pkill.shell.ShellResult
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One app that "Очистить память" would close. */
data class CleanTarget(val pkg: String, val label: String, val memKb: Long, val procs: Int, val returns: Boolean = false)

data class UiState(
    val procs: List<ProcInfo> = emptyList(),
    val events: Map<Int, StartEvent> = emptyMap(),
    val scanning: Boolean = false,
    val deep: Boolean = false,
    val hiddenCount: Int = 0,
    val error: String? = null,
    val lastScan: Long = 0,
    val net: NetSnapshot? = null,
    val netBusy: Boolean = false,
    val moduleInstalled: Boolean? = null,
    val textDialog: Pair<String, String>? = null,
    val capturing: Boolean = false,
    val usageAccess: Boolean = false,
    val owner: Boolean = false,
    val batteryOk: Boolean = false,
    val checks: List<io.github.sergmudrea.pkill.maint.Check> = emptyList(),
    val statusOpen: Boolean = false,
    val cleanPlan: List<CleanTarget>? = null,
    val cleaning: Boolean = false,
    val helpOpen: Boolean = false,
    val ownerLogging: Boolean = false,
    val apps: List<AppUsage> = emptyList(),
    val appsBusy: Boolean = false,
    // "Apps" tab
    val installed: List<io.github.sergmudrea.pkill.apps.AppEntry> = emptyList(),
    val autostart: Map<String, io.github.sergmudrea.pkill.apps.Autostart> = emptyMap(),
    val bgBlocked: Map<String, Boolean> = emptyMap(),
    val installedBusy: Boolean = false,
    // Task-manager tabs
    val perf: List<io.github.sergmudrea.pkill.perf.PerfSample> = emptyList(),
    val users: List<io.github.sergmudrea.pkill.perf.UserInfoRow> = emptyList(),
    val services: List<io.github.sergmudrea.pkill.perf.ServiceRow> = emptyList(),
    val servicesBusy: Boolean = false,
    val history: List<AppUsage> = emptyList(),
    val historyDays: Int = 1,
    val historyBusy: Boolean = false,
)

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val scanner = ProcScanner(app)
    private val _ui = MutableStateFlow(UiState())
    val ui = _ui.asStateFlow()

    val backend = ShellManager.backend
    val settings = Graph.settings.state
    val rules = Graph.rules.rules
    val log = Graph.events.items
    val dns = DnsLog.items
    val dnsVpnRunning = DnsVpnService.running

    private val _toast = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val toast = _toast.asSharedFlow()

    init {
        viewModelScope.launch {
            ShellManager.detect(settings.value.backendPref)
            scan(false)
            if (settings.value.monitorEnabled) startMonitor()
            checkModule()
            syncDeny()
        }
    }

    private fun refreshOwner() {
        val app = getApplication<Application>()
        val owner = io.github.sergmudrea.pkill.admin.DeviceOwner.isOwner(app)
        _ui.update { it.copy(owner = owner, ownerLogging = owner && io.github.sergmudrea.pkill.admin.DeviceOwner.loggingOn(app)) }
    }

    fun becomeOwner() = viewModelScope.launch {
        if (ShellManager.backend.value == null) {
            toast(tr("vm.001"))
            return@launch
        }
        val app = getApplication<Application>()
        val r = io.github.sergmudrea.pkill.admin.DeviceOwner.becomeOwner(app)
        refreshOwner()
        if (_ui.value.owner) {
            io.github.sergmudrea.pkill.admin.DeviceOwner.setLogging(app, true)
            refreshOwner()
            toast(tr("vm.002"))
        } else {
            val msg = r.out.ifBlank { r.err }.trim()
            _ui.update {
                it.copy(
                    textDialog = tr("vm.003") to (
                        msg + tr("vm.004")
                        ),
                )
            }
        }
    }

    fun releaseOwner() {
        val ok = io.github.sergmudrea.pkill.admin.DeviceOwner.release(getApplication())
        refreshOwner()
        toast(if (ok) tr("vm.005") else tr("vm.006"))
    }

    fun setOwnerLogging(on: Boolean) {
        io.github.sergmudrea.pkill.admin.DeviceOwner.setLogging(getApplication(), on)
        refreshOwner()
    }

    fun suspendApp(pkg: String, on: Boolean) {
        val ok = io.github.sergmudrea.pkill.admin.DeviceOwner.suspend(getApplication(), pkg, on)
        toast(if (!ok) tr("vm.007") else if (on) tr("vm.008", pkg) else tr("vm.009", pkg))
    }

    fun isSuspended(pkg: String) = io.github.sergmudrea.pkill.admin.DeviceOwner.isSuspended(getApplication(), pkg)

    fun refreshChecks() {
        val app = getApplication<Application>()
        val access = NoRoot.hasUsageAccess(app)
        _ui.update {
            it.copy(
                usageAccess = access,
                batteryOk = io.github.sergmudrea.pkill.maint.Maintenance.batteryOk(app),
                checks = io.github.sergmudrea.pkill.maint.Maintenance.checks(app, it.moduleInstalled),
            )
        }
    }

    fun showStatus(open: Boolean) {
        if (open) refreshChecks()
        _ui.update { it.copy(statusOpen = open) }
    }

    fun showHelp(open: Boolean) = _ui.update { it.copy(helpOpen = open) }

    fun showDiagnostics() {
        val text = io.github.sergmudrea.pkill.maint.Maintenance.diagnostics(getApplication(), _ui.value.moduleInstalled)
        _ui.update { it.copy(textDialog = tr("guide.012") to text) }
    }

    fun finishOnboarding() = Graph.settings.update { it.copy(onboarded = true) }
    fun restartOnboarding() = Graph.settings.update { it.copy(onboarded = false) }

    fun resetSettings() {
        Graph.settings.reset(keepAccess = true)
        toast(tr("vm.010"))
    }

    fun forgetAdb() {
        io.github.sergmudrea.pkill.shell.AdbBackend.forget()
        toast(tr("vm.011"))
    }

    fun toggleLogCat(c: io.github.sergmudrea.pkill.rules.LogCat) = Graph.settings.update {
        it.copy(logCats = if (c in it.logCats) it.logCats - c else it.logCats + c)
    }

    fun toggleGroup(name: String) = Graph.settings.update {
        it.copy(collapsedGroups = if (name in it.collapsedGroups) it.collapsedGroups - name else it.collapsedGroups + name)
    }

    fun keepForever(pkg: String) {
        Graph.settings.update { it.copy(cleanKeep = it.cleanKeep + pkg) }
        _ui.update { st -> st.copy(cleanPlan = st.cleanPlan?.filter { it.pkg != pkg }) }
        toast(tr("vm.012", pkg))
    }

    fun removeKeep(pkg: String) = Graph.settings.update { it.copy(cleanKeep = it.cleanKeep - pkg) }

    private fun labelOf(pkg: String): String = runCatching {
        val pm = getApplication<Application>().packageManager
        pm.getApplicationInfo(pkg, 0).loadLabel(pm).toString()
    }.getOrDefault(pkg)

    /** What "Очистить память" would close: every user app except essentials and the keep-list. */
    fun prepareClean() = viewModelScope.launch {
        if (ShellManager.backend.value == null && android.os.Build.VERSION.SDK_INT >= 34) {
            toast(tr("vm.013"))
            return@launch
        }
        val s = settings.value
        val self = getApplication<Application>().packageName
        val rules = Graph.rules.rules.value
        fun keep(pkg: String) = pkg == self || io.github.sergmudrea.pkill.proc.Essentials.isEssential(pkg) ||
            pkg in s.cleanKeep || (s.cleanKeepAllowRules && rules[pkg]?.policy == Policy.ALLOW)

        val plan: List<CleanTarget> = withContext(Dispatchers.Default) {
            if (ShellManager.backend.value != null) {
                if (_ui.value.procs.isEmpty()) scanner.scan(false).let { r -> _ui.update { it.copy(procs = r.procs, events = r.events) } }
                _ui.value.procs.asSequence()
                    .filter { it.kind == io.github.sergmudrea.pkill.proc.ProcKind.APP && it.uid % 100_000 >= 10_000 }
                    .filter { !it.foreground }
                    .filter { p -> !(s.cleanKeepFgs && p.amState?.let { "FGS" in it || "fgs" in it } == true) }
                    .mapNotNull { p -> p.pkg?.let { it to p } }
                    .filter { (pkg, _) -> !keep(pkg) && Names.safe(pkg) && closable(pkg, s.cleanSystemApps) }
                    .groupBy({ it.first }, { it.second })
                    .map { (pkg, ps) -> CleanTarget(pkg, labelOf(pkg), ps.sumOf { it.rssKb }, ps.size, pkg in s.respawners) }
                    .sortedByDescending { it.memKb }
                    .toList()
            } else {
                // No access: apps used in the last 24 h (usage access), closed with the public API.
                _ui.value.apps.filter { it.pkg.contains('.') && !it.pkg.contains(' ') && !keep(it.pkg) }
                    .map { CleanTarget(it.pkg, it.label, 0, 0) }
            }
        }
        if (plan.isEmpty()) toast(tr("vm.014"))
        _ui.update { it.copy(cleanPlan = plan.takeIf { p -> p.isNotEmpty() }) }
    }

    /**
     * Only real installed apps. Preinstalled ones only if they have an icon (Chrome, Samsung apps you open);
     * hidden system helpers (account, Knox, Wi-Fi protection, data services) are left alone unless allowed.
     */
    private fun closable(pkg: String, allowSystem: Boolean): Boolean {
        if (pkg.startsWith(".") || pkg.endsWith("_zygote") || !pkg.contains('.')) return false
        val pm = getApplication<Application>().packageManager
        val info = runCatching { pm.getApplicationInfo(pkg, 0) }.getOrNull() ?: return false
        val system = info.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM != 0
        if (!system || allowSystem) return true
        return pm.getLaunchIntentForPackage(pkg) != null
    }

    fun cancelClean() = _ui.update { it.copy(cleanPlan = null) }

    /** After closing: say which apps came straight back and why, so they do not look unkillable or fake. */
    private suspend fun explainRespawn(closed: Int, freedKb: Long, back: List<String>) {
        val app = getApplication<Application>()
        val text = buildString {
            append(tr("respawn.intro", closed, io.github.sergmudrea.pkill.proc.fmtBytes(freedKb * 1024), back.size))
            append("\n\n")
            for (pkg in back.take(8)) {
                append("• ").append(labelOf(pkg)).append(" (").append(pkg).append(")\n")
                val why = withContext(Dispatchers.IO) { runCatching { io.github.sergmudrea.pkill.apps.Apps.reasons(app, pkg) }.getOrDefault(emptyList()) }
                if (why.isEmpty()) append("   ").append(tr("respawn.unknown")).append("\n")
                why.forEach { append("   – ").append(it.text).append("\n") }
            }
            append("\n").append(tr("respawn.what"))
        }
        io.github.sergmudrea.pkill.ActionLog.add("UI", tr("respawn.log", back.joinToString()))
        _ui.update { it.copy(textDialog = tr("respawn.title") to text) }
    }

    // ---------------------------------------------------------------- "Apps" tab
    fun loadInstalled(force: Boolean = false) {
        if (_ui.value.installedBusy || (!force && _ui.value.installed.isNotEmpty())) return
        viewModelScope.launch {
            _ui.update { it.copy(installedBusy = true) }
            val app = getApplication<Application>()
            val (list, auto) = withContext(Dispatchers.IO) {
                runCatching { io.github.sergmudrea.pkill.apps.Apps.installed(app) }.getOrDefault(emptyList()) to
                    runCatching { io.github.sergmudrea.pkill.apps.Apps.autostart(app) }.getOrDefault(emptyMap())
            }
            _ui.update { it.copy(installed = list, autostart = auto) }
            val blocked = withContext(Dispatchers.IO) {
                runCatching { io.github.sergmudrea.pkill.apps.Apps.backgroundBlocked(auto.keys) }.getOrDefault(emptyMap())
            }
            _ui.update { it.copy(bgBlocked = blocked, installedBusy = false) }
            if (_ui.value.procs.isEmpty() && ShellManager.backend.value != null) scan(false)
        }
    }

    suspend fun reasons(pkg: String): List<io.github.sergmudrea.pkill.apps.Reason> = withContext(Dispatchers.IO) {
        runCatching { io.github.sergmudrea.pkill.apps.Apps.reasons(getApplication(), pkg) }.getOrDefault(emptyList())
    }

    /** "Block autostart": no background work and no waking by events (appops + restricted bucket; root: receivers). */
    fun blockAutostart(pkg: String, on: Boolean) = viewModelScope.launch {
        if (ShellManager.backend.value == null) {
            toast(tr("vm.039"))
            return@launch
        }
        if (on && io.github.sergmudrea.pkill.proc.Essentials.isEssential(pkg)) {
            toast(tr("apps.essential_warn"))
        }
        val r = Enforcer.harden(pkg, on)
        report(if (on) tr("apps.blocked", labelOf(pkg)) else tr("apps.unblocked", labelOf(pkg)), r)
        val now = withContext(Dispatchers.IO) {
            runCatching { io.github.sergmudrea.pkill.apps.Apps.backgroundBlocked(listOf(pkg)) }.getOrDefault(emptyMap())
        }
        _ui.update { it.copy(bgBlocked = it.bgBlocked + now) }
    }

    fun setAppEnabledAndRefresh(pkg: String, enabled: Boolean) = viewModelScope.launch {
        report(if (enabled) tr("vm.045", pkg) else tr("vm.046", pkg), Enforcer.setAppEnabled(pkg, enabled))
        loadInstalled(force = true)
    }

    fun closeApp(pkg: String) = viewModelScope.launch {
        if (ShellManager.backend.value == null) {
            autoStop(listOf(pkg))
            return@launch
        }
        report(tr("vm.040", pkg), Enforcer.forceStop(pkg))
        kotlinx.coroutines.delay(3000)
        rescan()
        if (_ui.value.procs.any { it.pkg == pkg }) {
            Graph.settings.update { it.copy(respawners = it.respawners + pkg) }
            explainRespawn(0, 0, listOf(pkg))
        }
    }

    // ---------------------------------------------------------------- task-manager tabs
    private val sampler by lazy { io.github.sergmudrea.pkill.perf.PerfSampler(getApplication()) }
    private var perfJob: kotlinx.coroutines.Job? = null

    /** Live graphs only while the Performance tab is on screen: no cost otherwise. */
    fun startPerf() {
        if (perfJob?.isActive == true) return
        perfJob = viewModelScope.launch(Dispatchers.IO) {
            while (true) {
                val p = runCatching { sampler.sample() }.getOrNull()
                if (p != null) _ui.update { it.copy(perf = (it.perf + p).takeLast(90)) }
                kotlinx.coroutines.delay(2000)
            }
        }
    }

    fun stopPerf() {
        perfJob?.cancel()
        perfJob = null
    }

    fun loadUsers() = viewModelScope.launch {
        val u = withContext(Dispatchers.IO) { runCatching { io.github.sergmudrea.pkill.perf.TaskData.users() }.getOrDefault(emptyList()) }
        _ui.update { it.copy(users = u) }
        if (_ui.value.procs.isEmpty() && ShellManager.backend.value != null) scan(false)
    }

    fun loadServices() {
        if (_ui.value.servicesBusy) return
        viewModelScope.launch {
            _ui.update { it.copy(servicesBusy = true) }
            val list = withContext(Dispatchers.IO) { runCatching { io.github.sergmudrea.pkill.perf.TaskData.services() }.getOrDefault(emptyList()) }
            _ui.update { it.copy(services = list, servicesBusy = false) }
        }
    }

    /** App history: screen time and traffic per app for the last [days] days (usage access). */
    fun loadHistory(days: Int) {
        if (_ui.value.historyBusy) return
        viewModelScope.launch {
            _ui.update { it.copy(historyBusy = true, historyDays = days) }
            val list = withContext(Dispatchers.IO) {
                runCatching { NoRoot.apps(getApplication(), System.currentTimeMillis() - days * 24 * 3600_000L) }.getOrDefault(emptyList())
            }
            _ui.update { it.copy(history = list, historyBusy = false) }
        }
    }

    /** Which part of the Apps tab is open (Home's buttons jump straight to one). */
    val appsSub = MutableStateFlow(0)

    // ---------------------------------------------------------------- freeze / no internet / expert
    fun freeze(pkg: String, on: Boolean) = viewModelScope.launch {
        if (ShellManager.backend.value == null && !io.github.sergmudrea.pkill.admin.DeviceOwner.isOwner(getApplication())) {
            toast(tr("vm.039"))
            return@launch
        }
        if (on && io.github.sergmudrea.pkill.proc.Essentials.isEssential(pkg)) toast(tr("apps.essential_warn"))
        report(if (on) tr("freeze.one", labelOf(pkg)) else tr("unfreeze.one", labelOf(pkg)), Enforcer.freeze(getApplication(), pkg, on))
        loadInstalled(force = true)
    }

    fun toggleFreezeList(pkg: String) = Graph.settings.update {
        it.copy(freezeList = if (pkg in it.freezeList) it.freezeList - pkg else it.freezeList + pkg)
    }

    /** Freeze (or unfreeze) every app on the freeze list at once. */
    fun freezeAll(on: Boolean) = viewModelScope.launch {
        val list = Graph.settings.state.value.freezeList
        if (list.isEmpty()) { toast(tr("freeze.tile_empty")); return@launch }
        if (ShellManager.backend.value == null && !io.github.sergmudrea.pkill.admin.DeviceOwner.isOwner(getApplication())) {
            toast(tr("vm.039")); return@launch
        }
        var ok = 0
        for (p in list) if (Enforcer.freeze(getApplication(), p, on).ok) ok++
        toast(tr(if (on) "freeze.done" else "freeze.undone", ok, list.size))
        loadInstalled(force = true)
    }

    fun setNetBlocked(pkg: String, blocked: Boolean, apply: () -> Unit) {
        Graph.settings.update { it.copy(netBlocked = if (blocked) it.netBlocked + pkg else it.netBlocked - pkg) }
        io.github.sergmudrea.pkill.ActionLog.add("FW", (if (blocked) "block " else "allow ") + pkg)
        toast(if (blocked) tr("fw.blocked", labelOf(pkg)) else tr("fw.allowed", labelOf(pkg)))
        apply()
    }

    fun setExpert(on: Boolean) = Graph.settings.update { it.copy(expertMode = on) }

    fun setXposed(block: Boolean? = null, open: Boolean? = null) {
        Graph.settings.update { s -> s.copy(xposedBlock = block ?: s.xposedBlock, xposedBlockOpen = open ?: s.xposedBlockOpen) }
        io.github.sergmudrea.pkill.xposed.XposedStatus.sync(getApplication())
    }

    /** Batch actions on several apps at once (App Manager style). */
    fun batch(pkgs: Collection<String>, action: String, apply: () -> Unit = {}) = viewModelScope.launch {
        if (pkgs.isEmpty()) return@launch
        when (action) {
            "close" -> if (ShellManager.backend.value == null) autoStop(pkgs.toList()) else {
                for (p in pkgs) Enforcer.forceStop(p); toast(tr("batch.closed", pkgs.size))
            }
            "freeze", "unfreeze" -> {
                var ok = 0
                for (p in pkgs) if (Enforcer.freeze(getApplication(), p, action == "freeze").ok) ok++
                toast(tr(if (action == "freeze") "freeze.done" else "freeze.undone", ok, pkgs.size))
            }
            "block_auto", "allow_auto" -> {
                for (p in pkgs) Enforcer.harden(p, action == "block_auto")
                toast(tr("batch.done", pkgs.size))
            }
            "no_net", "net" -> {
                Graph.settings.update { s -> s.copy(netBlocked = if (action == "no_net") s.netBlocked + pkgs else s.netBlocked - pkgs.toSet()) }
                apply()
                toast(tr("batch.done", pkgs.size))
            }
            "freeze_list" -> { Graph.settings.update { it.copy(freezeList = it.freezeList + pkgs) }; toast(tr("batch.done", pkgs.size)) }
        }
        loadInstalled(force = true)
    }

    // ---------------------------------------------------------------- one tap: "ask" for everything unimportant
    /**
     * Apps that start by themselves and are not needed for the phone to work, without a rule yet:
     * your own apps (and updated system apps with an icon), minus essentials and android-pkill itself.
     */
    fun askCandidates(): List<String> {
        val ui = _ui.value
        val byPkg = ui.installed.associateBy { it.pkg }
        val rules = Graph.rules.rules.value
        val self = getApplication<Application>().packageName
        return ui.autostart.keys.filter { pkg ->
            val a = byPkg[pkg] ?: return@filter false
            pkg != self && rules[pkg] == null &&
                !io.github.sergmudrea.pkill.proc.Essentials.isEssential(pkg) &&
                (!a.system || a.updatedSystem && a.launcher)
        }.sortedBy { labelOf(it).lowercase() }
    }

    fun askAll(pkgs: List<String>, makeActive: Boolean) {
        if (pkgs.isEmpty()) return
        pkgs.forEach { Graph.rules.put(Rule(it, Policy.ASK)) }
        Graph.settings.update { it.copy(bulkAsk = it.bulkAsk + pkgs, passive = if (makeActive) false else it.passive) }
        io.github.sergmudrea.pkill.ActionLog.add("UI", "ask for ${pkgs.size}: ${pkgs.take(30).joinToString()}")
        toast(tr("ask.done", pkgs.size))
        if (makeActive && !Graph.settings.state.value.monitorEnabled) setMonitor(true)
    }

    /** Removes only the rules the one-tap button set and that are still "ask". */
    fun undoAskAll() {
        val list = Graph.settings.state.value.bulkAsk
        var n = 0
        list.forEach { k -> if (Graph.rules.get(k)?.policy == Policy.ASK) { Graph.rules.remove(k); n++ } }
        Graph.settings.update { it.copy(bulkAsk = emptySet()) }
        toast(tr("ask.undone", n))
    }

    // ---------------------------------------------------------------- live view of one process
    data class Live(
        val cpuPct: Float?,
        val rssKb: Long,
        val swapKb: Long,
        val threads: Int,
        val conns: List<io.github.sergmudrea.pkill.proc.Conn>,
        val gone: Boolean,
    )

    private val liveTicks = HashMap<Int, Pair<Long, Double>>()

    /** One sample of what [p] uses right now: CPU since the last sample, memory, threads, its connections. */
    suspend fun live(p: ProcInfo): Live? = withContext(Dispatchers.IO) {
        if (ShellManager.backend.value == null) return@withContext null
        val script = buildString {
            append("echo @@ST; cat /proc/${p.pid}/stat 2>/dev/null\n")
            append("echo @@STATUS; grep -E '^(VmRSS|VmSwap|Threads):' /proc/${p.pid}/status 2>/dev/null\n")
            append("echo @@UP; cat /proc/uptime\n")
            for (f in listOf("tcp", "tcp6", "udp", "udp6")) append("echo @@N$f; awk -v u=${p.uid} 'NR>1 && \$8==u' /proc/net/$f 2>/dev/null\n")
            append("echo @@END\n")
        }
        val s = io.github.sergmudrea.pkill.proc.ProcParser.sections(ShellManager.exec(script, 8_000, quiet = true).out)
        val stat = s["ST"]?.firstOrNull()
        if (stat.isNullOrBlank()) return@withContext Live(null, 0, 0, 0, emptyList(), gone = true)
        val ticks = stat.substringAfterLast(") ").split(' ').let { a -> (a.getOrNull(11)?.toLongOrNull() ?: 0) + (a.getOrNull(12)?.toLongOrNull() ?: 0) }
        val up = io.github.sergmudrea.pkill.proc.ProcParser.parseUptime(s["UP"].orEmpty()) ?: 0.0
        val prev = liveTicks[p.pid]
        liveTicks[p.pid] = ticks to up
        val cores = Runtime.getRuntime().availableProcessors()
        val cpu = prev?.let { (t0, u0) -> if (up > u0) ((ticks - t0) * 100.0 / ((up - u0) * 100.0 * cores)).toFloat().coerceIn(0f, 100f) else null }
        fun kv(k: String) = s["STATUS"].orEmpty().firstOrNull { it.startsWith("$k:") }?.substringAfter(':')?.trim()?.substringBefore(' ')?.toLongOrNull() ?: 0
        val conns = listOf("tcp", "tcp6", "udp", "udp6").flatMap { f ->
            io.github.sergmudrea.pkill.proc.NetParser.parseProcNet(s["N$f"].orEmpty(), f)
        }.filter { it.isRemote }
        Live(cpu, kv("VmRSS"), kv("VmSwap"), kv("Threads").toInt(), conns, gone = false)
    }

    /** A name for a remote address if the capture or the DNS log has seen one. */
    fun hostOf(ip: String): String? =
        io.github.sergmudrea.pkill.net.capture.CaptureStore.nameOf(ip) ?: io.github.sergmudrea.pkill.net.DnsLog.hostFor(ip)

    fun forgetRespawner(pkg: String) = Graph.settings.update { it.copy(respawners = it.respawners - pkg) }

    fun clean(pkgs: List<String>) = viewModelScope.launch {
        io.github.sergmudrea.pkill.ActionLog.add("UI", tr("vm.015", pkgs.size, pkgs.joinToString().take(400)))
        _ui.update { it.copy(cleanPlan = null, cleaning = true) }
        val app = getApplication<Application>()
        val before = _ui.value.procs.sumOf { it.rssKb }
        if (ShellManager.backend.value != null) {
            val script = buildString {
                pkgs.filter { Names.safe(it) }.forEach { append("am force-stop $it\n") }
                if (settings.value.cleanKillAll) append("am kill-all\n")
            }
            ShellManager.exec(script, 60_000)
            // Wait a little: apps that Android restarts at once show up again within a couple of seconds.
            kotlinx.coroutines.delay(3000)
            val r = scanner.scan(false)
            _ui.update { it.copy(procs = r.procs, events = r.events, net = r.net ?: it.net) }
            val freed = (before - r.procs.sumOf { it.rssKb }).coerceAtLeast(0)
            val running = r.procs.mapNotNull { it.pkg }.toSet()
            val back = pkgs.filter { it in running }
            if (back.isEmpty()) {
                toast(tr("vm.016", pkgs.size, io.github.sergmudrea.pkill.proc.fmtBytes(freed * 1024)))
            } else {
                Graph.settings.update { it.copy(respawners = it.respawners + back) }
                explainRespawn(pkgs.size - back.size, freed, back)
            }
        } else if (io.github.sergmudrea.pkill.auto.AutoTap.active || io.github.sergmudrea.pkill.auto.AutoTap.canSelfEnable(app)) {
            autoStop(pkgs)
        } else {
            val am = app.getSystemService(android.app.ActivityManager::class.java)
            pkgs.forEach { p -> runCatching { am.killBackgroundProcesses(p) } }
            toast(
                if (android.os.Build.VERSION.SDK_INT >= 34) tr("vm.017")
                else tr("vm.018", pkgs.size),
            )
        }
        _ui.update { it.copy(cleaning = false) }
    }

    /**
     * No adb (no Wi-Fi): the auto-tap service presses "Force stop" in each app's App info, as a person would.
     * Suspends until done.
     */
    suspend fun autoStop(pkgs: List<String>) {
        val app = getApplication<Application>()
        val r = io.github.sergmudrea.pkill.auto.AutoTap.run(app, io.github.sergmudrea.pkill.auto.AutoTap.Job.STOP, pkgs)
        if (r == null) {
            toast(tr("auto.need"))
            return
        }
        toast(tr("auto.result", r.done, r.skipped, r.failed) + if (r.cancelled) tr("auto.cancelled") else "")
        kotlinx.coroutines.delay(1500)
        rescan()
    }

    // ---- adb without Wi-Fi
    private val _adbLocal = MutableStateFlow(false)
    val adbLocal: StateFlow<Boolean> = _adbLocal.asStateFlow()
    fun refreshAdbLocal() { _adbLocal.value = io.github.sergmudrea.pkill.shell.AdbBackend.localTcpWanted }

    fun setAdbLocal(on: Boolean) = viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
        val b = io.github.sergmudrea.pkill.shell.AdbBackend
        if (on) {
            toast(tr("adb.tcp_wait"))
            val ok = b.enableLocalTcp()
            if (ok) ShellManager.adopt(b)
            toast(if (ok) tr("adb.tcp_on") else tr("adb.tcp_fail"))
        } else {
            b.disableLocalTcp()
            b.resetBackoff()
            b.connect(force = true)
        }
        refreshAdbLocal()
    }

    /**
     * Installs an APK of this app over adb/root ("pm install"). Installs from the shell are not
     * subject to Play Protect's block on sideloaded apps with an accessibility service, so this is
     * how the full edition (or any update) goes on. Only APKs of this very app are accepted.
     */
    fun installViaShell(uri: android.net.Uri) = viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
        val app = getApplication<Application>()
        if (!io.github.sergmudrea.pkill.BuildConfig.SELF_INSTALL) return@launch
        if (ShellManager.backend.value == null) {
            toast(tr("inst.need_adb"))
            return@launch
        }
        val dir = app.getExternalFilesDir(null) ?: run { toast(tr("inst.fail", "storage")); return@launch }
        val f = java.io.File(dir, "install.apk")
        val copied = runCatching {
            app.contentResolver.openInputStream(uri)!!.use { i -> f.outputStream().use { o -> i.copyTo(o) } }
        }.isSuccess
        if (!copied) { toast(tr("inst.fail", "copy")); return@launch }
        val info = runCatching { app.packageManager.getPackageArchiveInfo(f.absolutePath, 0) }.getOrNull()
        if (info?.packageName != app.packageName) {
            f.delete()
            toast(tr("inst.not_ours"))
            return@launch
        }
        io.github.sergmudrea.pkill.ActionLog.add("INSTALL", tr("inst.log", info.versionName ?: "?"))
        toast(tr("inst.going", info.versionName ?: "?"))
        Graph.settings.flush()
        kotlinx.coroutines.delay(1200)
        // The app is replaced and closed by Android while this runs; reopen it afterwards.
        val r = ShellManager.exec("pm install -r '${f.absolutePath}'", 120_000)
        toast(if (r.ok && r.out.contains("Success")) tr("inst.ok") else tr("inst.fail", (r.err + r.out).take(160)))
    }

    /** Storage / RAM screen over the tabs (null = closed; otherwise the sub-tab to open). */
    val storageOpen = MutableStateFlow<Int?>(null)

    fun dismissHint(id: String) = Graph.settings.update { it.copy(dismissedHints = it.dismissedHints + id) }

    fun onResume() {
        refreshChecks()
        refreshOwner()
        val access = NoRoot.hasUsageAccess(getApplication())
        val changed = access != _ui.value.usageAccess
        _ui.update { it.copy(usageAccess = access) }
        if (access && (changed || _ui.value.apps.isEmpty())) refreshApps()
    }

    /** Apps active or using the network in the last 24 h (no root needed). */
    fun refreshApps() {
        if (_ui.value.appsBusy || !_ui.value.usageAccess) return
        viewModelScope.launch {
            _ui.update { it.copy(appsBusy = true) }
            val list = withContext(Dispatchers.IO) {
                runCatching { NoRoot.apps(getApplication(), System.currentTimeMillis() - 24 * 3600_000L) }
                    .getOrDefault(emptyList())
            }
            _ui.update { it.copy(apps = list, appsBusy = false) }
        }
    }

    fun clearDns() = DnsLog.clear()

    val adbPairState = io.github.sergmudrea.pkill.shell.AdbPairing.state
    fun adbPaired() = io.github.sergmudrea.pkill.shell.AdbBackend.isPaired

    fun connectAdb() = viewModelScope.launch {
        toast(tr("vm.019"))
        val ok = withContext(Dispatchers.IO) { io.github.sergmudrea.pkill.shell.AdbBackend.connect(force = true) }
        if (ok) {
            io.github.sergmudrea.pkill.shell.ShellManager.adopt(io.github.sergmudrea.pkill.shell.AdbBackend)
            toast(tr("vm.020"))
            scan(false)
        } else {
            toast(tr("vm.021"))
        }
    }

    private val labels = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** Human-readable app name ("Telegram") for a package or process name; null if not an installed app. */
    fun appLabel(nameOrPkg: String): String? {
        val pkg = nameOrPkg.substringBefore(':')
        if (!pkg.contains('.')) return null
        val v = labels.getOrPut(pkg) {
            runCatching {
                val pm = getApplication<Application>().packageManager
                pm.getApplicationInfo(pkg, 0).loadLabel(pm).toString()
            }.getOrDefault("")
        }
        return v.takeIf { it.isNotBlank() && it != pkg }
    }

    private var launchables: List<Pair<String, String>>? = null

    /** Installed apps with an icon: (package, name), sorted by name. */
    fun launchableApps(): List<Pair<String, String>> = launchables ?: run {
        val pm = getApplication<Application>().packageManager
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        runCatching { pm.queryIntentActivities(i, 0) }.getOrDefault(emptyList())
            .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
            .distinctBy { it.first }
            .sortedBy { it.second.lowercase() }
            .also { launchables = it }
    }

    fun actionLogText(): String = io.github.sergmudrea.pkill.ActionLog.text()

    fun showActionLog() {
        _ui.update { it.copy(textDialog = tr("guide.014") to io.github.sergmudrea.pkill.ActionLog.text().takeLast(60_000)) }
    }

    fun clearActionLog() {
        io.github.sergmudrea.pkill.ActionLog.clear()
        toast(tr("vm.022"))
    }

    private val uidNames = HashMap<Int, String>()

    /** Package (or shared-uid) name for a uid, cached. */
    fun uidName(uid: Int): String = uidNames.getOrPut(uid) {
        when {
            uid == 0 -> "root"
            uid == 1000 -> "system"
            uid == 2000 -> "shell"
            else -> runCatching { getApplication<Application>().packageManager.getNameForUid(uid) }.getOrNull()
                ?: "uid $uid"
        }
    }

    fun refreshNet() {
        if (_ui.value.netBusy) return
        viewModelScope.launch {
            _ui.update { it.copy(netBusy = true) }
            val n = runCatching { scanner.scanNet(ShellManager.type == BackendType.ROOT) }.getOrNull()
            _ui.update { it.copy(net = n ?: it.net, netBusy = false) }
        }
    }

    fun capture(ips: List<String>, seconds: Int, toFile: Boolean) {
        if (_ui.value.capturing) return
        if (ShellManager.type != BackendType.ROOT) {
            toast(tr("vm.023"))
            return
        }
        viewModelScope.launch {
            _ui.update { it.copy(capturing = true) }
            toast(if (toFile) tr("vm.024", seconds) else tr("vm.025", seconds))
            val r = scanner.capture(ips, seconds, toFile)
            val text = (r.out.ifBlank { r.err }).trim().ifBlank { tr("vm.026") }
            _ui.update {
                it.copy(
                    capturing = false,
                    textDialog = (if (toFile) tr("vm.027") else tr("vm.028")) to text.takeLast(60_000),
                )
            }
        }
    }

    /** Shows an explanatory text dialog. */
    fun explain(title: String, text: String) = _ui.update { it.copy(textDialog = title to text) }

    fun closeDialog() = _ui.update { it.copy(textDialog = null) }

    fun showBootLog() = viewModelScope.launch {
        val r = ShellManager.exec(
            "D=/data/adb/pkill; echo \"== early start (module) ==\"; tail -n 400 \$D/boot.log 2>/dev/null || echo 'none: the module is not installed'; " +
                "echo; echo \"== events after boot ==\"; tail -n 300 \$D/events.log 2>/dev/null",
        )
        _ui.update { it.copy(textDialog = tr("vm.030") to (r.out.ifBlank { r.err.ifBlank { tr("enforcer.004") } }).takeLast(80_000)) }
    }

    private suspend fun checkModule() {
        if (ShellManager.type != BackendType.ROOT) return
        val r = ShellManager.exec("[ -d /data/adb/modules/pkilld ] && [ ! -f /data/adb/modules/pkilld/disable ] && echo yes")
        _ui.update { it.copy(moduleInstalled = r.out.trim() == "yes") }
    }

    private fun syncDeny() = viewModelScope.launch {
        if (ShellManager.type != BackendType.ROOT) return@launch
        Enforcer.syncBootDenyList(Graph.rules.rules.value.values.filter { it.policy == Policy.DENY }.map { it.key })
        io.github.sergmudrea.pkill.xposed.XposedStatus.sync(getApplication())
    }

    fun toast(msg: String) {
        _toast.tryEmit(msg)
    }

    private fun report(what: String, r: ShellResult) {
        val detail = r.err.trim().ifBlank { r.out.trim() }.take(160)
        io.github.sergmudrea.pkill.ActionLog.add("RESULT", tr("vm.031", what, r.code, detail))
        val why = when {
            r.code == -2 -> tr("vm.032")
            detail.isNotBlank() -> detail
            else -> tr("vm.033", r.code)
        }
        toast(if (r.ok) tr("vm.034", what) else tr("vm.035", what, why))
    }

    fun detect() = viewModelScope.launch {
        val t = ShellManager.detect(settings.value.backendPref)
        toast(tr("vm.036", t.label))
        scan(false)
        checkModule()
    }

    /** A quick refresh that the caller waits for (to compare before/after). */
    private suspend fun rescan() {
        val r = runCatching { scanner.scan(false) }.getOrNull() ?: return
        _ui.update { it.copy(procs = r.procs, events = r.events, net = r.net ?: it.net, lastScan = System.currentTimeMillis()) }
    }

    fun scan(deep: Boolean) {
        if (_ui.value.scanning) return
        viewModelScope.launch {
            _ui.update { it.copy(scanning = true, error = null) }
            val r = runCatching { scanner.scan(deep) }.getOrElse {
                io.github.sergmudrea.pkill.proc.ScanResult(emptyList(), emptyMap(), error = it.toString())
            }
            _ui.update {
                it.copy(
                    procs = r.procs, events = r.events, scanning = false, deep = r.deep,
                    hiddenCount = r.hiddenCount, error = r.error, lastScan = System.currentTimeMillis(),
                    net = r.net ?: it.net,
                )
            }
            if (deep) toast(tr("vm.037", r.hiddenCount, r.procs.count { it.suspicious }))
        }
    }

    suspend fun explain(p: ProcInfo): Explanation {
        val e = scanner.explain(p, _ui.value.procs.associateBy { it.pid }, _ui.value.events, _ui.value.net)
        // A row from the previous refresh whose process is gone: refresh so it does not linger as a phantom.
        if (!e.alive) scan(false)
        return e
    }

    /**
     * Without root Android forbids signalling other users' processes (adb/Shizuku run as "shell").
     * Then app processes are closed the system way instead: KILL → force-stop, TERM → am kill.
     */
    fun signal(p: ProcInfo, sig: Sig) = viewModelScope.launch {
        val root = ShellManager.type == BackendType.ROOT
        val ownable = p.uid == 2000 // processes of the adb shell user itself
        io.github.sergmudrea.pkill.ActionLog.add("UI", tr("vm.038", sig.ru, p.name, p.pid, p.uid, ShellManager.type))
        if (ShellManager.backend.value == null) {
            toast(tr("vm.039"))
            return@launch
        }
        if (root || ownable) {
            // Never signal a PID that may now belong to another process.
            if (!scanner.stillRunning(p.pid, p.name, p.kind == io.github.sergmudrea.pkill.proc.ProcKind.KERNEL)) {
                toast(tr("phantom.gone", p.name, p.pid))
                scan(false)
                return@launch
            }
            report("${sig.ru} → ${p.name}", Enforcer.signal(p.pid, sig))
        } else {
            val pkg = p.pkg
            when {
                pkg != null && (sig == Sig.KILL || sig == Sig.TERM) -> {
                    val r = if (sig == Sig.KILL) Enforcer.forceStop(pkg) else ShellManager.exec("am kill $pkg")
                    report(if (sig == Sig.KILL) tr("vm.040", pkg) else tr("vm.041", pkg), r)
                }
                sig == Sig.STOP || sig == Sig.CONT -> toast(tr("vm.042"))
                else -> toast(tr("vm.043", p.uid))
            }
        }
        if (sig == Sig.KILL || sig == Sig.TERM) {
            kotlinx.coroutines.delay(3000)
            rescan()
            // Same app back under a new PID: Android restarted it. Say so instead of leaving a "phantom".
            val pkg = p.pkg
            val again = _ui.value.procs.firstOrNull { it.name == p.name && it.pid != p.pid }
            if (pkg != null && again != null) {
                Graph.settings.update { it.copy(respawners = it.respawners + pkg) }
                explainRespawn(0, 0, listOf(pkg))
            }
        }
    }

    fun forceStop(pkg: String) = viewModelScope.launch {
        io.github.sergmudrea.pkill.ActionLog.add("UI", tr("vm.044", pkg))
        report("force-stop $pkg", Enforcer.forceStop(pkg))
        scan(false)
    }

    fun setAppEnabled(pkg: String, enabled: Boolean) = viewModelScope.launch {
        report(if (enabled) tr("vm.045", pkg) else tr("vm.046", pkg), Enforcer.setAppEnabled(pkg, enabled))
    }

    fun setRule(key: String, policy: Policy?) {
        val k = key.trim()
        io.github.sergmudrea.pkill.ActionLog.add("UI", tr("vm.048", k, policy?.name ?: tr("vm.047")))
        if (!Names.safe(k)) {
            toast(tr("vm.049", k))
            return
        }
        if (policy == null) {
            val old = Graph.rules.get(k)
            Graph.rules.remove(k)
            if (old?.harden == true) viewModelScope.launch { Enforcer.harden(k, false) }
        } else {
            val harden = Graph.rules.get(k)?.harden ?: false
            Graph.rules.put(Rule(k, policy, harden))
            if (harden) viewModelScope.launch { Enforcer.harden(k, policy == Policy.DENY) }
        }
        syncDeny()
    }

    fun setHarden(key: String, on: Boolean) {
        val r = Graph.rules.get(key) ?: return
        Graph.rules.put(r.copy(harden = on))
        if (key.contains('.')) viewModelScope.launch {
            val apply = on && r.policy == Policy.DENY
            val res = Enforcer.harden(key, apply)
            when {
                on && !apply -> toast(tr("vm.050", r.policy.ru))
                else -> report(if (apply) tr("vm.051", key) else tr("vm.052", key), res)
            }
        }
    }

    fun updateSettings(f: (SettingsState) -> SettingsState) {
        val before = settings.value
        Graph.settings.update(f)
        val now = settings.value
        if (now.backendPref != before.backendPref) detect()
        if (now.journalMax < before.journalMax) Graph.events.trim()
    }

    fun clearLog() = Graph.events.clear()

    // ---------------------------------------------------------------- language
    private val _languages = MutableStateFlow(io.github.sergmudrea.pkill.I18n.languages(getApplication()))
    val languages: StateFlow<List<io.github.sergmudrea.pkill.I18n.Language>> = _languages

    /** Code of the language whose texts are on screen right now. */
    val activeLanguage: String get() = io.github.sergmudrea.pkill.I18n.code

    fun missingKeys(code: String) = io.github.sergmudrea.pkill.I18n.missing(getApplication(), code)

    /** Saves the choice; the screen asks to restart so every text switches. */
    fun setLanguage(code: String) {
        io.github.sergmudrea.pkill.ActionLog.add("UI", "language: $code")
        Graph.settings.update { it.copy(language = code) }
    }

    fun languageImported(lang: io.github.sergmudrea.pkill.I18n.Language) {
        _languages.value = io.github.sergmudrea.pkill.I18n.languages(getApplication())
        toast(tr("lang.imported", lang.name, lang.keys))
    }

    fun removeTranslation(code: String) {
        io.github.sergmudrea.pkill.I18n.remove(getApplication(), code)
        if (Graph.settings.state.value.language == code) Graph.settings.update { it.copy(language = io.github.sergmudrea.pkill.I18n.MAIN) }
        _languages.value = io.github.sergmudrea.pkill.I18n.languages(getApplication())
    }

    fun setMonitor(on: Boolean) {
        io.github.sergmudrea.pkill.ActionLog.add("UI", tr("vm.055", if (on) tr("vm.053") else tr("vm.054")))
        Graph.settings.update { it.copy(monitorEnabled = on) }
        if (on) startMonitor() else getApplication<Application>().stopService(Intent(getApplication(), MonitorService::class.java))
    }

    private fun startMonitor() {
        val app = getApplication<Application>()
        ContextCompat.startForegroundService(app, Intent(app, MonitorService::class.java))
    }
}

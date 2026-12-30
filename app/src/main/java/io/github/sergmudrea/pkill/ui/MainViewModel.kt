package io.github.sergmudrea.pkill.ui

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
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One app that "Очистить память" would close. */
data class CleanTarget(val pkg: String, val label: String, val memKb: Long, val procs: Int)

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
            toast("Нужен доступ adb: встроенный adb, Shizuku или root")
            return@launch
        }
        val app = getApplication<Application>()
        val r = io.github.sergmudrea.pkill.admin.DeviceOwner.becomeOwner(app)
        refreshOwner()
        if (_ui.value.owner) {
            io.github.sergmudrea.pkill.admin.DeviceOwner.setLogging(app, true)
            refreshOwner()
            toast("android-pkill — владелец устройства. Системные журналы включены. Можно вернуть аккаунты.")
        } else {
            val msg = r.out.ifBlank { r.err }.trim()
            _ui.update {
                it.copy(
                    textDialog = "Не получилось назначить" to (
                        msg + "\n\nЕсли написано про accounts — удали все аккаунты в Настройки → Учётные записи " +
                            "и попробуй снова. Если «already has a device owner» — на телефоне уже есть корпоративное управление."
                        ),
                )
            }
        }
    }

    fun releaseOwner() {
        val ok = io.github.sergmudrea.pkill.admin.DeviceOwner.release(getApplication())
        refreshOwner()
        toast(if (ok) "Режим владельца снят" else "Не удалось снять режим")
    }

    fun setOwnerLogging(on: Boolean) {
        io.github.sergmudrea.pkill.admin.DeviceOwner.setLogging(getApplication(), on)
        refreshOwner()
    }

    fun suspendApp(pkg: String, on: Boolean) {
        val ok = io.github.sergmudrea.pkill.admin.DeviceOwner.suspend(getApplication(), pkg, on)
        toast(if (!ok) "Не удалось (системные приложения приостановить нельзя)" else if (on) "$pkg приостановлено: запустить нельзя" else "$pkg снова доступно")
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
        _ui.update { it.copy(textDialog = "Диагностика" to text) }
    }

    fun finishOnboarding() = Graph.settings.update { it.copy(onboarded = true) }
    fun restartOnboarding() = Graph.settings.update { it.copy(onboarded = false) }

    fun resetSettings() {
        Graph.settings.reset(keepAccess = true)
        toast("Настройки сброшены")
    }

    fun forgetAdb() {
        io.github.sergmudrea.pkill.shell.AdbBackend.forget()
        toast("Сопряжение забыто")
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
        toast("$pkg добавлено в «не трогать»")
    }

    fun removeKeep(pkg: String) = Graph.settings.update { it.copy(cleanKeep = it.cleanKeep - pkg) }

    private fun labelOf(pkg: String): String = runCatching {
        val pm = getApplication<Application>().packageManager
        pm.getApplicationInfo(pkg, 0).loadLabel(pm).toString()
    }.getOrDefault(pkg)

    /** What "Очистить память" would close: every user app except essentials and the keep-list. */
    fun prepareClean() = viewModelScope.launch {
        if (ShellManager.backend.value == null && android.os.Build.VERSION.SDK_INT >= 34) {
            toast("Без доступа Android 14+ не даёт закрывать чужие приложения. Подключи встроенный adb (Настройки → 1)")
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
                    .map { (pkg, ps) -> CleanTarget(pkg, labelOf(pkg), ps.sumOf { it.rssKb }, ps.size) }
                    .sortedByDescending { it.memKb }
                    .toList()
            } else {
                // No access: apps used in the last 24 h (usage access), closed with the public API.
                _ui.value.apps.filter { it.pkg.contains('.') && !it.pkg.contains(' ') && !keep(it.pkg) }
                    .map { CleanTarget(it.pkg, it.label, 0, 0) }
            }
        }
        if (plan.isEmpty()) toast("Нечего закрывать: работают только основные и те, что в «не трогать»")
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

    fun clean(pkgs: List<String>) = viewModelScope.launch {
        io.github.sergmudrea.pkill.ActionLog.add("UI", "очистка памяти: ${pkgs.size} приложений: ${pkgs.joinToString().take(400)}")
        _ui.update { it.copy(cleanPlan = null, cleaning = true) }
        val app = getApplication<Application>()
        val before = _ui.value.procs.sumOf { it.rssKb }
        if (ShellManager.backend.value != null) {
            val script = buildString {
                pkgs.filter { Names.safe(it) }.forEach { append("am force-stop $it\n") }
                if (settings.value.cleanKillAll) append("am kill-all\n")
            }
            ShellManager.exec(script, 60_000)
            kotlinx.coroutines.delay(1500)
            val r = scanner.scan(false)
            _ui.update { it.copy(procs = r.procs, events = r.events, net = r.net ?: it.net) }
            val freed = (before - r.procs.sumOf { it.rssKb }).coerceAtLeast(0)
            toast("Закрыто приложений: ${pkgs.size}. Освободилось ≈ ${io.github.sergmudrea.pkill.proc.fmtBytes(freed * 1024)}")
        } else {
            val am = app.getSystemService(android.app.ActivityManager::class.java)
            pkgs.forEach { p -> runCatching { am.killBackgroundProcesses(p) } }
            toast(
                if (android.os.Build.VERSION.SDK_INT >= 34) "Без доступа Android 14+ не даёт закрывать чужие приложения — настрой встроенный adb"
                else "Отправлено закрытие фоновых процессов: ${pkgs.size}",
            )
        }
        _ui.update { it.copy(cleaning = false) }
    }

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
        toast("Подключаюсь к встроенному adb…")
        val ok = withContext(Dispatchers.IO) { io.github.sergmudrea.pkill.shell.AdbBackend.connect() }
        if (ok) {
            io.github.sergmudrea.pkill.shell.ShellManager.adopt(io.github.sergmudrea.pkill.shell.AdbBackend)
            toast("Встроенный adb подключён")
            scan(false)
        } else {
            toast("Не подключилось: включи «Отладку по Wi-Fi» (нужен Wi-Fi) или сделай сопряжение")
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
        _ui.update { it.copy(textDialog = "Журнал действий" to io.github.sergmudrea.pkill.ActionLog.text().takeLast(60_000)) }
    }

    fun clearActionLog() {
        io.github.sergmudrea.pkill.ActionLog.clear()
        toast("Журнал действий очищен")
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
            toast("Захват пакетов нужен root и tcpdump на телефоне")
            return
        }
        viewModelScope.launch {
            _ui.update { it.copy(capturing = true) }
            toast(if (toFile) "Пишу pcap $seconds с…" else "Слушаю пакеты $seconds с…")
            val r = scanner.capture(ips, seconds, toFile)
            val text = (r.out.ifBlank { r.err }).trim().ifBlank { "пакетов не поймано" }
            _ui.update {
                it.copy(
                    capturing = false,
                    textDialog = (if (toFile) "Файл pcap (открыть в Wireshark)" else "Пакеты: время, откуда → куда, протокол, длина") to text.takeLast(60_000),
                )
            }
        }
    }

    /** Shows an explanatory text dialog. */
    fun explain(title: String, text: String) = _ui.update { it.copy(textDialog = title to text) }

    fun closeDialog() = _ui.update { it.copy(textDialog = null) }

    fun showBootLog() = viewModelScope.launch {
        val r = ShellManager.exec(
            "D=/data/adb/pkill; echo \"== ранний старт (модуль) ==\"; tail -n 400 \$D/boot.log 2>/dev/null || echo 'нет — модуль не установлен'; " +
                "echo; echo \"== события после загрузки ==\"; tail -n 300 \$D/events.log 2>/dev/null",
        )
        _ui.update { it.copy(textDialog = "Журнал загрузки" to (r.out.ifBlank { r.err.ifBlank { "нужен root" } }).takeLast(80_000)) }
    }

    private suspend fun checkModule() {
        if (ShellManager.type != BackendType.ROOT) return
        val r = ShellManager.exec("[ -d /data/adb/modules/pkilld ] && [ ! -f /data/adb/modules/pkilld/disable ] && echo yes")
        _ui.update { it.copy(moduleInstalled = r.out.trim() == "yes") }
    }

    private fun syncDeny() = viewModelScope.launch {
        if (ShellManager.type != BackendType.ROOT) return@launch
        Enforcer.syncBootDenyList(Graph.rules.rules.value.values.filter { it.policy == Policy.DENY }.map { it.key })
    }

    fun toast(msg: String) {
        _toast.tryEmit(msg)
    }

    private fun report(what: String, r: ShellResult) {
        val detail = r.err.trim().ifBlank { r.out.trim() }.take(160)
        io.github.sergmudrea.pkill.ActionLog.add("RESULT", "$what → код ${r.code} ${detail}")
        val why = when {
            r.code == -2 -> "нет ответа вовремя (попробуй ещё раз)"
            detail.isNotBlank() -> detail
            else -> "код ${r.code}"
        }
        toast(if (r.ok) "$what: готово" else "$what: не получилось — $why")
    }

    fun detect() = viewModelScope.launch {
        val t = ShellManager.detect(settings.value.backendPref)
        toast("Доступ: ${t.label}")
        scan(false)
        checkModule()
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
            if (deep) toast("Глубокое сканирование: скрытых ${r.hiddenCount}, подозрительных ${r.procs.count { it.suspicious }}")
        }
    }

    suspend fun explain(p: ProcInfo): Explanation =
        scanner.explain(p, _ui.value.procs.associateBy { it.pid }, _ui.value.events, _ui.value.net)

    /**
     * Without root Android forbids signalling other users' processes (adb/Shizuku run as "shell").
     * Then app processes are closed the system way instead: KILL → force-stop, TERM → am kill.
     */
    fun signal(p: ProcInfo, sig: Sig) = viewModelScope.launch {
        val root = ShellManager.type == BackendType.ROOT
        val ownable = p.uid == 2000 // processes of the adb shell user itself
        io.github.sergmudrea.pkill.ActionLog.add("UI", "кнопка ${sig.ru} → ${p.name} pid=${p.pid} uid=${p.uid} доступ=${ShellManager.type}")
        if (ShellManager.backend.value == null) {
            toast("Нет доступа: настрой root или встроенный adb (Настройки → 1)")
            return@launch
        }
        if (root || ownable) {
            report("${sig.ru} → ${p.name}", Enforcer.signal(p.pid, sig))
        } else {
            val pkg = p.pkg
            when {
                pkg != null && (sig == Sig.KILL || sig == Sig.TERM) -> {
                    val r = if (sig == Sig.KILL) Enforcer.forceStop(pkg) else ShellManager.exec("am kill $pkg")
                    report(if (sig == Sig.KILL) "Закрыто приложение $pkg" else "Выгружено из фона $pkg", r)
                }
                sig == Sig.STOP || sig == Sig.CONT -> toast("Заморозка процесса работает только с root")
                else -> toast("Это системный процесс (uid ${p.uid}): без root его закрыть нельзя")
            }
        }
        if (sig == Sig.KILL || sig == Sig.TERM) {
            kotlinx.coroutines.delay(800)
            scan(false)
        }
    }

    fun forceStop(pkg: String) = viewModelScope.launch {
        io.github.sergmudrea.pkill.ActionLog.add("UI", "кнопка Force-stop → $pkg")
        report("force-stop $pkg", Enforcer.forceStop(pkg))
        scan(false)
    }

    fun setAppEnabled(pkg: String, enabled: Boolean) = viewModelScope.launch {
        report(if (enabled) "Включено $pkg" else "Отключено $pkg", Enforcer.setAppEnabled(pkg, enabled))
    }

    fun setRule(key: String, policy: Policy?) {
        val k = key.trim()
        io.github.sergmudrea.pkill.ActionLog.add("UI", "правило $k → ${policy?.name ?: "удалено"}")
        if (!Names.safe(k)) {
            toast("Недопустимое имя: «$k»")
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
                on && !apply -> toast("«Жёстко» включится, когда правило будет «запрещать» (сейчас: ${r.policy.ru})")
                else -> report(if (apply) "Фон и автозапуск запрещены для $key" else "Фон снова разрешён для $key", res)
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

    fun setMonitor(on: Boolean) {
        io.github.sergmudrea.pkill.ActionLog.add("UI", "монитор ${if (on) "вкл" else "выкл"}")
        Graph.settings.update { it.copy(monitorEnabled = on) }
        if (on) startMonitor() else getApplication<Application>().stopService(Intent(getApplication(), MonitorService::class.java))
    }

    private fun startMonitor() {
        val app = getApplication<Application>()
        ContextCompat.startForegroundService(app, Intent(app, MonitorService::class.java))
    }
}

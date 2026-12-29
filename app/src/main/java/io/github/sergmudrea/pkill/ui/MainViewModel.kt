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
import io.github.sergmudrea.pkill.proc.Explanation
import io.github.sergmudrea.pkill.proc.Names
import io.github.sergmudrea.pkill.proc.ProcInfo
import io.github.sergmudrea.pkill.proc.ProcScanner
import io.github.sergmudrea.pkill.proc.StartEvent
import io.github.sergmudrea.pkill.rules.Policy
import io.github.sergmudrea.pkill.rules.Rule
import io.github.sergmudrea.pkill.rules.SettingsState
import io.github.sergmudrea.pkill.shell.ShellManager
import io.github.sergmudrea.pkill.shell.ShellResult
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class UiState(
    val procs: List<ProcInfo> = emptyList(),
    val events: Map<Int, StartEvent> = emptyMap(),
    val scanning: Boolean = false,
    val deep: Boolean = false,
    val hiddenCount: Int = 0,
    val error: String? = null,
    val lastScan: Long = 0,
)

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val scanner = ProcScanner(app)
    private val _ui = MutableStateFlow(UiState())
    val ui = _ui.asStateFlow()

    val backend = ShellManager.backend
    val settings = Graph.settings.state
    val rules = Graph.rules.rules
    val log = Graph.events.items

    private val _toast = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val toast = _toast.asSharedFlow()

    init {
        viewModelScope.launch {
            ShellManager.detect(settings.value.backendPref)
            scan(false)
            if (settings.value.monitorEnabled) startMonitor()
        }
    }

    fun toast(msg: String) {
        _toast.tryEmit(msg)
    }

    private fun report(what: String, r: ShellResult) =
        toast(if (r.ok) "$what: готово" else "$what: ошибка ${r.code} ${r.err.trim().take(160)}")

    fun detect() = viewModelScope.launch {
        val t = ShellManager.detect(settings.value.backendPref)
        toast("Доступ: ${t.label}")
        scan(false)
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
                )
            }
            if (deep) toast("Глубокое сканирование: скрытых ${r.hiddenCount}, подозрительных ${r.procs.count { it.suspicious }}")
        }
    }

    suspend fun explain(p: ProcInfo): Explanation =
        scanner.explain(p, _ui.value.procs.associateBy { it.pid }, _ui.value.events)

    fun signal(p: ProcInfo, sig: Sig) = viewModelScope.launch {
        report("${sig.ru} → ${p.name}", Enforcer.signal(p.pid, sig))
        if (sig == Sig.KILL || sig == Sig.TERM) scan(false)
    }

    fun forceStop(pkg: String) = viewModelScope.launch {
        report("force-stop $pkg", Enforcer.forceStop(pkg))
        scan(false)
    }

    fun setAppEnabled(pkg: String, enabled: Boolean) = viewModelScope.launch {
        report(if (enabled) "Включено $pkg" else "Отключено $pkg", Enforcer.setAppEnabled(pkg, enabled))
    }

    fun setRule(key: String, policy: Policy?) {
        val k = key.trim()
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
    }

    fun setHarden(key: String, on: Boolean) {
        val r = Graph.rules.get(key) ?: return
        Graph.rules.put(r.copy(harden = on))
        if (key.contains('.')) viewModelScope.launch {
            report(if (on) "Фон запрещён для $key" else "Фон разрешён для $key", Enforcer.harden(key, on && r.policy == Policy.DENY))
        }
    }

    fun updateSettings(f: (SettingsState) -> SettingsState) {
        val before = settings.value.backendPref
        Graph.settings.update(f)
        if (settings.value.backendPref != before) detect()
    }

    fun clearLog() = Graph.events.clear()

    fun setMonitor(on: Boolean) {
        Graph.settings.update { it.copy(monitorEnabled = on) }
        if (on) startMonitor() else getApplication<Application>().stopService(Intent(getApplication(), MonitorService::class.java))
    }

    private fun startMonitor() {
        val app = getApplication<Application>()
        ContextCompat.startForegroundService(app, Intent(app, MonitorService::class.java))
    }
}

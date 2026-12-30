@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.sergmudrea.pkill.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.FilterChip
import io.github.sergmudrea.pkill.proc.EventParser
import io.github.sergmudrea.pkill.rules.LoggedEvent
import io.github.sergmudrea.pkill.rules.Policy
import io.github.sergmudrea.pkill.shell.BackendPref
import io.github.sergmudrea.pkill.shell.ShizukuBackend
import kotlin.math.roundToInt

private enum class EvFilter(val ru: String, val tags: Set<String>?) {
    ALL("всё", null),
    STARTS("запуски", setOf("am_proc_start", "native", "u_fgs_start", "u_fgs_stop", "sec_proc_start", "sec_adb")),
    DEATHS("смерти/краши", setOf("am_proc_died", "am_kill", "am_crash", "am_anr", "am_low_memory")),
    UI("экраны/уведомления", setOf(
        "am_on_resume_called", "wm_on_resume_called", "screen_toggled", "notification_enqueue",
        "u_open", "u_screen_on", "u_screen_off", "u_lock", "u_unlock", "u_boot", "u_shutdown",
    )),
    NET("сеть/DNS", setOf("net", "dns")),
    DECISIONS("решения", emptySet()),
}

@Composable
fun EventsScreen(vm: MainViewModel) {
    val items by vm.log.collectAsStateWithLifecycle()
    val rules by vm.rules.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    var selected by remember { mutableStateOf<LoggedEvent?>(null) }
    var filter by rememberSaveable { mutableStateOf(EvFilter.ALL) }
    val shown = remember(items, filter) {
        val f = filter
        val tags = f.tags
        when {
            f == EvFilter.DECISIONS -> items.filter { it.policy != null }
            tags == null -> items
            else -> items.filter { it.ev.tag in tags }
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                when {
                    !settings.monitorEnabled -> "Монитор выключен — включи переключатель вверху"
                    settings.passive -> "Пассивный режим: только слушаю · ${items.size}"
                    else -> "Активный режим: применяю правила · ${items.size}"
                },
                Modifier.weight(1f),
                style = MaterialTheme.typography.labelLarge,
            )
            TextButton(onClick = { vm.showBootLog() }) { Text("Загрузка") }
            TextButton(onClick = { vm.clearLog() }) { Text("Очистить") }
        }
        Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            EvFilter.entries.forEach { f -> FilterChip(selected = filter == f, onClick = { filter = f }, label = { Text(f.ru) }) }
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(shown) { e ->
                val isStart = e.ev.tag == "am_proc_start"
                ListItem(
                    headlineContent = { Text("${fmtTime(e.ev.timeMs)}  ${EventParser.ru(e.ev.tag)}: ${e.ev.process}", maxLines = 2) },
                    supportingContent = {
                        Text(
                            buildString {
                                if (isStart) append("${e.ev.type}: ") 
                                append(e.ev.component.ifBlank { "—" })
                                if (e.policy != null || isStart) append("\n→ ${e.policy?.ru ?: "—"}: ${e.action} (${e.reason})")
                                if (e.ev.pid > 0) append(" · PID ${e.ev.pid}")
                            },
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 4,
                            color = when (e.policy) {
                                Policy.DENY -> MaterialTheme.colorScheme.error
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    },
                    modifier = Modifier.clickable(enabled = e.ev.pkg.contains('.') || e.ev.tag == "native") { selected = e },
                )
                HorizontalDivider()
            }
        }
    }

    selected?.let { e ->
        val key = e.ev.pkg
        AlertDialog(
            onDismissRequest = { selected = null },
            title = { Text(key) },
            text = {
                Column {
                    Text("Что делать при следующих запусках?", style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.size(8.dp))
                    PolicyChips(rules[key]?.policy, allowNone = true) { vm.setRule(key, it) }
                }
            },
            confirmButton = { TextButton(onClick = { selected = null }) { Text("Готово") } },
        )
    }
}

@Composable
fun RulesScreen(vm: MainViewModel) {
    val rules by vm.rules.collectAsStateWithLifecycle()
    var newKey by rememberSaveable { mutableStateOf("") }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = newKey, onValueChange = { newKey = it.trim() },
                label = { Text("пакет, процесс или бинарь") },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            Button(onClick = { vm.setRule(newKey, Policy.ASK); newKey = "" }, enabled = newKey.isNotBlank()) {
                Text("Добавить")
            }
        }
        Text(
            "Пакет (com.foo) — все его процессы; com.foo:push — один процесс; имя без точки — нативный бинарь (только root).",
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 12.dp),
        )
        LazyColumn(Modifier.fillMaxSize()) {
            items(rules.values.sortedBy { it.key }, key = { it.key }) { r ->
                Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(r.key, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                        IconButton(onClick = { vm.setRule(r.key, null) }) { Icon(Icons.Default.Delete, "удалить") }
                    }
                    PolicyChips(r.policy, allowNone = false) { vm.setRule(r.key, it) }
                    if (r.key.contains('.')) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Switch(checked = r.harden, onCheckedChange = { vm.setHarden(r.key, it) })
                            Text("  жёстко: без фона и автозапуска", style = MaterialTheme.typography.bodySmall)
                            Spacer(Modifier.weight(1f))
                            TextButton(onClick = { vm.setAppEnabled(r.key, true) }) { Text("pm enable") }
                        }
                    }
                }
                HorizontalDivider()
            }
        }
    }
}

@Composable
fun SettingsScreen(vm: MainViewModel, actions: UiActions) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val backend by vm.backend.collectAsStateWithLifecycle()
    val ui by vm.ui.collectAsStateWithLifecycle()

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Text("Доступ", style = MaterialTheme.typography.titleMedium)
        Text("Сейчас: ${backend?.type?.label ?: "нет доступа"}", style = MaterialTheme.typography.bodyMedium)
        BackendPref.entries.forEach { b ->
            Row(Modifier.fillMaxWidth().clickable { vm.updateSettings { it.copy(backendPref = b) } }, verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = s.backendPref == b, onClick = { vm.updateSettings { it.copy(backendPref = b) } })
                Text(
                    when (b) {
                        BackendPref.AUTO -> "Авто: root → Shizuku → встроенный adb"
                        BackendPref.ROOT -> "Только root (Magisk / KernelSU / APatch)"
                        BackendPref.SHIZUKU -> "Только Shizuku (без root, через adb)"
                        BackendPref.ADB -> "Только встроенный adb (без root и без Shizuku)"
                    },
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { vm.detect() }) { Text("Проверить доступ") }
            OutlinedButton(onClick = actions.requestShizuku) {
                Text(if (ShizukuBackend.binderAlive()) "Разрешить Shizuku" else "Shizuku не запущен")
            }
        }

        Spacer(Modifier.size(16.dp))
        Text("Встроенный adb (вместо Shizuku)", style = MaterialTheme.typography.titleMedium)
        val pairState by vm.adbPairState.collectAsStateWithLifecycle()
        Text(
            when {
                backend?.type == io.github.sergmudrea.pkill.shell.BackendType.ADB -> "✓ Подключено. После перезагрузки включится и подключится само (нужен Wi-Fi)."
                vm.adbPaired() -> "Сопряжено. Нажми «Подключиться», если доступ не появился сам."
                else -> "Один раз сопрягаешься — дальше программа сама включает «Отладку по Wi-Fi» и подключается при каждом старте телефона. Shizuku не нужен."
            },
            style = MaterialTheme.typography.bodySmall,
        )
        if (pairState.isNotBlank()) Text(pairState, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = actions.startAdbPairing) { Text("Сопряжение") }
            OutlinedButton(onClick = { vm.connectAdb() }) { Text("Подключиться") }
        }
        Text(
            "1) Нажми «Сопряжение» — откроются Параметры разработчика (если их нет: Сведения о телефоне → " +
                "Сведения о ПО → 7 раз «Номер сборки»). 2) Включи «Отладка по Wi-Fi» → «Сопряжение по коду». " +
                "3) Опусти шторку и введи 6 цифр в уведомление android-pkill. Готово.",
            style = MaterialTheme.typography.bodySmall,
        )

        Spacer(Modifier.size(16.dp))
        Text("Без root", style = MaterialTheme.typography.titleMedium)
        Text(
            if (ui.usageAccess) "✓ Доступ к истории использования выдан: приложения, время на экране, трафик, события"
            else "Доступ к истории использования не выдан",
            style = MaterialTheme.typography.bodyMedium,
        )
        if (!ui.usageAccess) OutlinedButton(onClick = actions.openUsageAccess) { Text("Выдать доступ") }
        val dnsOn by vm.dnsVpnRunning.collectAsStateWithLifecycle()
        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(checked = dnsOn, onCheckedChange = { if (it) actions.startDnsVpn() else actions.stopDnsVpn() })
            Text("  DNS-журнал через локальный VPN (какое приложение к какому домену)", style = MaterialTheme.typography.bodyMedium)
        }
        Text(
            "Полный захват пакетов без root — через бесплатное приложение PCAPdroid: кнопка «Пакеты» у приложения.",
            style = MaterialTheme.typography.bodySmall,
        )

        Spacer(Modifier.size(16.dp))
        Text("Режим монитора", style = MaterialTheme.typography.titleMedium)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(checked = s.passive, onCheckedChange = { v -> vm.updateSettings { it.copy(passive = v) } })
            Text(
                if (s.passive) "  Пассивный: только слушаю и пишу журнал" else "  Активный: применяю правила (убиваю/спрашиваю)",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(checked = s.netLog, onCheckedChange = { v -> vm.updateSettings { it.copy(netLog = v) } })
            Text("  Писать в журнал новые сетевые соединения (опрос раз в 20 с)", style = MaterialTheme.typography.bodyMedium)
        }
        Text(
            "Монитор стартует сам после включения телефона — ещё до разблокировки экрана (Direct Boot). " +
                "Один процесс logcat, без опроса: почти не ест батарею и память.",
            style = MaterialTheme.typography.bodySmall,
        )

        Spacer(Modifier.size(16.dp))
        Text("Модуль раннего старта (root)", style = MaterialTheme.typography.titleMedium)
        Text(
            when (ui.moduleInstalled) {
                true -> "Установлен: стартует до zygote, пишет журнал загрузки и убивает запрещённое с самого начала."
                false -> "Не установлен. Скачай android-pkill-magisk.zip из Releases и поставь в Magisk / KernelSU / APatch. " +
                    "Тогда наблюдение начинается раньше самого Android (стадия post-fs-data)."
                null -> "Проверка возможна только с root."
            },
            style = MaterialTheme.typography.bodySmall,
        )
        OutlinedButton(onClick = { vm.showBootLog() }) { Text("Журнал загрузки") }

        Spacer(Modifier.size(16.dp))
        Text("Приложения без правила", style = MaterialTheme.typography.titleMedium)
        PolicyChips(s.defaultPolicy, allowNone = false) { p -> if (p != null) vm.updateSettings { it.copy(defaultPolicy = p) } }
        Text(
            "«Запускать автоматом» = режим обучения: всё пишется в журнал, ты потом раздаёшь правила. " +
                "«Спрашивать» = каждое новое приложение ждёт твоего решения.",
            style = MaterialTheme.typography.bodySmall,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(checked = s.protectSystem, onCheckedChange = { v -> vm.updateSettings { it.copy(protectSystem = v) } })
            Text("  Не трогать системные uid (<10000) без явного правила", style = MaterialTheme.typography.bodyMedium)
        }

        Spacer(Modifier.size(16.dp))
        Text("Запрос «спрашивать»", style = MaterialTheme.typography.titleMedium)
        Text("Ждать ответа: ${s.askTimeoutSec} с", style = MaterialTheme.typography.bodyMedium)
        Slider(
            value = s.askTimeoutSec.toFloat(),
            onValueChange = { v -> vm.updateSettings { it.copy(askTimeoutSec = v.roundToInt()) } },
            valueRange = 10f..120f,
        )
        Text("Если нет ответа:", style = MaterialTheme.typography.bodyMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(Policy.DENY, Policy.ALLOW).forEach { p ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = s.askFallback == p, onClick = { vm.updateSettings { it.copy(askFallback = p) } })
                    Text(if (p == Policy.DENY) "запретить" else "разрешить")
                }
            }
        }

        Spacer(Modifier.size(16.dp))
        DeviceOwnerSection(vm)

        Spacer(Modifier.size(16.dp))
        Text("Как это работает", style = MaterialTheme.typography.titleMedium)
        Text(
            "• Список: ps + /proc + dumpsys activity lru. «Вскрыть» сравнивает три вида таблицы процессов " +
                "(ps, readdir /proc, перебор PID) — так находятся процессы, спрятанные руткитом, " +
                "плюс бесфайловые (memfd), удалённые и запущенные из /data/local/tmp бинари.\n" +
                "• «Кто запустил»: цепочка родителей, событие am_proc_start (activity/service/broadcast/provider " +
                "и компонент), кто привязан к его сервисам, какие broadcast'ы его будили.\n" +
                "• Монитор читает am_proc_start в реальном времени. С root новый процесс замораживается " +
                "SIGSTOP до твоего решения; с Shizuku — останавливается, а «разрешить» пропускает следующий запуск.\n" +
                "• Ограничение: запуск ловится в момент старта, а не до него. Предотвращать до старта может " +
                "только модуль LSPosed (в планах).",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}


@Composable
private fun DeviceOwnerSection(vm: MainViewModel) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    var expanded by rememberSaveable { mutableStateOf(false) }
    var confirmSet by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }

    Row(
        Modifier.fillMaxWidth().clickable { expanded = !expanded },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "Дополнительно: владелец устройства " + if (ui.owner) "✓" else "",
            Modifier.weight(1f),
            style = MaterialTheme.typography.titleMedium,
        )
        Text(if (expanded) "▲" else "▼")
    }
    if (!expanded) return
    Text(
        "Режим корпоративных приложений (MDM). Без root даёт системные журналы Android: каждый запуск " +
            "процесса (с хешем APK), каждую команду adb, каждый DNS-запрос и каждое соединение всех приложений; " +
            "а также полную приостановку приложения — его нельзя запустить вообще.",
        style = MaterialTheme.typography.bodySmall,
    )
    if (ui.owner) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(checked = ui.ownerLogging, onCheckedChange = { vm.setOwnerLogging(it) })
            Text("  Системные журналы: процессы и сеть", style = MaterialTheme.typography.bodyMedium)
        }
        Text(
            "Android отдаёт журналы пачками (сеть — по мере накопления, процессы — примерно раз в пару часов " +
                "или при заполнении буфера), они появятся во вкладке «Журнал».",
            style = MaterialTheme.typography.bodySmall,
        )
        TextButton(onClick = { confirmClear = true }) { Text("Снять «владельца устройства»") }
    } else {
        Text(
            "Как включить: нужен доступ adb (встроенный adb, Shizuku или root). Android разрешает назначить " +
                "владельца, только когда на телефоне нет ни одного аккаунта: в Настройки → Учётные записи временно " +
                "удали Google, Samsung и остальные, нажми «Назначить», потом добавь аккаунты обратно.",
            style = MaterialTheme.typography.bodySmall,
        )
        OutlinedButton(onClick = { confirmSet = true }) { Text("Назначить владельцем устройства") }
    }

    if (confirmSet) {
        AlertDialog(
            onDismissRequest = { confirmSet = false },
            title = { Text("Назначить android-pkill владельцем устройства?") },
            text = {
                Text(
                    "• Сначала удали все аккаунты (Google, Samsung и др.), иначе Android откажет.\n" +
                        "• Снять режим можно здесь же кнопкой «Снять» или сбросом к заводским настройкам.\n" +
                        "• Пока режим включён, android-pkill нельзя удалить обычным способом — сначала «Снять».\n" +
                        "• Knox не срабатывает, гарантия и Samsung Pay не затрагиваются.",
                )
            },
            confirmButton = { TextButton(onClick = { confirmSet = false; vm.becomeOwner() }) { Text("Назначить") } },
            dismissButton = { TextButton(onClick = { confirmSet = false }) { Text("Отмена") } },
        )
    }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Снять «владельца устройства»?") },
            text = { Text("Системные журналы выключатся, приостановленные приложения снова станут доступны. Вернуть режим можно только снова без аккаунтов.") },
            confirmButton = { TextButton(onClick = { confirmClear = false; vm.releaseOwner() }) { Text("Снять") } },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Отмена") } },
        )
    }
}

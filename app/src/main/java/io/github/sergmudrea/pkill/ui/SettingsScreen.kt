@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.sergmudrea.pkill.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import io.github.sergmudrea.pkill.BuildConfig
import io.github.sergmudrea.pkill.rules.LogCat
import io.github.sergmudrea.pkill.rules.Policy
import io.github.sergmudrea.pkill.shell.BackendPref
import io.github.sergmudrea.pkill.shell.BackendType
import io.github.sergmudrea.pkill.shell.ShizukuBackend
import kotlin.math.roundToInt

/** A collapsible settings group. */
@Composable
private fun Section(title: String, subtitle: String, startOpen: Boolean = false, content: @Composable () -> Unit) {
    var open by rememberSaveable(title) { mutableStateOf(startOpen) }
    Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 5.dp)) {
        Row(
            Modifier.fillMaxWidth().clickable { open = !open }.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(subtitle, style = MaterialTheme.typography.bodySmall)
            }
            Text(if (open) "▲" else "▼")
        }
        if (open) {
            Column(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp)) { content() }
        }
    }
}

@Composable
private fun SwitchRow(title: String, hint: String? = null, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun SliderRow(title: String, value: Int, range: IntRange, unit: String, onChange: (Int) -> Unit) {
    Text("$title: $value $unit", style = MaterialTheme.typography.bodyLarge)
    Slider(
        value = value.toFloat(),
        onValueChange = { onChange(it.roundToInt()) },
        valueRange = range.first.toFloat()..range.last.toFloat(),
    )
}

@Composable
private fun <T> ChoiceRow(title: String, options: List<Pair<T, String>>, current: T, onPick: (T) -> Unit) {
    Text(title, style = MaterialTheme.typography.bodyLarge)
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEach { (v, label) -> FilterChip(selected = current == v, onClick = { onPick(v) }, label = { Text(label) }) }
    }
    Spacer(Modifier.size(6.dp))
}

@Composable
fun SettingsScreen(vm: MainViewModel, actions: UiActions) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val ui by vm.ui.collectAsStateWithLifecycle()
    val backend by vm.backend.collectAsStateWithLifecycle()
    val dnsOn by vm.dnsVpnRunning.collectAsStateWithLifecycle()
    val pairState by vm.adbPairState.collectAsStateWithLifecycle()
    var confirmReset by remember { mutableStateOf(false) }
    var confirmForgetAdb by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 6.dp)) {

        // ---------------------------------------------------------------- 1. Access
        Section("1. Доступ к системе", "Сейчас: ${backend?.type?.label ?: "нет (режим без root)"}", startOpen = backend == null) {
            Text(
                "Чем больше доступ, тем больше программа видит и умеет. Root — всё. Встроенный adb — почти всё, " +
                    "кроме заморозки чужих процессов. Без доступа — только история и трафик приложений.",
                style = MaterialTheme.typography.bodySmall,
            )
            Spacer(Modifier.size(6.dp))
            BackendPref.entries.forEach { b ->
                Row(
                    Modifier.fillMaxWidth().clickable { vm.updateSettings { it.copy(backendPref = b) } },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = s.backendPref == b, onClick = { vm.updateSettings { it.copy(backendPref = b) } })
                    Text(
                        when (b) {
                            BackendPref.AUTO -> "Авто (рекомендую): root → Shizuku → встроенный adb"
                            BackendPref.ROOT -> "Только root"
                            BackendPref.SHIZUKU -> "Только Shizuku"
                            BackendPref.ADB -> "Только встроенный adb"
                        },
                    )
                }
            }
            OutlinedButton(onClick = { vm.detect() }) { Text("Проверить доступ") }

            HorizontalDivider(Modifier.padding(vertical = 10.dp))
            Text("Встроенный adb (без root и без Shizuku)", style = MaterialTheme.typography.titleSmall)
            Text(
                when {
                    backend?.type == BackendType.ADB -> "✓ Подключено. После перезагрузки подключится само (нужен Wi-Fi)."
                    vm.adbPaired() -> "Сопряжено. Если доступа нет — «Подключиться»."
                    else -> "Один раз: «Сопряжение» → включи «Отладка по Wi-Fi» → «Сопряжение по коду» → введи 6 цифр в уведомление android-pkill."
                },
                style = MaterialTheme.typography.bodySmall,
            )
            if (pairState.isNotBlank()) Text(pairState, color = MaterialTheme.colorScheme.primary)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = actions.startAdbPairing) { Text("Сопряжение") }
                OutlinedButton(onClick = { vm.connectAdb() }) { Text("Подключиться") }
            }
            if (vm.adbPaired()) TextButton(onClick = { confirmForgetAdb = true }) { Text("Забыть сопряжение") }

            HorizontalDivider(Modifier.padding(vertical = 10.dp))
            Text("Shizuku (если уже пользуешься)", style = MaterialTheme.typography.titleSmall)
            OutlinedButton(onClick = actions.requestShizuku) {
                Text(if (ShizukuBackend.binderAlive()) "Разрешить Shizuku" else "Shizuku не запущен")
            }
        }

        // ---------------------------------------------------------------- 2. Monitor
        Section("2. Монитор", if (!s.monitorEnabled) "выключен" else if (s.passive) "слушает (пассивно)" else "применяет правила (активно)") {
            SwitchRow("Монитор включён", "Следит за запусками постоянно, стартует сам при включении телефона", s.monitorEnabled) { vm.setMonitor(it) }
            ChoiceRow(
                "Режим",
                listOf(true to "пассивный: только слушать", false to "активный: применять правила"),
                s.passive,
            ) { v -> vm.updateSettings { it.copy(passive = v) } }
            Text(
                if (s.passive) "Ничего не трогает. В журнале пишет, что сделал бы активный режим — удобно сначала посмотреть."
                else "Запрещённое убивается, на «Спрашивать» приходит уведомление с кнопками.",
                style = MaterialTheme.typography.bodySmall,
            )
            SliderRow("Обход нативных программ (root)", s.sweepSec, 3..120, "с") { v -> vm.updateSettings { it.copy(sweepSec = v) } }
        }

        // ---------------------------------------------------------------- 3. Rules
        Section("3. Правила по умолчанию", "для приложений без своего правила: ${s.defaultPolicy.ru}") {
            ChoiceRow(
                "Новое приложение без правила",
                Policy.entries.map { it to it.ru },
                s.defaultPolicy,
            ) { p -> vm.updateSettings { it.copy(defaultPolicy = p) } }
            Text("Совет: начни с «запускать автоматом» — всё пишется в журнал, а правила раздаёшь из журнала одним нажатием.", style = MaterialTheme.typography.bodySmall)
            SwitchRow("Не трогать системные службы", "uid < 10000: телефонная связь, системный интерфейс и т.п. — только по явному правилу", s.protectSystem) { v ->
                vm.updateSettings { it.copy(protectSystem = v) }
            }
            SliderRow("Ждать ответа на «Спрашивать»", s.askTimeoutSec, 10..120, "с") { v -> vm.updateSettings { it.copy(askTimeoutSec = v) } }
            ChoiceRow("Если не ответил", listOf(Policy.DENY to "запретить", Policy.ALLOW to "разрешить"), s.askFallback) { p ->
                vm.updateSettings { it.copy(askFallback = p) }
            }
        }

        // ---------------------------------------------------------------- 4. Network
        Section("4. Сеть", if (dnsOn) "DNS-журнал работает" else "DNS-журнал выключен") {
            SwitchRow("DNS-журнал (без root)", "Какое приложение к какому сайту обращается. Включает локальный VPN только для DNS.", dnsOn) {
                if (it) actions.startDnsVpn() else actions.stopDnsVpn()
            }
            SwitchRow("Писать новые соединения в журнал", "Нужен доступ к системе. Немного расходует батарею.", s.netLog) { v ->
                vm.updateSettings { it.copy(netLog = v) }
            }
            SliderRow("Как часто проверять соединения для журнала", s.netLogSec, 5..300, "с") { v -> vm.updateSettings { it.copy(netLogSec = v) } }
            SliderRow("Обновление вкладки «Сеть»", s.netRefreshSec, 1..30, "с") { v -> vm.updateSettings { it.copy(netRefreshSec = v) } }
            Text("Полный захват пакетов без root — через бесплатный PCAPdroid (кнопка «Пакеты» у приложения).", style = MaterialTheme.typography.bodySmall)
        }

        // ---------------------------------------------------------------- 5. Journal
        Section("5. Журнал", "${s.logCats.size} из ${LogCat.entries.size} категорий, до ${s.journalMax} записей") {
            Text("Что записывать:", style = MaterialTheme.typography.bodyLarge)
            LogCat.entries.forEach { c ->
                Row(
                    Modifier.fillMaxWidth().clickable { vm.toggleLogCat(c) },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = c in s.logCats, onCheckedChange = { vm.toggleLogCat(c) })
                    Text(c.ru, style = MaterialTheme.typography.bodyMedium)
                }
            }
            Text("Решения правил (убито, разрешено) записываются всегда.", style = MaterialTheme.typography.bodySmall)
            SliderRow("Хранить записей", s.journalMax, 50..2000, "") { v -> vm.updateSettings { it.copy(journalMax = (v / 50) * 50) } }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = actions.exportJournal) { Text("Сохранить в файл") }
                OutlinedButton(onClick = { vm.clearLog() }) { Text("Очистить") }
            }
            OutlinedButton(onClick = { vm.showBootLog() }) { Text("Журнал загрузки (модуль root)") }
        }

        // ---------------------------------------------------------------- 6. Processes
        Section("6. Список процессов", "что показывать при открытии") {
            ChoiceRow(
                "Фильтр при открытии",
                ProcFilter.entries.map { it.name to it.ru },
                s.defaultFilter,
            ) { v -> vm.updateSettings { it.copy(defaultFilter = v) } }
            ChoiceRow(
                "Сортировка при открытии",
                ProcSort.entries.map { it.name to it.ru },
                s.defaultSort,
            ) { v -> vm.updateSettings { it.copy(defaultSort = v) } }
            SwitchRow("Показывать потоки ядра", "kworker и т.п. — обычно не нужны", s.showKernel) { v -> vm.updateSettings { it.copy(showKernel = v) } }
            SwitchRow(
                "Группировать",
                "Основные для телефона отдельно, остальные — по тому, как запустились. Группу можно свернуть нажатием.",
                s.groupProcs,
            ) { v -> vm.updateSettings { it.copy(groupProcs = v) } }
            TextButton(onClick = { vm.updateSettings { it.copy(collapsedGroups = emptySet()) } }) { Text("Развернуть все группы") }
        }

        // ---------------------------------------------------------------- 6b. Clean memory
        Section("Очистка памяти", "кнопка 🧹 на вкладке «Процессы»; не трогать: ${s.cleanKeep.size} своих") {
            Text(
                "Закрывает все приложения, кроме основных для телефона (связь, экран, клавиатура, сервисы Google/Samsung, " +
                    "звонилка, SMS) и тех, что ты добавишь сюда.",
                style = MaterialTheme.typography.bodySmall,
            )
            SwitchRow("Не трогать то, что играет/ведёт/звонит", "приложения с активной фоновой службой: музыка, навигация, звонки", s.cleanKeepFgs) { v ->
                vm.updateSettings { it.copy(cleanKeepFgs = v) }
            }
            SwitchRow("Не трогать приложения с правилом «запускать автоматом»", null, s.cleanKeepAllowRules) { v ->
                vm.updateSettings { it.copy(cleanKeepAllowRules = v) }
            }
            SwitchRow(
                "Закрывать и служебные системные программы",
                "Без значка: аккаунт Samsung, Knox, защита Wi-Fi и т.п. Обычно не нужно — они перезапускаются сами.",
                s.cleanSystemApps,
            ) { v -> vm.updateSettings { it.copy(cleanSystemApps = v) } }
            SwitchRow("Потом сбросить кэш фоновых процессов", "am kill-all: система выгрузит всё, что не нужно прямо сейчас", s.cleanKillAll) { v ->
                vm.updateSettings { it.copy(cleanKillAll = v) }
            }
            Text("Не трогать никогда:", style = MaterialTheme.typography.bodyLarge)
            var newKeep by rememberSaveable { mutableStateOf("") }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                androidx.compose.material3.OutlinedTextField(
                    value = newKeep, onValueChange = { newKeep = it.trim() },
                    label = { Text("пакет, например org.telegram.messenger") },
                    singleLine = true, modifier = Modifier.weight(1f),
                )
                OutlinedButton(
                    onClick = { if (newKeep.contains('.')) vm.updateSettings { it.copy(cleanKeep = it.cleanKeep + newKeep) }; newKeep = "" },
                    enabled = newKeep.contains('.'),
                ) { Text("Добавить") }
            }
            if (s.cleanKeep.isEmpty()) Text("пока пусто — добавляй здесь или кнопкой 📌 в окне очистки", style = MaterialTheme.typography.bodySmall)
            s.cleanKeep.sorted().forEach { k ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(k, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = { vm.removeKeep(k) }) { Text("убрать") }
                }
            }
        }

        // ---------------------------------------------------------------- 7. Look
        Section("7. Внешний вид", "тема, размер текста, стартовая вкладка") {
            ChoiceRow("Тема", listOf(0 to "как в системе", 1 to "светлая", 2 to "тёмная"), s.theme) { v -> vm.updateSettings { it.copy(theme = v) } }
            SwitchRow("Цвета от обоев (Android 12+)", null, s.dynamicColor) { v -> vm.updateSettings { it.copy(dynamicColor = v) } }
            ChoiceRow(
                "Размер текста",
                listOf(0.85f to "мельче", 1f to "обычный", 1.15f to "крупнее", 1.3f to "крупный"),
                s.textScale,
            ) { v -> vm.updateSettings { it.copy(textScale = v) } }
            ChoiceRow(
                "Открывать вкладку",
                listOf(0 to "Процессы", 1 to "Сеть", 2 to "Журнал", 3 to "Правила", 4 to "Настройки"),
                s.startTab,
            ) { v -> vm.updateSettings { it.copy(startTab = v) } }
            SwitchRow("Подсказки на вкладках", "Короткое объяснение сверху каждой вкладки", s.hints) { v ->
                vm.updateSettings { it.copy(hints = v, dismissedHints = if (v) emptySet() else it.dismissedHints) }
            }
        }

        // ---------------------------------------------------------------- 8. Maintenance
        Section("8. Обслуживание", "проверка, резервная копия, сброс") {
            Button(onClick = { vm.showStatus(true) }) { Text("Проверить, что всё работает") }
            Spacer(Modifier.size(6.dp))
            SwitchRow(
                "Батарея без ограничений",
                "Чтобы Android/Samsung не усыплял монитор. На Samsung ещё: Обслуживание устройства → Батарея → Ограничения в фоне → «Никогда не спящие» → добавь android-pkill.",
                ui.batteryOk,
            ) { actions.openBatterySettings() }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = actions.exportBackup) { Text("Сохранить копию") }
                OutlinedButton(onClick = actions.importBackup) { Text("Восстановить") }
            }
            Text("Копия = все настройки и правила в одном файле. Можно перенести на другой телефон.", style = MaterialTheme.typography.bodySmall)
            Text("Журнал действий", style = MaterialTheme.typography.titleSmall)
            Text(
                "Всё, что делала программа: нажатые кнопки, команды и их результат, ошибки, сбои. " +
                    "Если что-то не работает — «Отправить» и пришли мне.",
                style = MaterialTheme.typography.bodySmall,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { actions.shareText("android-pkill: журнал действий", vm.actionLogText()) }) { Text("Отправить") }
                OutlinedButton(onClick = { vm.showActionLog() }) { Text("Показать") }
                TextButton(onClick = { vm.clearActionLog() }) { Text("Очистить") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { vm.showDiagnostics() }) { Text("Диагностика") }
                OutlinedButton(onClick = { actions.openUrl("https://github.com/sergmudrea/android-pkill/releases/latest") }) { Text("Обновления") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { vm.restartOnboarding() }) { Text("Мастер настройки") }
                TextButton(onClick = { confirmReset = true }) { Text("Сбросить настройки") }
            }
            Text("Версия ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodySmall)
        }

        // ---------------------------------------------------------------- 9. Advanced
        Section("9. Дополнительно", "владелец устройства, root-модуль") {
            DeviceOwnerSection(vm)
            HorizontalDivider(Modifier.padding(vertical = 10.dp))
            Text("Модуль раннего старта (root)", style = MaterialTheme.typography.titleSmall)
            Text(
                when (ui.moduleInstalled) {
                    true -> "Установлен: работает с первой секунды загрузки, раньше самого Android."
                    false -> "Не установлен. android-pkill-magisk.zip из «Обновлений» → Magisk / KernelSU / APatch → модули."
                    null -> "Только с root."
                },
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Spacer(Modifier.size(24.dp))
    }

    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text("Сбросить настройки?") },
            text = { Text("Все настройки вернутся к заводским. Правила, журнал и сопряжение adb останутся.") },
            confirmButton = { TextButton(onClick = { confirmReset = false; vm.resetSettings() }) { Text("Сбросить") } },
            dismissButton = { TextButton(onClick = { confirmReset = false }) { Text("Отмена") } },
        )
    }
    if (confirmForgetAdb) {
        AlertDialog(
            onDismissRequest = { confirmForgetAdb = false },
            title = { Text("Забыть сопряжение adb?") },
            text = { Text("Встроенный adb перестанет подключаться сам. Чтобы вернуть — снова «Сопряжение». Полностью отозвать доступ можно и в Отладка по Wi-Fi → «Сопряжённые устройства».") },
            confirmButton = { TextButton(onClick = { confirmForgetAdb = false; vm.forgetAdb() }) { Text("Забыть") } },
            dismissButton = { TextButton(onClick = { confirmForgetAdb = false }) { Text("Отмена") } },
        )
    }
}

@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.sergmudrea.pkill.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.sergmudrea.pkill.maint.Check

/** Small dismissible explanation at the top of a tab. */
@Composable
fun TabHint(vm: MainViewModel, id: String, text: String) {
    val s by vm.settings.collectAsStateWithLifecycle()
    if (!s.hints || id in s.dismissedHints) return
    Card(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Row(Modifier.padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("💡 $text", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = { vm.dismissHint(id) }) { Text("Понятно") }
        }
    }
}

/** Runs the repair action for a status line. */
fun runFix(fix: String, vm: MainViewModel, actions: UiActions, goToSettings: () -> Unit) {
    when (fix) {
        "access" -> goToSettings()
        "adb" -> actions.startAdbPairing()
        "usage" -> actions.openUsageAccess()
        "notifications" -> actions.requestNotifications()
        "battery" -> actions.openBatterySettings()
        "monitor" -> vm.setMonitor(true)
        "dns" -> actions.startDnsVpn()
        "bluetooth" -> actions.requestBluetooth()
    }
}

private fun fixLabel(fix: String) = when (fix) {
    "access" -> "Настроить"
    "adb" -> "Сопряжение"
    "usage" -> "Выдать"
    "notifications" -> "Разрешить"
    "battery" -> "Снять ограничение"
    "monitor" -> "Включить"
    "dns" -> "Включить"
    "bluetooth" -> "Разрешить"
    else -> "Исправить"
}

@Composable
private fun CheckRow(c: Check, onFix: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            when {
                c.ok -> "✅"
                c.optional -> "⚪"
                else -> "⚠️"
            },
            Modifier.padding(end = 10.dp),
        )
        Column(Modifier.weight(1f)) {
            Text(c.title, style = MaterialTheme.typography.bodyLarge)
            Text(c.detail, style = MaterialTheme.typography.bodySmall)
        }
        c.fix?.let { f -> OutlinedButton(onClick = { onFix(f) }) { Text(fixLabel(f)) } }
    }
}

/** "What works right now" — every dependency with a one-tap fix. */
@Composable
fun StatusSheet(vm: MainViewModel, actions: UiActions, goToSettings: () -> Unit) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    if (!ui.statusOpen) return
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = { vm.showStatus(false) }, sheetState = sheet) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 28.dp).verticalScroll(rememberScrollState())) {
            Text("Что сейчас работает", style = MaterialTheme.typography.titleLarge)
            Text("✅ работает · ⚠️ нужно исправить · ⚪ по желанию", style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.size(8.dp))
            ui.checks.forEach { c ->
                CheckRow(c) { f ->
                    runFix(f, vm, actions) { vm.showStatus(false); goToSettings() }
                }
                HorizontalDivider()
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 10.dp)) {
                OutlinedButton(onClick = { vm.refreshChecks() }) { Text("Обновить") }
                OutlinedButton(onClick = { vm.showDiagnostics() }) { Text("Диагностика") }
                OutlinedButton(onClick = {
                    actions.shareText("android-pkill: журнал действий", vm.actionLogText())
                }) { Text("Журнал действий") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { vm.showStatus(false); vm.showHelp(true) }) { Text("Справка") }
            }
        }
    }
}

private val HELP: List<Pair<String, String>> = listOf(
    "Что это за программа" to
        "android-pkill — сторож телефона. Он видит все программы, которые работают, даже спрятанные. " +
        "Показывает, кто их запустил, сколько они едят памяти и куда ходят в интернет. " +
        "Ненужное можно выключить, а на будущее — запретить запускаться.",
    "С чего начать" to
        "1) Открой «Настройки» → «1. Доступ». Если есть root — разреши его. Если нет — нажми «Сопряжение» " +
        "и сделай, как написано (один раз). 2) Нажми значок ✓ сверху — там видно, что работает, и есть кнопки «Исправить». " +
        "3) Включи переключатель «Монитор» сверху. Всё.",
    "Вкладка «Процессы»" to
        "Список всех работающих программ. Сверху — фильтры: «Скрытые / фон» — то, что работает без окна; " +
        "«Подозрительные» — красные, с ⚠. Под ними — сортировка: по риску, памяти, сети. " +
        "«Вскрыть (глубоко)» ищет то, что прячется особенно хорошо. Нажми на любую строку — откроется карточка: " +
        "кто запустил, память, сеть, кнопки «Убить», «Остановить» и правило на будущее.",
    "Очистить память" to
        "Кнопка 🧹 на вкладке «Процессы». Закрывает всё, кроме основного для телефона: связь, экран, клавиатура, " +
        "звонилка, SMS, сервисы Google/Samsung. Перед очисткой покажет список — сними галочку с того, что оставить, " +
        "или нажми 📌, чтобы не трогать никогда. Список «не трогать» — в Настройках → «Очистка памяти».",
    "Группы процессов" to
        "Процессы разложены по группам: «Основные для телефона», «Открыты сейчас», «Фоновые службы», " +
        "«Проснулись по событию», «Запущены другими программами», «Открывал раньше», системные, демоны, ядро. " +
        "Нажми на заголовок группы — свернёшь или развернёшь её.",
    "Вкладка «Сеть»" to
        "«соединения» — кто прямо сейчас с кем соединён. «пакеты» — свой сниффер: включи захват, выбери приложение — " +
        "увидишь, на какие сайты оно ходит и что отправляет (каждый пакет), и сможешь сохранить .pcap для Wireshark. " +
        "«трафик» — сколько каждая программа скачала и отправила за сутки. " +
        "«DNS» — к каким сайтам обращается каждая программа (включи кнопкой). Нажми на адрес — узнаешь имя сайта.",
    "Вкладка «Журнал»" to
        "Всё, что происходило: что запускалось, что закрылось, что открывал ты, куда ходили программы. " +
        "Нажми на запись с программой — сразу поставишь ей правило. «Загрузка» — что происходило при включении телефона.",
    "Вкладка «Правила»" to
        "Здесь решаешь, кому что можно. «Запускать автоматом» — пусть работает. «Спрашивать» — при запуске придёт уведомление " +
        "с кнопками «Разрешить / Запретить». «Запрещать» — сразу выключать. Переключатель «жёстко» — " +
        "ещё и не давать работать в фоне и стартовать самой (как «глубокий сон» у Samsung).",
    "Пассивный и активный режим" to
        "Пассивный — только смотрит и записывает, ничего не трогает (по умолчанию). Активный — выполняет твои правила. " +
        "Совет: неделю поживи в пассивном, посмотри журнал, раздай правила, потом включи активный.",
    "Если что-то не работает" to
        "Нажми ✓ сверху → смотри, где ⚠️, жми «Исправить». На Samsung обязательно сними ограничение батареи, " +
        "иначе телефон усыпит монитор. Если не помогло — «Настройки» → «8. Обслуживание» → «Журнал действий» → " +
        "«Отправить»: там записано каждое действие программы и почему оно не получилось.",
    "Рвётся звук в наушниках" to
        "Включи монитор и выдай разрешение Bluetooth (значок ✓ → «Разрешение Bluetooth»). После обрыва открой " +
        "Журнал → «Bluetooth/звук»: там с точным временем видно «Bluetooth-звук ПРЕРВАН» или «СВЯЗЬ ПОТЕРЯНА» и на " +
        "какой частоте был Wi-Fi. Если «Wi-Fi 2,4 ГГц» — это и есть причина: Bluetooth и Wi-Fi 2,4 ГГц делят одно радио. " +
        "Помогает: сеть 5 ГГц, в Параметрах разработчика «Аудиокодек Bluetooth» → AAC/SBC, выключить «Поиск устройств поблизости».",
    "Безопасно ли это" to
        "Программа ничего не отправляет в интернет (только по твоему нажатию узнаёт имя сайта). " +
        "Системные службы по умолчанию не трогаются. Всё, что сделано правилом «жёстко» или кнопкой «Отключить», можно вернуть.",
)

@Composable
fun HelpDialog(vm: MainViewModel) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    if (!ui.helpOpen) return
    Dialog(onDismissRequest = { vm.showHelp(false) }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding().padding(16.dp).verticalScroll(rememberScrollState())) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Справка", Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
                    TextButton(onClick = { vm.showHelp(false) }) { Text("Закрыть") }
                }
                HELP.forEach { (t, body) ->
                    Spacer(Modifier.size(12.dp))
                    Text(t, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                    Text(body, style = MaterialTheme.typography.bodyMedium)
                }
                Spacer(Modifier.size(24.dp))
            }
        }
    }
}

/** First-run wizard: five short steps, each with one clear action and a live status. */
@Composable
fun Onboarding(vm: MainViewModel, actions: UiActions) {
    var step by rememberSaveable { mutableIntStateOf(0) }
    val ui by vm.ui.collectAsStateWithLifecycle()
    val s by vm.settings.collectAsStateWithLifecycle()
    val backend by vm.backend.collectAsStateWithLifecycle()
    val pairState by vm.adbPairState.collectAsStateWithLifecycle()
    val total = 5

    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding().padding(20.dp)) {
            LinearProgressIndicator(progress = { (step + 1f) / total }, modifier = Modifier.fillMaxWidth())
            Text("Шаг ${step + 1} из $total", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 6.dp))
            Spacer(Modifier.size(16.dp))
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                when (step) {
                    0 -> {
                        Text("Привет! Это android-pkill 👋", style = MaterialTheme.typography.headlineSmall)
                        Spacer(Modifier.size(12.dp))
                        Text(
                            "Он покажет все программы, которые работают на телефоне — даже спрятанные.\n\n" +
                                "• кто их запустил\n• сколько едят памяти\n• куда ходят в интернет\n" +
                                "• и даст их выключить или запретить навсегда.\n\nНастройка займёт пару минут.",
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                    1 -> {
                        Text("Доступ к системе", style = MaterialTheme.typography.headlineSmall)
                        Spacer(Modifier.size(8.dp))
                        Text(
                            "Сейчас: " + (backend?.type?.label ?: "нет"),
                            style = MaterialTheme.typography.titleMedium,
                            color = if (backend != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                        )
                        Spacer(Modifier.size(8.dp))
                        Text("Есть root (Magisk/KernelSU)? Нажми «Проверить» и разреши запрос.", style = MaterialTheme.typography.bodyLarge)
                        OutlinedButton(onClick = { vm.detect() }) { Text("Проверить") }
                        Spacer(Modifier.size(12.dp))
                        Text(
                            "Нет root? Тогда встроенный adb:\n1) нажми «Сопряжение» — откроются Параметры разработчика " +
                                "(если их нет: Сведения о телефоне → Сведения о ПО → 7 раз «Номер сборки»);\n" +
                                "2) включи «Отладка по Wi-Fi» → «Сопряжение по коду»;\n" +
                                "3) опусти шторку и введи 6 цифр в уведомление android-pkill.",
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        Button(onClick = actions.startAdbPairing) { Text("Сопряжение") }
                        if (pairState.isNotBlank()) Text(pairState, color = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.size(8.dp))
                        Text("Можно пропустить — будет работать режим без root (меньше возможностей).", style = MaterialTheme.typography.bodySmall)
                    }
                    2 -> {
                        Text("Разрешения", style = MaterialTheme.typography.headlineSmall)
                        Spacer(Modifier.size(8.dp))
                        ui.checks.filter { it.fix in setOf("usage", "notifications", "battery") || it.title in setOf("История использования", "Уведомления", "Батарея без ограничений") }
                            .forEach { c -> CheckRow(c) { f -> runFix(f, vm, actions) {} } }
                        Spacer(Modifier.size(8.dp))
                        Text(
                            "История использования — видеть программы без root. Уведомления — кнопки «Разрешить/Запретить». " +
                                "Батарея — чтобы телефон не усыплял сторожа (на Samsung это важно).\n\n" +
                            "Если переключатель «История использования» серый («ограниченный доступ»): Настройки → Приложения → " +
                            "android-pkill → ⋮ → «Разрешить ограниченные настройки». Нет пункта — выключи «Автоблокировщик». " +
                            "Со встроенным adb этот доступ выдаётся сам.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        OutlinedButton(onClick = { vm.refreshChecks() }) { Text("Обновить") }
                    }
                    3 -> {
                        Text("Как работать", style = MaterialTheme.typography.headlineSmall)
                        Spacer(Modifier.size(8.dp))
                        Text(
                            "Пассивный режим (рекомендую для начала): только смотрит и записывает, ничего не трогает.\n\n" +
                                "Активный: выполняет твои правила — запрещённое выключает, про «спрашивать» присылает уведомление.",
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        Spacer(Modifier.size(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            (if (s.passive) Button(onClick = {}) { Text("✓ Пассивный") } else OutlinedButton(onClick = { vm.updateSettings { it.copy(passive = true) } }) { Text("Пассивный") })
                            (if (!s.passive) Button(onClick = {}) { Text("✓ Активный") } else OutlinedButton(onClick = { vm.updateSettings { it.copy(passive = false) } }) { Text("Активный") })
                        }
                        Spacer(Modifier.size(12.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Монитор (стартует сам при включении телефона)", Modifier.weight(1f))
                            androidx.compose.material3.Switch(checked = s.monitorEnabled, onCheckedChange = { vm.setMonitor(it) })
                        }
                    }
                    else -> {
                        Text("Готово ✅", style = MaterialTheme.typography.headlineSmall)
                        Spacer(Modifier.size(12.dp))
                        Text(
                            "Где что:\n• Процессы — всё, что работает. Нажми на строку — подробности и кнопки.\n" +
                                "• Сеть — кто куда ходит.\n• Журнал — что происходило.\n• Правила — кому что можно.\n" +
                                "• Настройки — всё подгоняется под тебя.\n\n" +
                                "Значок ✓ сверху — проверка «что работает». Значок ? — справка.",
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (step > 0) OutlinedButton(onClick = { step-- }) { Text("Назад") }
                Spacer(Modifier.weight(1f))
                if (step < total - 1) {
                    TextButton(onClick = { vm.finishOnboarding() }) { Text("Пропустить") }
                    Button(onClick = { step++; vm.refreshChecks() }) { Text("Дальше") }
                } else {
                    Button(onClick = { vm.finishOnboarding() }) { Text("Начать") }
                }
            }
        }
    }
}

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
import io.github.sergmudrea.pkill.rules.LoggedEvent
import io.github.sergmudrea.pkill.rules.Policy
import io.github.sergmudrea.pkill.shell.BackendPref
import io.github.sergmudrea.pkill.shell.ShizukuBackend
import kotlin.math.roundToInt

@Composable
fun EventsScreen(vm: MainViewModel) {
    val items by vm.log.collectAsStateWithLifecycle()
    val rules by vm.rules.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    var selected by remember { mutableStateOf<LoggedEvent?>(null) }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (settings.monitorEnabled) "Запусков в журнале: ${items.size}"
                else "Монитор выключен — включи переключатель вверху",
                Modifier.weight(1f),
                style = MaterialTheme.typography.labelLarge,
            )
            TextButton(onClick = { vm.clearLog() }) { Text("Очистить") }
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(items) { e ->
                ListItem(
                    headlineContent = { Text("${fmtTime(e.ev.timeMs)}  ${e.ev.process}") },
                    supportingContent = {
                        Text(
                            "${e.ev.type}: ${e.ev.component.ifBlank { "—" }}\n" +
                                "→ ${e.policy.ru}: ${e.action} (${e.reason}) · PID ${e.ev.pid}",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (e.policy == Policy.DENY) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    },
                    modifier = Modifier.clickable { selected = e },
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
                            Text("  жёстко (appops: запрет фона)", style = MaterialTheme.typography.bodySmall)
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
fun SettingsScreen(vm: MainViewModel, onRequestShizuku: () -> Unit) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val backend by vm.backend.collectAsStateWithLifecycle()

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Text("Доступ", style = MaterialTheme.typography.titleMedium)
        Text("Сейчас: ${backend?.type?.label ?: "нет доступа"}", style = MaterialTheme.typography.bodyMedium)
        BackendPref.entries.forEach { b ->
            Row(Modifier.fillMaxWidth().clickable { vm.updateSettings { it.copy(backendPref = b) } }, verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = s.backendPref == b, onClick = { vm.updateSettings { it.copy(backendPref = b) } })
                Text(
                    when (b) {
                        BackendPref.AUTO -> "Авто (сначала root, потом Shizuku)"
                        BackendPref.ROOT -> "Только root (Magisk / KernelSU / APatch)"
                        BackendPref.SHIZUKU -> "Только Shizuku (без root, через adb)"
                    },
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { vm.detect() }) { Text("Проверить доступ") }
            OutlinedButton(onClick = onRequestShizuku) {
                Text(if (ShizukuBackend.binderAlive()) "Разрешить Shizuku" else "Shizuku не запущен")
            }
        }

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

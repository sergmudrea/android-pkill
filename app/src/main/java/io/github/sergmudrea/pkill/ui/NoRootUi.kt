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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.sergmudrea.pkill.net.AppUsage
import io.github.sergmudrea.pkill.proc.fmtBytes

private fun fmtDuration(ms: Long): String {
    val m = ms / 60_000
    return when {
        m >= 60 -> "${m / 60} ч ${m % 60} мин"
        m > 0 -> "$m мин"
        ms > 0 -> "<1 мин"
        else -> "—"
    }
}

@Composable
fun UsageAccessCard(actions: UiActions) {
    Card(Modifier.fillMaxWidth().padding(12.dp)) {
        Column(Modifier.padding(16.dp)) {
            Text("Режим без root", style = MaterialTheme.typography.titleMedium)
            Text(
                "Без root и Shizuku можно видеть, какие приложения работали, сколько были на экране " +
                    "и сколько трафика потратили. Для этого нужно одно системное разрешение: " +
                    "«Доступ к истории использования».",
                style = MaterialTheme.typography.bodySmall,
            )
            Spacer(Modifier.size(8.dp))
            Button(onClick = actions.openUsageAccess) { Text("Выдать доступ") }
            Text(
                "В открывшемся списке найди android-pkill и включи переключатель, потом вернись назад.",
                style = MaterialTheme.typography.bodySmall,
            )
            Spacer(Modifier.size(6.dp))
            Text(
                "Переключатель серый и пишет «Контролируется настройками с ограниченным доступом»? Это защита Android " +
                    "для программ не из Google Play. Нажми «Закрыть», затем: Настройки → Приложения → android-pkill → ⋮ " +
                    "(справа вверху) → «Разрешить ограниченные настройки» → подтверди. Пункта нет — выключи Samsung " +
                    "«Автоблокировщик» (Безопасность и конфиденциальность). Проще всего: настрой встроенный adb — " +
                    "программа выдаст себе этот доступ сама.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(onClick = { actions.openAppSettings("io.github.sergmudrea.pkill") }) { Text("Открыть настройки android-pkill") }
        }
    }
}

/** Shown on the Processes tab when there is no root/Shizuku. */
@Composable
fun AppsPanel(vm: MainViewModel, actions: UiActions) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val rules by vm.rules.collectAsStateWithLifecycle()
    var selected by remember { mutableStateOf<AppUsage?>(null) }

    if (!ui.usageAccess) {
        UsageAccessCard(actions)
        return
    }
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "Без root: приложения за 24 часа (${ui.apps.size}) — по трафику",
                Modifier.weight(1f),
                style = MaterialTheme.typography.labelLarge,
            )
            TextButton(onClick = { vm.refreshApps() }) { Text("Обновить") }
        }
        if (ui.appsBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
        LazyColumn(Modifier.fillMaxSize()) {
            items(ui.apps, key = { it.pkg }) { a ->
                ListItem(
                    headlineContent = { Text(a.label, maxLines = 1) },
                    supportingContent = {
                        Text(
                            buildString {
                                append(a.pkg)
                                append("\n↓ ${fmtBytes(a.rxBytes)} ↑ ${fmtBytes(a.txBytes)} · на экране ${fmtDuration(a.foregroundMs)}")
                                if (a.lastUsed > 0) append(" · ${fmtTime(a.lastUsed)}")
                                rules[a.pkg]?.let { append("\nправило: ${it.policy.ru}") }
                            },
                            style = MaterialTheme.typography.bodySmall,
                        )
                    },
                    modifier = Modifier.clickable { selected = a },
                )
                HorizontalDivider()
            }
        }
    }

    selected?.let { a ->
        AlertDialog(
            onDismissRequest = { selected = null },
            title = { Text(a.label) },
            text = {
                Column {
                    Text(a.pkg, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.size(8.dp))
                    Text("Правило запуска (применяется, когда есть root или Shizuku):", style = MaterialTheme.typography.bodySmall)
                    PolicyChips(rules[a.pkg]?.policy, allowNone = true) { vm.setRule(a.pkg, it) }
                    Spacer(Modifier.size(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { actions.pcapdroid(a.pkg) }) { Text("Пакеты") }
                        OutlinedButton(onClick = { actions.openAppSettings(a.pkg) }) { Text("Остановить…") }
                    }
                    if (ui.owner) {
                        var susp by remember(a.pkg) { mutableStateOf(vm.isSuspended(a.pkg)) }
                        OutlinedButton(onClick = { vm.suspendApp(a.pkg, !susp); susp = vm.isSuspended(a.pkg) }) {
                            Text(if (susp) "Вернуть приложение" else "Приостановить совсем")
                        }
                    }
                    Text(
                        "«Пакеты» — полный захват трафика этого приложения через PCAPdroid. " +
                            "«Остановить…» открывает системную карточку, там кнопка «Остановить».",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            },
            confirmButton = { TextButton(onClick = { selected = null }) { Text("Закрыть") } },
        )
    }
}

/** Per-app traffic list (usage access) for the Network tab. */
@Composable
fun TrafficPanel(vm: MainViewModel, actions: UiActions) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    if (!ui.usageAccess) {
        UsageAccessCard(actions)
        return
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Трафик за 24 ч, Wi-Fi + мобильный", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
            TextButton(onClick = { vm.refreshApps() }) { Text("Обновить") }
        }
        if (ui.appsBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
        val list = ui.apps.filter { it.rxBytes + it.txBytes > 0 }
        LazyColumn(Modifier.fillMaxSize()) {
            items(list, key = { it.pkg }) { a ->
                ListItem(
                    headlineContent = { Text(a.label, maxLines = 1) },
                    supportingContent = {
                        Text("↓ ${fmtBytes(a.rxBytes)}   ↑ ${fmtBytes(a.txBytes)}   ${a.pkg}", style = MaterialTheme.typography.bodySmall)
                    },
                    modifier = Modifier.clickable { actions.pcapdroid(a.pkg.takeIf { it.contains('.') && !it.contains(' ') }) },
                )
                HorizontalDivider()
            }
        }
    }
}

/** DNS journal: which app resolved which domain (local DNS VPN, no root). */
@Composable
fun DnsPanel(vm: MainViewModel, actions: UiActions) {
    val items by vm.dns.collectAsStateWithLifecycle()
    val running by vm.dnsVpnRunning.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (running) {
                OutlinedButton(onClick = actions.stopDnsVpn) { Text("Выключить") }
                Text("DNS-журнал работает", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
            } else {
                Button(onClick = actions.startDnsVpn) { Text("Включить DNS-журнал") }
                Spacer(Modifier.weight(1f))
            }
            TextButton(onClick = { vm.clearDns() }) { Text("Очистить") }
        }
        if (!running && items.isEmpty()) {
            Text(
                "Показывает, к каким доменам обращается каждое приложение и какие IP получает. " +
                    "Работает без root: Android поднимет локальный VPN (значок ключа), через него идут " +
                    "только DNS-запросы, остальной трафик — напрямую. Одновременно может работать только " +
                    "один VPN. Если в настройках включён «Частный DNS» с конкретным сервером, запросы идут " +
                    "в обход — поставь «Автоматически».",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(12.dp),
            )
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(items) { e ->
                ListItem(
                    headlineContent = { Text(e.domain, maxLines = 2) },
                    supportingContent = {
                        Text(
                            "${fmtTime(e.time)} · ${e.app} · ${e.qtype}" +
                                if (e.ips.isNotEmpty()) "\n→ ${e.ips.joinToString(", ")}" else "",
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    },
                )
                HorizontalDivider()
            }
        }
    }
}

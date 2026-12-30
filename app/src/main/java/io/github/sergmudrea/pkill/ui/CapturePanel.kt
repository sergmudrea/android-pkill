@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.sergmudrea.pkill.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import io.github.sergmudrea.pkill.net.capture.CapPacket
import io.github.sergmudrea.pkill.net.capture.CaptureStore
import io.github.sergmudrea.pkill.net.capture.CaptureVpnService
import io.github.sergmudrea.pkill.net.capture.Flow
import io.github.sergmudrea.pkill.net.capture.Sniff
import io.github.sergmudrea.pkill.proc.fmtBytes

/** Built-in sniffer: start/stop, per-connection list, packets with hex dump, save .pcap. */
@Composable
fun CapturePanel(vm: MainViewModel, actions: UiActions) {
    val active by CaptureVpnService.active.collectAsStateWithLifecycle()
    val target by CaptureVpnService.target.collectAsStateWithLifecycle()
    val ver by CaptureStore.version.collectAsStateWithLifecycle()
    var pick by remember { mutableStateOf<String?>(null) }
    var picker by remember { mutableStateOf(false) }
    var openFlow by remember { mutableStateOf<Flow?>(null) }
    val flows = remember(ver) { CaptureStore.flowsSnapshot() }

    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
            val who = (if (active) target else pick)?.let { vm.appLabel(it) ?: it } ?: "все приложения"
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (active) {
                    Button(
                        onClick = actions.stopCapture,
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    ) { Text("■ Остановить") }
                } else {
                    Button(onClick = { actions.pcapdroid(pick) }) { Text("● Начать захват") }
                    OutlinedButton(onClick = { picker = true }) { Text("Приложение…") }
                }
            }
            Text(
                "${if (active) "Идёт захват" else "Цель"}: $who · пакетов ${CaptureStore.totalPackets} · ${fmtBytes(CaptureStore.totalBytes)} · соединений ${flows.size}",
                style = MaterialTheme.typography.labelMedium,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = actions.saveCapture, enabled = CaptureStore.pcapFile != null && CaptureStore.totalPackets > 0) {
                    Text("Сохранить .pcap")
                }
                TextButton(onClick = { CaptureStore.clear() }) { Text("Очистить список") }
            }
            if (!active && flows.isEmpty()) {
                Text(
                    "Свой сниффер: без root, через локальный VPN (значок ключа). Видно, какое приложение, на какой сайт " +
                        "(имя из DNS / TLS / HTTP), сколько байт туда и обратно, и каждый пакет в hex. HTTPS зашифрован — " +
                        "видно куда, но не что внутри. «Сохранить .pcap» — файл для Wireshark на компьютере.\n\n" +
                        "Совет: выбери одно приложение — так надёжнее и меньше лишнего. Не перехватываются IPv6 и ping. " +
                        "Одновременно работает только один VPN (DNS-журнал на время захвата выключится).",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(flows, key = { it.key }) { f ->
                val app = if (f.uid >= 0) vm.uidName(f.uid).let { n -> vm.appLabel(n) ?: n } else (target?.let { vm.appLabel(it) ?: it } ?: "?")
                ListItem(
                    headlineContent = { Text("${f.host ?: f.remoteIp}:${f.remotePort}", maxLines = 1) },
                    supportingContent = {
                        Text(
                            "$app · ${f.proto} · ↑ ${fmtBytes(f.up)} ↓ ${fmtBytes(f.down)} · ${f.packets} пак. · ${fmtTime(f.last).substringAfter(' ')}" +
                                if (f.host != null) "\n${f.remoteIp}" else "",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    },
                    modifier = Modifier.clickable { openFlow = f },
                )
                HorizontalDivider()
            }
        }
    }

    if (picker) AppPicker(vm, onPick = { pick = it; picker = false }, onDismiss = { picker = false })
    openFlow?.let { f -> FlowDialog(f) { openFlow = null } }
}

@Composable
private fun AppPicker(vm: MainViewModel, onPick: (String?) -> Unit, onDismiss: () -> Unit) {
    var q by remember { mutableStateOf("") }
    val apps = remember { vm.launchableApps() }
    val shown = apps.filter { q.isBlank() || it.second.contains(q, true) || it.first.contains(q, true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Чей трафик ловить?") },
        text = {
            Column {
                OutlinedTextField(value = q, onValueChange = { q = it }, singleLine = true, label = { Text("поиск") })
                Spacer(Modifier.size(6.dp))
                LazyColumn(Modifier.heightIn(max = 380.dp)) {
                    item {
                        ListItem(headlineContent = { Text("Все приложения") }, modifier = Modifier.clickable { onPick(null) })
                    }
                    items(shown, key = { it.first }) { (pkg, label) ->
                        ListItem(
                            headlineContent = { Text(label, maxLines = 1) },
                            supportingContent = { Text(pkg, style = MaterialTheme.typography.bodySmall, maxLines = 1) },
                            modifier = Modifier.clickable { onPick(pkg) },
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Закрыть") } },
    )
}

@Composable
private fun FlowDialog(f: Flow, onDismiss: () -> Unit) {
    val packets = remember(f.key, f.packets) { CaptureStore.packetsOf(f.key) }
    var open by remember { mutableStateOf<CapPacket?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${f.host ?: f.remoteIp}:${f.remotePort}") },
        text = {
            Column {
                Text(
                    "${f.proto} · ↑ ${fmtBytes(f.up)} ↓ ${fmtBytes(f.down)} · ${f.packets} пакетов · с ${fmtTime(f.start)}\n" +
                        "↑ — от приложения в сеть, ↓ — из сети в приложение. Нажми на пакет — содержимое.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.size(6.dp))
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(packets) { p ->
                        Column(Modifier.fillMaxWidth().clickable { open = if (open === p) null else p }.padding(vertical = 4.dp)) {
                            Text(
                                "${fmtTime(p.time).substringAfter(' ')} ${if (p.up) "↑" else "↓"} ${p.len} Б  ${p.info}",
                                fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.bodySmall,
                            )
                            if (open === p) {
                                SelectionContainer {
                                    Text(
                                        if (p.payload.isEmpty()) "(без данных — служебный пакет)" else Sniff.hexDump(p.payload),
                                        fontFamily = FontFamily.Monospace,
                                        style = MaterialTheme.typography.labelSmall,
                                    )
                                }
                            }
                        }
                        HorizontalDivider()
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Закрыть") } },
    )
}

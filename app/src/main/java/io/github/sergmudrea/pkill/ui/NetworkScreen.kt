@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.sergmudrea.pkill.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.sergmudrea.pkill.proc.Conn
import io.github.sergmudrea.pkill.proc.fmtBytes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.InetAddress

private enum class NetMode(val ru: String) { CONNS("соединения"), PACKETS("пакеты"), TRAFFIC("трафик"), DNS("DNS") }

private enum class NetFilter(val ru: String) { REMOTE("внешние"), LISTEN("слушают порт"), ALL("все") }

@Composable
fun NetworkScreen(vm: MainViewModel, actions: UiActions) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val backend by vm.backend.collectAsStateWithLifecycle()
    var mode by rememberSaveable { mutableStateOf(if (backend == null) NetMode.DNS else NetMode.CONNS) }
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            NetMode.entries.forEach { m -> FilterChip(selected = mode == m, onClick = { mode = m }, label = { Text(m.ru) }) }
        }
        when (mode) {
            NetMode.CONNS -> if (backend == null) {
                Text(
                    "Список соединений по процессам — с root или встроенным adb. Без них: «пакеты» (свой сниффер), " +
                        "«трафик» и «DNS».",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(12.dp),
                )
                OutlinedButton(onClick = { mode = NetMode.PACKETS }, modifier = Modifier.padding(horizontal = 12.dp)) {
                    Text("Открыть сниффер пакетов")
                }
            } else {
                ConnectionsPanel(vm)
            }
            NetMode.PACKETS -> CapturePanel(vm, actions)
            NetMode.TRAFFIC -> TrafficPanel(vm, actions)
            NetMode.DNS -> DnsPanel(vm, actions)
        }
    }
}

@Composable
private fun ConnectionsPanel(vm: MainViewModel) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    var live by rememberSaveable { mutableStateOf(true) }
    var filter by rememberSaveable { mutableStateOf(NetFilter.REMOTE) }
    val hosts = remember { mutableStateMapOf<String, String>() }
    val scope = rememberCoroutineScope()

    // Auto-refresh only while this tab is on screen: nothing runs in the background.
    val settings by vm.settings.collectAsStateWithLifecycle()
    LaunchedEffect(live, settings.netRefreshSec) {
        vm.refreshNet()
        while (live) {
            delay(settings.netRefreshSec * 1000L)
            vm.refreshNet()
        }
    }

    val net = ui.net
    val byPidName = remember(ui.procs) { ui.procs.associate { it.pid to it.name } }
    val list = remember(net, filter) {
        net?.conns.orEmpty().filter {
            when (filter) {
                NetFilter.REMOTE -> it.isRemote && !it.isLoopback
                NetFilter.LISTEN -> it.state == "LISTEN" || (it.state == "UNCONN" && it.localPort != 0)
                NetFilter.ALL -> true
            }
        }.sortedWith(compareBy<Conn> { it.uid }.thenBy { it.remoteIp })
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Switch(checked = live, onCheckedChange = { live = it })
            Text(if (live) "обновление каждые ${settings.netRefreshSec} с" else "пауза", style = MaterialTheme.typography.labelMedium)
            OutlinedButton(onClick = { vm.refreshNet() }) { Text("Обновить") }
        }
        Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            NetFilter.entries.forEach { f -> FilterChip(selected = filter == f, onClick = { filter = f }, label = { Text(f.ru) }) }
        }
        Text(
            buildString {
                append("${list.size} соединений")
                if (net != null) append(if (net.perPid) " · точно по PID (root)" else " · по приложению (uid)")
                append(" · нажми на адрес — узнать имя хоста")
            },
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 12.dp),
        )
        if (ui.netBusy && net == null) LinearProgressIndicator(Modifier.fillMaxWidth())

        LazyColumn(Modifier.fillMaxSize()) {
            items(list) { c ->
                val who = c.pid?.let { pid -> byPidName[pid]?.let { "$it ($pid)" } } ?: vm.uidName(c.uid)
                val traffic = net?.traffic?.get(c.uid)
                ListItem(
                    headlineContent = { Text(who, maxLines = 1) },
                    supportingContent = {
                        Text(
                            buildString {
                                append("${c.proto} ${c.local} → ${c.remote}  ${c.state}")
                                (hosts[c.remoteIp] ?: io.github.sergmudrea.pkill.net.DnsLog.hostFor(c.remoteIp))?.let { append("\n= $it") }
                                traffic?.let { append("\n↓ ${fmtBytes(it.rxBytes)} ↑ ${fmtBytes(it.txBytes)} (весь uid)") }
                            },
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    },
                    modifier = Modifier.clickable(enabled = c.isRemote) {
                        if (hosts.containsKey(c.remoteIp)) return@clickable
                        hosts[c.remoteIp] = "…"
                        scope.launch {
                            hosts[c.remoteIp] = withContext(Dispatchers.IO) {
                                runCatching { InetAddress.getByName(c.remoteIp).canonicalHostName }.getOrDefault("не определилось")
                            }
                        }
                    },
                )
                HorizontalDivider()
            }
        }
    }
}

@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.sergmudrea.pkill.ui

import io.github.sergmudrea.pkill.tr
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

private enum class NetMode(val ru: String) { CONNS(tr("net.001")), PACKETS(tr("net.002")), TRAFFIC(tr("net.003")), DNS("DNS") }

private enum class NetFilter(val ru: String) { REMOTE(tr("net.004")), LISTEN(tr("net.005")), ALL(tr("net.006")) }

@Composable
fun NetworkScreen(vm: MainViewModel, actions: UiActions) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val backend by vm.backend.collectAsStateWithLifecycle()
    var mode by rememberSaveable { mutableStateOf(if (backend == null) NetMode.DNS else NetMode.CONNS) }
    Column(Modifier.fillMaxSize()) {
        FirewallCard(vm, actions)
        Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            NetMode.entries.forEach { m -> FilterChip(selected = mode == m, onClick = { mode = m }, label = { Text(m.ru) }) }
        }
        when (mode) {
            NetMode.CONNS -> if (backend == null) {
                Text(
                    tr("net.007"),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(12.dp),
                )
                OutlinedButton(onClick = { mode = NetMode.PACKETS }, modifier = Modifier.padding(horizontal = 12.dp)) {
                    Text(tr("net.008"))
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
            Text(if (live) tr("net.009", settings.netRefreshSec) else tr("net.010"), style = MaterialTheme.typography.labelMedium)
            OutlinedButton(onClick = { vm.refreshNet() }) { Text(tr("guide.011")) }
        }
        Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            NetFilter.entries.forEach { f -> FilterChip(selected = filter == f, onClick = { filter = f }, label = { Text(f.ru) }) }
        }
        Text(
            buildString {
                append(tr("net.011", list.size))
                if (net != null) append(if (net.perPid) tr("net.012") else tr("net.013"))
                append(tr("net.014"))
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
                                traffic?.let { append(tr("net.015", fmtBytes(it.rxBytes), fmtBytes(it.txBytes))) }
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
                                runCatching { InetAddress.getByName(c.remoteIp).canonicalHostName }.getOrDefault(tr("net.016"))
                            }
                        }
                    },
                )
                HorizontalDivider()
            }
        }
    }
}


/** "No internet" list at the top of the Network tab: which apps are cut off, with a one-tap "allow". */
@Composable
private fun FirewallCard(vm: MainViewModel, actions: UiActions) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val on by io.github.sergmudrea.pkill.net.FirewallVpnService.active.collectAsStateWithLifecycle()
    if (s.netBlocked.isEmpty()) {
        Text(
            tr("fw.empty"),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
        )
        return
    }
    androidx.compose.material3.Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
        Column(Modifier.padding(12.dp)) {
            Text(tr("fw.title", s.netBlocked.size), style = MaterialTheme.typography.titleSmall)
            Text(
                if (on) tr("fw.running") else tr("fw.stopped"),
                style = MaterialTheme.typography.bodySmall,
                color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            )
            if (!on) androidx.compose.material3.TextButton(onClick = actions.applyFirewall) { Text(tr("fw.start")) }
            s.netBlocked.sorted().forEach { pkg ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                    AppIcon(pkg, vm.appLabel(pkg) ?: pkg, 28.dp)
                    androidx.compose.foundation.layout.Spacer(Modifier.padding(start = 8.dp))
                    Text(vm.appLabel(pkg) ?: pkg, modifier = Modifier.weight(1f), maxLines = 1)
                    androidx.compose.material3.TextButton(onClick = { vm.setNetBlocked(pkg, false, actions.applyFirewall) }) { Text(tr("fw.allow")) }
                }
            }
        }
    }
}

@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.sergmudrea.pkill.ui

import io.github.sergmudrea.pkill.tr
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
        m >= 60 -> tr("noroot.001", m / 60, m % 60)
        m > 0 -> tr("noroot.002", m)
        ms > 0 -> tr("noroot.003")
        else -> "—"
    }
}

@Composable
fun UsageAccessCard(actions: UiActions) {
    Card(Modifier.fillMaxWidth().padding(12.dp)) {
        Column(Modifier.padding(16.dp)) {
            Text(tr("noroot.004"), style = MaterialTheme.typography.titleMedium)
            Text(
                tr("noroot.005"),
                style = MaterialTheme.typography.bodySmall,
            )
            Spacer(Modifier.size(8.dp))
            Button(onClick = actions.openUsageAccess) { Text(tr("noroot.006")) }
            Text(
                tr("noroot.007"),
                style = MaterialTheme.typography.bodySmall,
            )
            Spacer(Modifier.size(6.dp))
            Text(
                tr("noroot.008"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(onClick = { actions.openAppSettings("io.github.sergmudrea.pkill") }) { Text(tr("noroot.009")) }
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
                tr("noroot.010", ui.apps.size),
                Modifier.weight(1f),
                style = MaterialTheme.typography.labelLarge,
            )
            TextButton(onClick = { vm.refreshApps() }) { Text(tr("guide.011")) }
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
                                append(tr("noroot.011", fmtBytes(a.rxBytes), fmtBytes(a.txBytes), fmtDuration(a.foregroundMs)))
                                if (a.lastUsed > 0) append(" · ${fmtTime(a.lastUsed)}")
                                rules[a.pkg]?.let { append(tr("noroot.012", it.policy.ru)) }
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
                    Text(tr("noroot.013"), style = MaterialTheme.typography.bodySmall)
                    PolicyChips(rules[a.pkg]?.policy, allowNone = true) { vm.setRule(a.pkg, it) }
                    Spacer(Modifier.size(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { actions.pcapdroid(a.pkg) }) { Text(tr("noroot.014")) }
                        OutlinedButton(onClick = { actions.openAppSettings(a.pkg) }) { Text(tr("noroot.015")) }
                    }
                    if (ui.owner) {
                        var susp by remember(a.pkg) { mutableStateOf(vm.isSuspended(a.pkg)) }
                        OutlinedButton(onClick = { vm.suspendApp(a.pkg, !susp); susp = vm.isSuspended(a.pkg) }) {
                            Text(if (susp) tr("noroot.016") else tr("noroot.017"))
                        }
                    }
                    Text(
                        tr("noroot.018"),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            },
            confirmButton = { TextButton(onClick = { selected = null }) { Text(tr("app.012")) } },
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
            Text(tr("noroot.019"), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
            TextButton(onClick = { vm.refreshApps() }) { Text(tr("guide.011")) }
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
                OutlinedButton(onClick = actions.stopDnsVpn) { Text(tr("noroot.020")) }
                Text(tr("noroot.021"), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
            } else {
                Button(onClick = actions.startDnsVpn) { Text(tr("noroot.022")) }
                Spacer(Modifier.weight(1f))
            }
            TextButton(onClick = { vm.clearDns() }) { Text(tr("noroot.023")) }
        }
        if (!running && items.isEmpty()) {
            Text(
                tr("noroot.024"),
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

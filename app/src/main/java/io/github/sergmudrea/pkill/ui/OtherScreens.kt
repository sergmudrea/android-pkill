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
    ALL(tr("screens.001"), null),
    STARTS(tr("screens.002"), setOf("am_proc_start", "native", "u_fgs_start", "u_fgs_stop", "sec_proc_start", "sec_adb")),
    DEATHS(tr("screens.003"), setOf("am_proc_died", "am_kill", "am_crash", "am_anr", "am_low_memory")),
    UI(tr("screens.004"), setOf(
        "am_on_resume_called", "wm_on_resume_called", "screen_toggled", "notification_enqueue",
        "u_open", "u_screen_on", "u_screen_off", "u_lock", "u_unlock", "u_boot", "u_shutdown",
    )),
    NET(tr("screens.005"), setOf("net", "dns")),
    AUDIO(tr("events.025"), setOf("bt")),
    DECISIONS(tr("screens.006"), emptySet()),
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
        AskAllCard(vm)
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                when {
                    !settings.monitorEnabled -> tr("screens.007")
                    settings.passive -> tr("screens.008", items.size)
                    else -> tr("screens.009", items.size)
                },
                Modifier.weight(1f),
                style = MaterialTheme.typography.labelLarge,
            )
            TextButton(onClick = { vm.showBootLog() }) { Text(tr("screens.010")) }
            TextButton(onClick = { vm.clearLog() }) { Text(tr("noroot.023")) }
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
                    Text(tr("screens.011"), style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.size(8.dp))
                    PolicyChips(rules[key]?.policy, allowNone = true) { vm.setRule(key, it) }
                }
            },
            confirmButton = { TextButton(onClick = { selected = null }) { Text(tr("screens.012")) } },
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
                label = { Text(tr("screens.013")) },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            Button(onClick = { vm.setRule(newKey, Policy.ASK); newKey = "" }, enabled = newKey.isNotBlank()) {
                Text(tr("screens.014"))
            }
        }
        Text(
            tr("screens.015"),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 12.dp),
        )
        LazyColumn(Modifier.fillMaxSize()) {
            items(rules.values.sortedBy { it.key }, key = { it.key }) { r ->
                Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(r.key, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                        IconButton(onClick = { vm.setRule(r.key, null) }) { Icon(Icons.Default.Delete, tr("screens.016")) }
                    }
                    PolicyChips(r.policy, allowNone = false) { vm.setRule(r.key, it) }
                    if (r.key.contains('.')) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Switch(checked = r.harden, onCheckedChange = { vm.setHarden(r.key, it) })
                            Text(tr("screens.017"), style = MaterialTheme.typography.bodySmall)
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
fun DeviceOwnerSection(vm: MainViewModel) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    var expanded by rememberSaveable { mutableStateOf(false) }
    var confirmSet by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }

    Row(
        Modifier.fillMaxWidth().clickable { expanded = !expanded },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            tr("screens.018") + if (ui.owner) "✓" else "",
            Modifier.weight(1f),
            style = MaterialTheme.typography.titleMedium,
        )
        Text(if (expanded) "▲" else "▼")
    }
    if (!expanded) return
    Text(
        tr("screens.019"),
        style = MaterialTheme.typography.bodySmall,
    )
    if (ui.owner) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(checked = ui.ownerLogging, onCheckedChange = { vm.setOwnerLogging(it) })
            Text(tr("screens.020"), style = MaterialTheme.typography.bodyMedium)
        }
        Text(
            tr("screens.021"),
            style = MaterialTheme.typography.bodySmall,
        )
        TextButton(onClick = { confirmClear = true }) { Text(tr("screens.022")) }
    } else {
        Text(
            tr("screens.023"),
            style = MaterialTheme.typography.bodySmall,
        )
        OutlinedButton(onClick = { confirmSet = true }) { Text(tr("screens.024")) }
    }

    if (confirmSet) {
        AlertDialog(
            onDismissRequest = { confirmSet = false },
            title = { Text(tr("screens.025")) },
            text = {
                Text(
                    tr("screens.026"),
                )
            },
            confirmButton = { TextButton(onClick = { confirmSet = false; vm.becomeOwner() }) { Text(tr("screens.027")) } },
            dismissButton = { TextButton(onClick = { confirmSet = false }) { Text(tr("screens.028")) } },
        )
    }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(tr("screens.029")) },
            text = { Text(tr("screens.030")) },
            confirmButton = { TextButton(onClick = { confirmClear = false; vm.releaseOwner() }) { Text(tr("screens.031")) } },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text(tr("screens.028")) } },
        )
    }
}

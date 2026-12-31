@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.sergmudrea.pkill.ui

import io.github.sergmudrea.pkill.tr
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.sergmudrea.pkill.monitor.Sig
import io.github.sergmudrea.pkill.proc.Explanation
import io.github.sergmudrea.pkill.proc.ProcInfo
import io.github.sergmudrea.pkill.proc.ProcKind
import io.github.sergmudrea.pkill.proc.fmtBytes
import io.github.sergmudrea.pkill.proc.Grouping
import io.github.sergmudrea.pkill.proc.ProcGroup
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateMapOf
import io.github.sergmudrea.pkill.rules.Policy
import io.github.sergmudrea.pkill.rules.Rule

enum class ProcFilter(val ru: String) {
    HIDDEN(tr("procs.001")),
    SUSPICIOUS(tr("procs.002")),
    APPS(tr("procs.003")),
    NATIVE(tr("procs.004")),
    KERNEL(tr("essentials.019")),
    ALL(tr("procs.005")),
}

enum class ProcSort(val ru: String) { RISK(tr("procs.006")), MEMORY(tr("procs.007")), CPU(tr("tm.cpu")), NET(tr("events.014")), NAME(tr("procs.008")) }

private fun ProcInfo.matches(f: ProcFilter): Boolean = when (f) {
    ProcFilter.ALL -> true
    ProcFilter.HIDDEN -> kind != ProcKind.KERNEL && !foreground
    ProcFilter.SUSPICIOUS -> suspicious
    ProcFilter.APPS -> isApp
    ProcFilter.NATIVE -> kind == ProcKind.NATIVE
    ProcFilter.KERNEL -> kind == ProcKind.KERNEL
}

@Composable
fun ProcessesScreen(vm: MainViewModel, actions: UiActions) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val rules by vm.rules.collectAsStateWithLifecycle()
    val backend by vm.backend.collectAsStateWithLifecycle()
    // No root/Shizuku: show what Usage access can give instead of an empty list.
    if (backend == null && ui.procs.isEmpty() && !ui.scanning) {
        Column(Modifier.fillMaxSize()) {
            Text(
                tr("procs.009"),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            )
            if (ui.usageAccess) {
                OutlinedButton(onClick = { vm.prepareClean() }, modifier = Modifier.padding(horizontal = 12.dp)) {
                    Text(tr("procs.010"))
                }
            }
            AppsPanel(vm, actions)
        }
        ui.cleanPlan?.let { plan -> CleanDialog(vm, plan) }
        return
    }
    var query by rememberSaveable { mutableStateOf("") }
    val settings by vm.settings.collectAsStateWithLifecycle()
    var filter by rememberSaveable {
        mutableStateOf(ProcFilter.entries.firstOrNull { it.name == settings.defaultFilter } ?: ProcFilter.HIDDEN)
    }
    var sort by rememberSaveable {
        mutableStateOf(ProcSort.entries.firstOrNull { it.name == settings.defaultSort } ?: ProcSort.RISK)
    }
    var selected by remember { mutableStateOf<ProcInfo?>(null) }

    val expert = settings.expertMode
    // Simple mode: apps only by default, no native/kernel filters; experts see everything.
    val filters = if (expert) ProcFilter.entries else listOf(ProcFilter.APPS, ProcFilter.HIDDEN, ProcFilter.SUSPICIOUS, ProcFilter.ALL)
    LaunchedEffect(expert) { if (filter !in filters) filter = ProcFilter.APPS }
    val shown = remember(ui.procs, query, filter, sort, settings.showKernel, expert) {
        val q = query.trim()
        val list = ui.procs.filter { it.matches(filter) }
            .filter { settings.showKernel || filter == ProcFilter.KERNEL || it.kind != ProcKind.KERNEL }
            .filter { expert || filter != ProcFilter.ALL || it.kind != ProcKind.KERNEL }
            .filter {
            q.isEmpty() || it.name.contains(q, true) || it.args.contains(q, true) || it.pid.toString() == q ||
                vm.appLabel(it.name)?.contains(q, true) == true
        }
        when (sort) {
            ProcSort.RISK -> list
            ProcSort.MEMORY -> list.sortedByDescending { it.rssKb }
            ProcSort.CPU -> list.sortedByDescending { it.cpuPct }
            ProcSort.NET -> list.sortedByDescending { it.conns }
            ProcSort.NAME -> list.sortedBy { it.name }
        }
    }
    val totalMb = remember(shown) { shown.sumOf { it.rssKb } / 1024 }

    Column(Modifier.fillMaxSize()) {
        OutlinedTextField(
            value = query, onValueChange = { query = it },
            leadingIcon = { Icon(Icons.Default.Search, null) },
            placeholder = { Text(tr("procs.011")) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
        )
        Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            filters.forEach { f ->
                val n = ui.procs.count { it.matches(f) && (expert || f != ProcFilter.ALL || it.kind != ProcKind.KERNEL) }
                FilterChip(selected = filter == f, onClick = { filter = f }, label = { Text("${f.ru} $n") })
            }
        }
        // Two rows so long labels never squeeze into a column of letters on narrow screens.
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(onClick = { vm.scan(false) }, enabled = !ui.scanning, modifier = Modifier.weight(1f)) {
                Text(tr("guide.011"), maxLines = 1)
            }
            if (expert) OutlinedButton(onClick = { vm.scan(true) }, enabled = !ui.scanning, modifier = Modifier.weight(1f)) {
                Text(tr("procs.012"), maxLines = 1)
            }
        }
        Button(
            onClick = { vm.prepareClean() },
            enabled = !ui.scanning && !ui.cleaning,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
        ) { Text(tr("procs.010"), maxLines = 1) }
        if (ui.deep) Text(
            tr("procs.013", ui.hiddenCount),
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 12.dp),
        )
        if (ui.cleaning) LinearProgressIndicator(Modifier.fillMaxWidth())
        Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(tr("procs.014", shown.size, totalMb), style = MaterialTheme.typography.labelMedium)
            ProcSort.entries.forEach { o ->
                FilterChip(selected = sort == o, onClick = { sort = o }, label = { Text(o.ru) })
            }
        }
        if (ui.scanning) LinearProgressIndicator(Modifier.fillMaxWidth())
        ui.error?.let {
            Text(
                tr("procs.015", it),
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(12.dp),
            )
        }
        val groups = remember(shown, settings.groupProcs, ui.events) {
            if (!settings.groupProcs) emptyList()
            else shown.groupBy { Grouping.group(it, ui.events[it.pid]) }.toList().sortedBy { it.first.ordinal }
        }
        LazyColumn(Modifier.fillMaxSize()) {
            if (!settings.groupProcs) {
                items(shown, key = { it.pid }) { p ->
                    ProcRow(p, rules[p.name] ?: rules[p.ruleKey], vm.appLabel(p.name), ui.events[p.pid], expert) { selected = p }
                }
            } else {
                groups.forEach { (g, list) ->
                    val collapsed = g.name in settings.collapsedGroups
                    item(key = "g_" + g.name) {
                        GroupHeader(g, list.size, list.sumOf { it.rssKb }, collapsed) { vm.toggleGroup(g.name) }
                    }
                    if (!collapsed) {
                        items(list, key = { it.pid }) { p ->
                            ProcRow(p, rules[p.name] ?: rules[p.ruleKey], vm.appLabel(p.name), ui.events[p.pid], expert) { selected = p }
                        }
                    }
                }
            }
        }
    }

    ui.cleanPlan?.let { plan -> CleanDialog(vm, plan) }

    selected?.let { p -> ProcessSheet(vm, actions, p, rules[p.ruleKey]) { selected = null } }
}

@Composable
private fun GroupHeader(g: ProcGroup, count: Int, memKb: Long, collapsed: Boolean, onToggle: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth().clickable(onClick = onToggle)) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("${if (collapsed) "▶" else "▼"}  ${g.ru} · $count · ${fmtBytes(memKb * 1024)}", style = MaterialTheme.typography.titleSmall)
                Text(g.hint, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun CleanDialog(vm: MainViewModel, plan: List<CleanTarget>) {
    // Apps that Android restarts at once are unticked by default: closing them only wastes battery.
    val picked = remember(plan) { mutableStateMapOf<String, Boolean>().apply { plan.forEach { put(it.pkg, !it.returns) } } }
    val total = plan.filter { picked[it.pkg] == true }.sumOf { it.memKb }
    AlertDialog(
        onDismissRequest = { vm.cancelClean() },
        title = { Text(tr("guide.021")) },
        text = {
            Column {
                Text(
                    tr("procs.016", picked.count { it.value }, plan.size) +
                        (if (total > 0) tr("procs.017", fmtBytes(total * 1024)) else "") +
                        tr("procs.018"),
                    style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.size(6.dp))
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(plan, key = { it.pkg }) { t ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = picked[t.pkg] == true, onCheckedChange = { picked[t.pkg] = it })
                            Column(Modifier.weight(1f)) {
                                Text(t.label, maxLines = 1, style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    t.pkg + if (t.memKb > 0) " · ${fmtBytes(t.memKb * 1024)}" else "",
                                    maxLines = 1,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                if (t.returns) Text(
                                    tr("respawn.badge"),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.tertiary,
                                )
                            }
                            TextButton(onClick = { vm.keepForever(t.pkg); picked.remove(t.pkg) }) { Text("📌") }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { vm.clean(picked.filterValues { it }.keys.toList()) }) { Text(tr("noroot.023")) }
        },
        dismissButton = { TextButton(onClick = { vm.cancelClean() }) { Text(tr("screens.028")) } },
    )
}

@Composable
private fun startLine(e: io.github.sergmudrea.pkill.proc.StartEvent?): String? {
    e ?: return null
    val why = when {
        "service" in e.type -> tr("procs.019")
        "broadcast" in e.type -> tr("procs.020")
        "provider" in e.type -> tr("procs.021")
        "activity" in e.type -> tr("events.010")
        else -> e.type
    }
    val comp = e.component.substringAfter('/').substringAfterLast('.').ifBlank { e.component }
    return tr("procs.022", why, comp.take(40), fmtTime(e.timeMs).substringAfter(' '))
}

@Composable
private fun ProcRow(
    p: ProcInfo, rule: Rule?, label: String?, start: io.github.sergmudrea.pkill.proc.StartEvent?, expert: Boolean, onClick: () -> Unit,
) {
    val color = if (p.suspicious) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    ListItem(
        leadingContent = { AppIcon(p.pkg, label ?: p.name.substringAfterLast('/'), 40.dp) },
        headlineContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (p.suspicious) Icon(Icons.Default.Warning, null, tint = color, modifier = Modifier.size(16.dp))
                Text(label ?: p.name.substringAfterLast('/'), color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        },
        supportingContent = {
            Text(
                buildString {
                    // Simple mode: what a person cares about. Expert mode: the technical details too.
                    if (expert) {
                        if (label != null) append(p.name).append('\n')
                        append("PID ${p.pid} · UID ${p.uid} · ${p.kind.ru}")
                    } else {
                        append(p.kind.ru)
                    }
                    if (p.rssKb > 0) append(" · ${fmtBytes(p.rssKb * 1024)}")
                    if (p.cpuPct >= 0.5f) append(" · CPU ${"%.0f".format(p.cpuPct)}%")
                    if (p.conns > 0) append(" · 🌐 ${p.conns}")
                    startLine(start)?.let { append("\n$it") } ?: p.amState?.takeIf { expert }?.let { append("\n$it") }
                    val fl = p.flags.filter { it.severity >= if (expert) 1 else 2 }
                    if (fl.isNotEmpty()) append("\n⚠ " + fl.joinToString("; ") { it.ru })
                },
                style = MaterialTheme.typography.bodySmall,
                maxLines = if (expert) 5 else 3,
                overflow = TextOverflow.Ellipsis,
            )
        },
        trailingContent = { rule?.let { Text(it.policy.ru, style = MaterialTheme.typography.labelSmall) } },
        modifier = Modifier.clickable(onClick = onClick),
    )
    HorizontalDivider()
}

@Composable
internal fun KV(k: String, v: String?) {
    if (v.isNullOrBlank()) return
    Text(k, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
    SelectionContainer { Text(v, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) }
    Spacer(Modifier.size(4.dp))
}

@Composable
fun PolicyChips(current: Policy?, allowNone: Boolean, onPick: (Policy?) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (allowNone) FilterChip(selected = current == null, onClick = { onPick(null) }, label = { Text(tr("procs.023")) })
        Policy.entries.forEach { pol ->
            FilterChip(selected = current == pol, onClick = { onPick(pol) }, label = { Text(pol.ru) })
        }
    }
}

@Composable
private fun ProcessSheet(vm: MainViewModel, actions: UiActions, p: ProcInfo, rule: Rule?, onDismiss: () -> Unit) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var expl by remember(p.pid) { mutableStateOf<Explanation?>(null) }
    var confirmDisable by remember { mutableStateOf(false) }
    LaunchedEffect(p.pid) { expl = runCatching { vm.explain(p) }.getOrNull() ?: Explanation(emptyList(), null, emptyList(), emptyList(), tr("procs.024")) }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet) {
        Column(
            Modifier.padding(horizontal = 16.dp).padding(bottom = 32.dp).verticalScroll(rememberScrollState()),
        ) {
            val lbl = vm.appLabel(p.name)
            Text(lbl ?: p.name, style = MaterialTheme.typography.titleLarge)
            if (lbl != null) Text(p.name, style = MaterialTheme.typography.bodySmall)
            Text(tr("procs.025", p.kind.ru, p.state), style = MaterialTheme.typography.labelMedium)
            Spacer(Modifier.size(8.dp))
            p.flags.forEach { f ->
                Text(
                    (if (f.severity >= 1) "⚠ " else "• ") + f.ru,
                    color = if (f.severity >= 2) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            Spacer(Modifier.size(8.dp))
            KV("PID / PPID / UID", "${p.pid} / ${p.ppid} / ${p.uid}")
            KV(tr("procs.026"), p.args)
            KV(tr("procs.027"), p.exe ?: tr("procs.028"))
            KV(tr("procs.029"), p.amState)
            KV(tr("procs.030"), if (p.rssKb > 0) fmtBytes(p.rssKb * 1024) else null)

            LivePanel(vm, actions, p)

            if (expl?.alive == false) {
                Text(
                    tr("phantom.banner", p.pid),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.size(8.dp))
            }
            p.pkg?.let { pkg -> WhySection(vm, actions, pkg, pkg in vm.settings.collectAsStateWithLifecycle().value.respawners) }

            Text(tr("procs.031"), style = MaterialTheme.typography.titleMedium)
            val e = expl
            if (e == null) {
                CircularProgressIndicator(Modifier.padding(8.dp))
            } else {
                KV(tr("procs.032"), e.chain.joinToString("  →  ") { "${it.second}(${it.first})" })
                e.start?.let { s ->
                    KV(
                        tr("procs.033"),
                        "${fmtTime(s.timeMs)}  ${s.type}\n${s.component.ifBlank { "—" }}",
                    )
                }
                if (e.boundBy.isNotEmpty()) KV(
                    tr("procs.034"),
                    e.boundBy.joinToString("\n") { b -> vm.appLabel(b.substringBefore(' '))?.let { "$it — $b" } ?: b },
                )
                if (e.broadcasts.isNotEmpty()) KV(
                    tr("procs.035"),
                    e.broadcasts.joinToString("\n") { b ->
                        val sender = b.substringAfter("← ", "")
                        vm.appLabel(sender)?.let { "$b ($it)" } ?: b
                    },
                )
                e.note?.let { Text(it, style = MaterialTheme.typography.bodySmall) }

                Spacer(Modifier.size(8.dp))
                Text(tr("procs.036"), style = MaterialTheme.typography.titleMedium)
                KV(tr("procs.037"), e.memory.joinToString("\n").ifBlank { tr("procs.038") })

                Text(tr("app.002"), style = MaterialTheme.typography.titleMedium)
                e.traffic?.let { KV(tr("procs.039", p.uid), "↓ ${fmtBytes(it.rxBytes)}   ↑ ${fmtBytes(it.txBytes)}") }
                val remote = e.conns.filter { it.isRemote }
                if (e.conns.isEmpty()) {
                    Text(tr("procs.040"), style = MaterialTheme.typography.bodySmall)
                } else {
                    KV(
                        tr("procs.041"),
                        e.conns.take(60).joinToString("\n") { "${it.proto} ${it.local} → ${it.remote} ${it.state}" },
                    )
                }
                if (remote.isNotEmpty()) {
                    val ips = remote.filter { !it.isLoopback }.map { it.remoteIp }.distinct()
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { vm.capture(ips, 15, false) }, enabled = !ui.capturing) { Text(tr("procs.042")) }
                        OutlinedButton(onClick = { vm.capture(ips, 60, true) }, enabled = !ui.capturing) { Text(tr("procs.043")) }
                    }
                    Text(
                        tr("procs.044"),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                p.pkg?.let { pkg ->
                    OutlinedButton(onClick = { actions.pcapdroid(pkg) }) { Text(tr("procs.045")) }
                }
            }

            Spacer(Modifier.size(12.dp))
            Text(tr("procs.046"), style = MaterialTheme.typography.titleMedium)
            val backend by vm.backend.collectAsStateWithLifecycle()
            val root = backend?.type == io.github.sergmudrea.pkill.shell.BackendType.ROOT
            if (root) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { vm.signal(p, Sig.TERM) }) { Text(tr("procs.047")) }
                    Button(
                        onClick = { vm.signal(p, Sig.KILL); onDismiss() },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    ) { Text(tr("procs.048")) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { vm.signal(p, Sig.STOP) }) { Text(tr("procs.049")) }
                    OutlinedButton(onClick = { vm.signal(p, Sig.CONT) }) { Text(tr("procs.050")) }
                }
            } else if (p.pkg != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { vm.signal(p, Sig.TERM) }) { Text(tr("procs.051")) }
                    Button(
                        onClick = { vm.signal(p, Sig.KILL); onDismiss() },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    ) { Text(tr("procs.052")) }
                }
                Text(
                    tr("procs.053"),
                    style = MaterialTheme.typography.bodySmall,
                )
            } else {
                Text(
                    tr("procs.054"),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            p.pkg?.let { pkg ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (root) OutlinedButton(onClick = { vm.forceStop(pkg); onDismiss() }) { Text(tr("procs.052")) }
                    TextButton(onClick = { confirmDisable = true }) { Text(tr("procs.055")) }
                }
                if (ui.owner) {
                    var susp by remember(pkg) { mutableStateOf(vm.isSuspended(pkg)) }
                    OutlinedButton(onClick = { vm.suspendApp(pkg, !susp); susp = vm.isSuspended(pkg) }) {
                        Text(if (susp) tr("noroot.016") else tr("procs.056"))
                    }
                }
            }

            Spacer(Modifier.size(12.dp))
            Text(tr("procs.057", p.ruleKey), style = MaterialTheme.typography.titleMedium)
            PolicyChips(rule?.policy, allowNone = true) { vm.setRule(p.ruleKey, it) }
            if (rule != null && p.pkg != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(checked = rule.harden, onCheckedChange = { vm.setHarden(rule.key, it) })
                    Text(
                        tr("procs.058"),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
    }

    if (confirmDisable) {
        val pkg = p.pkg ?: return
        AlertDialog(
            onDismissRequest = { confirmDisable = false },
            title = { Text(tr("procs.059", pkg)) },
            text = {
                Text(
                    tr("procs.060", pkg),
                )
            },
            confirmButton = {
                TextButton(onClick = { vm.setAppEnabled(pkg, false); confirmDisable = false }) { Text(tr("procs.061")) }
            },
            dismissButton = { TextButton(onClick = { confirmDisable = false }) { Text(tr("screens.028")) } },
        )
    }
}


/**
 * "Why does it come back?": the roles and bindings that make Android restart the app at once.
 * Shown open for apps already seen coming back, otherwise behind a button (it runs a few commands).
 */
@Composable
internal fun WhySection(vm: MainViewModel, actions: UiActions, pkg: String, returns: Boolean) {
    var open by remember(pkg) { mutableStateOf(returns) }
    var reasons by remember(pkg) { mutableStateOf<List<io.github.sergmudrea.pkill.apps.Reason>?>(null) }
    if (open) LaunchedEffect(pkg) { reasons = vm.reasons(pkg) }
    Column(Modifier.padding(bottom = 8.dp)) {
        if (returns) Text(tr("respawn.badge"), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.tertiary)
        if (!open) {
            TextButton(onClick = { open = true }) { Text(tr("why.ask")) }
            return@Column
        }
        Text(tr("why.title"), style = MaterialTheme.typography.titleMedium)
        val list = reasons
        when {
            list == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
            list.isEmpty() -> Text(tr("why.none"), style = MaterialTheme.typography.bodySmall)
            else -> list.forEach { r ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("• " + r.text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    r.settingsAction?.let { a -> TextButton(onClick = { actions.openSettings(a) }) { Text(tr("why.change")) } }
                }
            }
        }
        if (list != null) Text(tr("why.fix"), style = MaterialTheme.typography.bodySmall)
        if (returns) TextButton(onClick = { vm.forgetRespawner(pkg) }) { Text(tr("respawn.forget")) }
    }
}

private enum class DetailCol { PID, NAME, USER, STATE, MEM }

/** Android user name for a uid, like `ps` shows it (u0_a123, system, root …). */
internal fun userName(uid: Int): String {
    val user = uid / 100_000
    val app = uid % 100_000
    return when {
        app >= 90_000 -> "u${user}_i${app - 90_000}"
        app >= 10_000 -> "u${user}_a${app - 10_000}"
        else -> when (app) {
            0 -> "root"; 1000 -> "system"; 1001 -> "radio"; 1002 -> "bluetooth"; 1010 -> "wifi"
            1013 -> "media"; 1021 -> "gps"; 1041 -> "audioserver"; 1047 -> "cameraserver"; 1068 -> "secure_element"
            2000 -> "shell"; 9999 -> "nobody"
            else -> app.toString()
        }.let { if (user > 0) "u$user:$it" else it }
    }
}

/** "Details": every process in one flat table, sortable by any column, like Windows Task Manager. */
@Composable
internal fun DetailsScreen(vm: MainViewModel, actions: UiActions) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val rules by vm.rules.collectAsStateWithLifecycle()
    var col by rememberSaveable { mutableStateOf(DetailCol.MEM) }
    var desc by rememberSaveable { mutableStateOf(true) }
    var query by rememberSaveable { mutableStateOf("") }
    var selected by remember { mutableStateOf<ProcInfo?>(null) }
    LaunchedEffect(Unit) { if (ui.procs.isEmpty()) vm.scan(false) }

    val q = query.trim().lowercase()
    val rows = ui.procs.asSequence()
        .filter { q.isEmpty() || q in it.name.lowercase() || q in it.pid.toString() || q in userName(it.uid) }
        .sortedWith(
            when (col) {
                DetailCol.PID -> compareBy { it.pid }
                DetailCol.NAME -> compareBy { it.name.lowercase() }
                DetailCol.USER -> compareBy<ProcInfo> { it.uid }.thenBy { it.pid }
                DetailCol.STATE -> compareBy<ProcInfo> { it.state }.thenBy { it.pid }
                DetailCol.MEM -> compareBy { it.rssKb }
            },
        ).toList().let { if (desc) it.reversed() else it }

    @Composable
    fun Header(c: DetailCol, label: String, mod: Modifier) {
        Text(
            label + if (col == c) (if (desc) " ▼" else " ▲") else "",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
            modifier = mod.clickable { if (col == c) desc = !desc else { col = c; desc = c == DetailCol.MEM } }.padding(vertical = 6.dp),
        )
    }

    Column(Modifier.fillMaxSize()) {
        OutlinedTextField(
            value = query, onValueChange = { query = it }, singleLine = true,
            placeholder = { Text(tr("procs.011")) },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        )
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(tr("tm.details_count", rows.size, fmtBytes(rows.sumOf { it.rssKb } * 1024)), style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = { vm.scan(false) }, enabled = !ui.scanning) { Text(tr("guide.011")) }
        }
        if (ui.scanning) LinearProgressIndicator(Modifier.fillMaxWidth())
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
            Header(DetailCol.PID, "PID", Modifier.weight(0.16f))
            Header(DetailCol.NAME, tr("procs.008"), Modifier.weight(0.42f))
            Header(DetailCol.USER, tr("tm.user"), Modifier.weight(0.18f))
            Header(DetailCol.STATE, tr("tm.state"), Modifier.weight(0.08f))
            Header(DetailCol.MEM, tr("procs.007"), Modifier.weight(0.16f))
        }
        HorizontalDivider()
        LazyColumn(Modifier.fillMaxSize()) {
            items(rows, key = { it.pid }) { p ->
                Row(
                    Modifier.fillMaxWidth().clickable { selected = p }.padding(horizontal = 12.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val mono = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                    Text(p.pid.toString(), style = mono, modifier = Modifier.weight(0.16f))
                    Text(
                        (if (p.suspicious) "⚠ " else "") + (vm.appLabel(p.name) ?: p.name.substringAfterLast('/')),
                        style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = if (p.suspicious) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(0.42f),
                    )
                    Text(userName(p.uid), style = mono, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(0.18f))
                    Text(p.state, style = mono, modifier = Modifier.weight(0.08f))
                    Text(if (p.rssKb > 0) fmtBytes(p.rssKb * 1024) else "—", style = mono, maxLines = 1, modifier = Modifier.weight(0.16f))
                }
            }
        }
    }
    selected?.let { p -> ProcessSheet(vm, actions, p, rules[p.ruleKey]) { selected = null } }
}


/**
 * "Right now": what the process uses at this moment, refreshed every 2 s while the card is open —
 * CPU, memory, threads, whom it talks to on the internet, and (with the built-in sniffer on) what it sends.
 */
@Composable
internal fun LivePanel(vm: MainViewModel, actions: UiActions, p: ProcInfo) {
    var live by remember(p.pid) { mutableStateOf<MainViewModel.Live?>(null) }
    var noAccess by remember(p.pid) { mutableStateOf(false) }
    LaunchedEffect(p.pid) {
        while (true) {
            val l = vm.live(p)
            if (l == null) { noAccess = true; break }
            live = l
            if (l.gone) break
            kotlinx.coroutines.delay(2000)
        }
    }
    val capOn by io.github.sergmudrea.pkill.net.capture.CaptureVpnService.active.collectAsStateWithLifecycle()
    val capTarget by io.github.sergmudrea.pkill.net.capture.CaptureVpnService.target.collectAsStateWithLifecycle()
    val capVersion by io.github.sergmudrea.pkill.net.capture.CaptureStore.version.collectAsStateWithLifecycle()
    val watching = capOn && (capTarget == null || capTarget == p.pkg)

    androidx.compose.material3.Card(Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
        Column(Modifier.padding(12.dp)) {
            Text(tr("live.title"), style = MaterialTheme.typography.titleMedium)
            val l = live
            when {
                noAccess -> Text(tr("live.noaccess"), style = MaterialTheme.typography.bodySmall)
                l == null -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 6.dp))
                l.gone -> Text(tr("phantom.banner", p.pid), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                else -> {
                    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        LiveNum(tr("tm.cpu"), l.cpuPct?.let { "%.1f%%".format(it) } ?: "…")
                        LiveNum(tr("procs.036"), fmtBytes(l.rssKb * 1024))
                        if (l.swapKb > 0) LiveNum(tr("live.swap"), fmtBytes(l.swapKb * 1024))
                        LiveNum(tr("live.threads"), l.threads.toString())
                    }
                    val conns = l.conns
                    Text(
                        if (conns.isEmpty()) tr("live.net_none") else tr("live.net_n", conns.size),
                        style = MaterialTheme.typography.titleSmall,
                        color = if (conns.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.tertiary,
                    )
                    conns.groupBy { it.remoteIp to it.remotePort }.entries.take(10).forEach { (k, cs) ->
                        val host = vm.hostOf(k.first)
                        Text(
                            "• " + (host?.let { "$it  " } ?: "") + (if (k.first.contains(':')) "[${k.first}]" else k.first) + ":" + k.second +
                                " · " + cs.first().proto.uppercase().removeSuffix("6") + " " + cs.first().state.lowercase() +
                                (if (cs.size > 1) " ×${cs.size}" else ""),
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (conns.isNotEmpty() && conns.none { vm.hostOf(it.remoteIp) != null }) {
                        Text(tr("live.names_hint"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }

            // What it sends: flows from the built-in sniffer for this app.
            val pkg = p.pkg
            if (pkg != null) {
                Spacer(Modifier.size(8.dp))
                if (watching) {
                    val flows = remember(capVersion) {
                        io.github.sergmudrea.pkill.net.capture.CaptureStore.flowsSnapshot().filter { it.uid == p.uid }.take(12)
                    }
                    Text(tr("live.traffic", fmtBytes(flows.sumOf { it.up }), fmtBytes(flows.sumOf { it.down })), style = MaterialTheme.typography.titleSmall)
                    if (flows.isEmpty()) Text(tr("live.traffic_wait"), style = MaterialTheme.typography.bodySmall)
                    val now = System.currentTimeMillis()
                    flows.forEach { f ->
                        Text(
                            "• " + (f.host ?: f.remoteIp) + ":" + f.remotePort + "  ↑ " + fmtBytes(f.up) + "  ↓ " + fmtBytes(f.down) +
                                "  · " + tr("live.ago", ((now - f.last) / 1000).coerceAtLeast(0)) + (f.note?.let { "\n   $it" } ?: ""),
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 2, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    TextButton(onClick = actions.stopCapture) { Text(tr("capture.001")) }
                } else {
                    OutlinedButton(onClick = { actions.pcapdroid(pkg) }) { Text(tr("live.watch")) }
                    Text(tr("live.watch_hint"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun LiveNum(title: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = MaterialTheme.typography.titleMedium)
        Text(title, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

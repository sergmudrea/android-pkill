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
    HIDDEN("Скрытые / фон"),
    SUSPICIOUS("Подозрительные"),
    APPS("Приложения"),
    NATIVE("Нативные"),
    KERNEL("Ядро"),
    ALL("Все"),
}

enum class ProcSort(val ru: String) { RISK("риск"), MEMORY("память"), NET("сеть"), NAME("имя") }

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
                "Полный список процессов — с root или Shizuku (Настройки). Ниже то, что видно без них.",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            )
            if (ui.usageAccess) {
                OutlinedButton(onClick = { vm.prepareClean() }, modifier = Modifier.padding(horizontal = 12.dp)) {
                    Text("🧹 Очистить память")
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

    val shown = remember(ui.procs, query, filter, sort, settings.showKernel) {
        val q = query.trim()
        val list = ui.procs.filter { it.matches(filter) }
            .filter { settings.showKernel || filter == ProcFilter.KERNEL || it.kind != ProcKind.KERNEL }
            .filter {
            q.isEmpty() || it.name.contains(q, true) || it.args.contains(q, true) || it.pid.toString() == q
        }
        when (sort) {
            ProcSort.RISK -> list
            ProcSort.MEMORY -> list.sortedByDescending { it.rssKb }
            ProcSort.NET -> list.sortedByDescending { it.conns }
            ProcSort.NAME -> list.sortedBy { it.name }
        }
    }
    val totalMb = remember(shown) { shown.sumOf { it.rssKb } / 1024 }

    Column(Modifier.fillMaxSize()) {
        OutlinedTextField(
            value = query, onValueChange = { query = it },
            leadingIcon = { Icon(Icons.Default.Search, null) },
            placeholder = { Text("имя, пакет, cmdline или PID") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
        )
        Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ProcFilter.entries.forEach { f ->
                val n = ui.procs.count { it.matches(f) }
                FilterChip(selected = filter == f, onClick = { filter = f }, label = { Text("${f.ru} $n") })
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(onClick = { vm.scan(false) }, enabled = !ui.scanning) { Text("Обновить") }
            OutlinedButton(onClick = { vm.scan(true) }, enabled = !ui.scanning) { Text("Вскрыть") }
            Button(onClick = { vm.prepareClean() }, enabled = !ui.scanning && !ui.cleaning) { Text("🧹 Очистить память") }
        }
        if (ui.deep) Text(
            "Глубокое сканирование: скрытых ${ui.hiddenCount}",
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 12.dp),
        )
        if (ui.cleaning) LinearProgressIndicator(Modifier.fillMaxWidth())
        Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("${shown.size} шт · ${totalMb} МБ · ", style = MaterialTheme.typography.labelMedium)
            ProcSort.entries.forEach { o ->
                FilterChip(selected = sort == o, onClick = { sort = o }, label = { Text(o.ru) })
            }
        }
        if (ui.scanning) LinearProgressIndicator(Modifier.fillMaxWidth())
        ui.error?.let {
            Text(
                "Ошибка: $it\nНужен root (Magisk/KernelSU) или запущенный Shizuku — см. вкладку «Настройки».",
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
                    ProcRow(p, rules[p.name] ?: rules[p.ruleKey], vm.appLabel(p.name), ui.events[p.pid]) { selected = p }
                }
            } else {
                groups.forEach { (g, list) ->
                    val collapsed = g.name in settings.collapsedGroups
                    item(key = "g_" + g.name) {
                        GroupHeader(g, list.size, list.sumOf { it.rssKb }, collapsed) { vm.toggleGroup(g.name) }
                    }
                    if (!collapsed) {
                        items(list, key = { it.pid }) { p ->
                            ProcRow(p, rules[p.name] ?: rules[p.ruleKey], vm.appLabel(p.name), ui.events[p.pid]) { selected = p }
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
    val picked = remember(plan) { mutableStateMapOf<String, Boolean>().apply { plan.forEach { put(it.pkg, true) } } }
    val total = plan.filter { picked[it.pkg] == true }.sumOf { it.memKb }
    AlertDialog(
        onDismissRequest = { vm.cancelClean() },
        title = { Text("Очистить память") },
        text = {
            Column {
                Text(
                    "Закрою ${picked.count { it.value }} из ${plan.size} приложений" +
                        (if (total > 0) ", освободится ≈ ${fmtBytes(total * 1024)}" else "") +
                        ". Основные для телефона и список «не трогать» остаются. Сними галочку, если что-то закрывать не надо; 📌 — не трогать никогда.",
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
                            }
                            TextButton(onClick = { vm.keepForever(t.pkg); picked.remove(t.pkg) }) { Text("📌") }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { vm.clean(picked.filterValues { it }.keys.toList()) }) { Text("Очистить") }
        },
        dismissButton = { TextButton(onClick = { vm.cancelClean() }) { Text("Отмена") } },
    )
}

@Composable
private fun startLine(e: io.github.sergmudrea.pkill.proc.StartEvent?): String? {
    e ?: return null
    val why = when {
        "service" in e.type -> "служба"
        "broadcast" in e.type -> "событие"
        "provider" in e.type -> "запрос данных"
        "activity" in e.type -> "экран"
        else -> e.type
    }
    val comp = e.component.substringAfter('/').substringAfterLast('.').ifBlank { e.component }
    return "запуск: $why ${comp.take(40)} · ${fmtTime(e.timeMs).substringAfter(' ')}"
}

@Composable
private fun ProcRow(p: ProcInfo, rule: Rule?, label: String?, start: io.github.sergmudrea.pkill.proc.StartEvent?, onClick: () -> Unit) {
    val color = if (p.suspicious) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    ListItem(
        headlineContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (p.suspicious) Icon(Icons.Default.Warning, null, tint = color, modifier = Modifier.size(16.dp))
                Text(label ?: p.name, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        },
        supportingContent = {
            Text(
                buildString {
                    if (label != null) append(p.name).append('\n')
                    append("PID ${p.pid} · UID ${p.uid} · ${p.kind.ru}")
                    if (p.rssKb > 0) append(" · ${fmtBytes(p.rssKb * 1024)}")
                    if (p.conns > 0) append(" · 🌐 ${p.conns}")
                    startLine(start)?.let { append("\n$it") } ?: p.amState?.let { append("\n$it") }
                    val fl = p.flags.filter { it.severity >= 1 }
                    if (fl.isNotEmpty()) append("\n⚠ " + fl.joinToString("; ") { it.ru })
                },
                style = MaterialTheme.typography.bodySmall,
                maxLines = 5,
                overflow = TextOverflow.Ellipsis,
            )
        },
        trailingContent = { rule?.let { Text(it.policy.ru, style = MaterialTheme.typography.labelSmall) } },
        modifier = Modifier.clickable(onClick = onClick),
    )
    HorizontalDivider()
}

@Composable
private fun KV(k: String, v: String?) {
    if (v.isNullOrBlank()) return
    Text(k, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
    SelectionContainer { Text(v, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) }
    Spacer(Modifier.size(4.dp))
}

@Composable
fun PolicyChips(current: Policy?, allowNone: Boolean, onPick: (Policy?) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (allowNone) FilterChip(selected = current == null, onClick = { onPick(null) }, label = { Text("нет правила") })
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
    LaunchedEffect(p.pid) { expl = runCatching { vm.explain(p) }.getOrNull() ?: Explanation(emptyList(), null, emptyList(), emptyList(), "не удалось получить данные") }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet) {
        Column(
            Modifier.padding(horizontal = 16.dp).padding(bottom = 32.dp).verticalScroll(rememberScrollState()),
        ) {
            val lbl = vm.appLabel(p.name)
            Text(lbl ?: p.name, style = MaterialTheme.typography.titleLarge)
            if (lbl != null) Text(p.name, style = MaterialTheme.typography.bodySmall)
            Text("${p.kind.ru} · состояние ${p.state}", style = MaterialTheme.typography.labelMedium)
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
            KV("Команда", p.args)
            KV("Исполняемый файл", p.exe ?: "— (нужно глубокое сканирование с root)")
            KV("Состояние ActivityManager", p.amState)
            KV("Память (RSS)", if (p.rssKb > 0) fmtBytes(p.rssKb * 1024) else null)

            Text("Кто запустил и кто держит", style = MaterialTheme.typography.titleMedium)
            val e = expl
            if (e == null) {
                CircularProgressIndicator(Modifier.padding(8.dp))
            } else {
                KV("Цепочка родителей", e.chain.joinToString("  →  ") { "${it.second}(${it.first})" })
                e.start?.let { s ->
                    KV(
                        "Причина старта (ActivityManager)",
                        "${fmtTime(s.timeMs)}  ${s.type}\n${s.component.ifBlank { "—" }}",
                    )
                }
                if (e.boundBy.isNotEmpty()) KV(
                    "Его держат живым (привязались к его службам)",
                    e.boundBy.joinToString("\n") { b -> vm.appLabel(b.substringBefore(' '))?.let { "$it — $b" } ?: b },
                )
                if (e.broadcasts.isNotEmpty()) KV(
                    "Его будили события: событие ← кто отправил",
                    e.broadcasts.joinToString("\n") { b ->
                        val sender = b.substringAfter("← ", "")
                        vm.appLabel(sender)?.let { "$b ($it)" } ?: b
                    },
                )
                e.note?.let { Text(it, style = MaterialTheme.typography.bodySmall) }

                Spacer(Modifier.size(8.dp))
                Text("Память", style = MaterialTheme.typography.titleMedium)
                KV("Подробно (Pss — реальная доля, Swap — выгружено)", e.memory.joinToString("\n").ifBlank { "нет данных (нужен root для чужих процессов)" })

                Text("Сеть", style = MaterialTheme.typography.titleMedium)
                e.traffic?.let { KV("Трафик uid ${p.uid} (с загрузки / за период netstats)", "↓ ${fmtBytes(it.rxBytes)}   ↑ ${fmtBytes(it.txBytes)}") }
                val remote = e.conns.filter { it.isRemote }
                if (e.conns.isEmpty()) {
                    Text("Открытых сокетов нет", style = MaterialTheme.typography.bodySmall)
                } else {
                    KV(
                        "Соединения: протокол · локальный → удалённый · состояние",
                        e.conns.take(60).joinToString("\n") { "${it.proto} ${it.local} → ${it.remote} ${it.state}" },
                    )
                }
                if (remote.isNotEmpty()) {
                    val ips = remote.filter { !it.isLoopback }.map { it.remoteIp }.distinct()
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { vm.capture(ips, 15, false) }, enabled = !ui.capturing) { Text("Пакеты 15 с") }
                        OutlinedButton(onClick = { vm.capture(ips, 60, true) }, enabled = !ui.capturing) { Text("pcap 60 с") }
                    }
                    Text(
                        "Захват по адресам этого процесса (root + tcpdump). pcap сохраняется в Download — открой в Wireshark.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                p.pkg?.let { pkg ->
                    OutlinedButton(onClick = { actions.pcapdroid(pkg) }) { Text("Все пакеты приложения (PCAPdroid, без root)") }
                }
            }

            Spacer(Modifier.size(12.dp))
            Text("Действия", style = MaterialTheme.typography.titleMedium)
            val backend by vm.backend.collectAsStateWithLifecycle()
            val root = backend?.type == io.github.sergmudrea.pkill.shell.BackendType.ROOT
            if (root) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { vm.signal(p, Sig.TERM) }) { Text("Попросить закрыться") }
                    Button(
                        onClick = { vm.signal(p, Sig.KILL); onDismiss() },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    ) { Text("Убить сразу") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { vm.signal(p, Sig.STOP) }) { Text("Заморозить") }
                    OutlinedButton(onClick = { vm.signal(p, Sig.CONT) }) { Text("Разморозить") }
                }
            } else if (p.pkg != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { vm.signal(p, Sig.TERM) }) { Text("Выгрузить из фона") }
                    Button(
                        onClick = { vm.signal(p, Sig.KILL); onDismiss() },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    ) { Text("Закрыть приложение") }
                }
                Text(
                    "Без root Android не даёт убивать процессы по номеру — приложение закрывается системным способом " +
                        "(как «Остановить» в настройках). Заморозка — только с root.",
                    style = MaterialTheme.typography.bodySmall,
                )
            } else {
                Text(
                    "Это системный процесс. Закрыть или заморозить его можно только с root.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            p.pkg?.let { pkg ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (root) OutlinedButton(onClick = { vm.forceStop(pkg); onDismiss() }) { Text("Закрыть приложение") }
                    TextButton(onClick = { confirmDisable = true }) { Text("Отключить приложение") }
                }
                if (ui.owner) {
                    var susp by remember(pkg) { mutableStateOf(vm.isSuspended(pkg)) }
                    OutlinedButton(onClick = { vm.suspendApp(pkg, !susp); susp = vm.isSuspended(pkg) }) {
                        Text(if (susp) "Вернуть приложение" else "Приостановить совсем (владелец устройства)")
                    }
                }
            }

            Spacer(Modifier.size(12.dp))
            Text("Правило запуска для «${p.ruleKey}»", style = MaterialTheme.typography.titleMedium)
            PolicyChips(rule?.policy, allowNone = true) { vm.setRule(p.ruleKey, it) }
            if (rule != null && p.pkg != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(checked = rule.harden, onCheckedChange = { vm.setHarden(rule.key, it) })
                    Text(
                        "  Жёстко: запрет фона и автозапуска (appops + «глубокий сон»; с root — ещё и приёмники загрузки)",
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
            title = { Text("Отключить $pkg?") },
            text = {
                Text(
                    "pm disable-user: приложение пропадёт из лаунчера и не сможет запускаться вообще, " +
                        "пока не включишь его обратно (вкладка «Правила» → включить, или adb: pm enable $pkg). " +
                        "Отключение системного пакета может сломать систему.",
                )
            },
            confirmButton = {
                TextButton(onClick = { vm.setAppEnabled(pkg, false); confirmDisable = false }) { Text("Отключить") }
            },
            dismissButton = { TextButton(onClick = { confirmDisable = false }) { Text("Отмена") } },
        )
    }
}

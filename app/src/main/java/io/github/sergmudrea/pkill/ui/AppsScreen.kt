@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.sergmudrea.pkill.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.sergmudrea.pkill.apps.AppEntry
import io.github.sergmudrea.pkill.apps.Autostart
import io.github.sergmudrea.pkill.proc.fmtBytes
import io.github.sergmudrea.pkill.tr
import java.text.DateFormat
import java.util.Date

private enum class AppFilter(val key: String) { USER("apps.f_user"), SYSTEM("apps.f_system"), DISABLED("apps.f_disabled"), ALL("procs.005") }
private enum class AppSort(val key: String) { NAME("procs.008"), UPDATED("apps.s_updated"), RUNNING("apps.s_running") }

/** "Apps" tab: every installed app, what starts by itself, and the rules. */
@Composable
fun AppsScreen(vm: MainViewModel, actions: UiActions) {
    val sub by vm.appsSub.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.loadInstalled() }
    Column(Modifier.fillMaxSize()) {
        SecondaryTabRow(selectedTabIndex = sub.coerceIn(0, 3)) {
            listOf(tr("apps.tab_installed"), tr("apps.tab_autostart"), tr("freeze.tab"), tr("app.004")).forEachIndexed { i, t ->
                Tab(selected = sub == i, onClick = { vm.appsSub.value = i }, text = { Text(t, maxLines = 1) })
            }
        }
        when (sub) {
            0 -> InstalledList(vm, actions)
            1 -> AutostartList(vm, actions)
            2 -> FrozenList(vm, actions)
            else -> Column {
                TabHint(vm, "rules", tr("app.017"))
                RulesScreen(vm)
            }
        }
    }
}

@Composable
private fun InstalledList(vm: MainViewModel, actions: UiActions) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val rules by vm.rules.collectAsStateWithLifecycle()
    val s by vm.settings.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(AppFilter.USER) }
    var sort by rememberSaveable { mutableStateOf(AppSort.NAME) }
    var open by remember { mutableStateOf<AppEntry?>(null) }
    // Long press starts picking several apps; a bar with batch actions appears at the bottom.
    val picked = remember { androidx.compose.runtime.mutableStateListOf<String>() }
    val running = remember(ui.procs) { ui.procs.mapNotNull { it.pkg }.groupingBy { it }.eachCount() }

    fun AppEntry.matches(f: AppFilter) = when (f) {
        AppFilter.USER -> !system || updatedSystem && launcher
        AppFilter.SYSTEM -> system
        AppFilter.DISABLED -> !enabled
        AppFilter.ALL -> true
    }
    val q = query.trim().lowercase()
    val list = ui.installed.asSequence()
        .filter { it.matches(filter) }
        .filter { q.isEmpty() || q in it.label.lowercase() || q in it.pkg.lowercase() }
        .let { seq ->
            when (sort) {
                AppSort.NAME -> seq.sortedBy { it.label.lowercase() }
                AppSort.UPDATED -> seq.sortedByDescending { it.lastUpdate }
                AppSort.RUNNING -> seq.sortedWith(compareByDescending<AppEntry> { running[it.pkg] ?: 0 }.thenBy { it.label.lowercase() })
            }
        }.toList()

    Column(Modifier.fillMaxSize()) {
        TabHint(vm, "apps", tr("apps.hint"))
        OutlinedTextField(
            value = query, onValueChange = { query = it }, singleLine = true,
            placeholder = { Text(tr("apps.search")) },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        )
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            AppFilter.entries.forEach { f ->
                FilterChip(selected = filter == f, onClick = { filter = f }, label = { Text("${tr(f.key)} ${ui.installed.count { it.matches(f) }}") })
            }
        }
        Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(tr("apps.count", list.size), style = MaterialTheme.typography.labelMedium)
            AppSort.entries.forEach { o -> FilterChip(selected = sort == o, onClick = { sort = o }, label = { Text(tr(o.key)) }) }
            TextButton(onClick = { vm.loadInstalled(force = true) }, enabled = !ui.installedBusy) { Text(tr("guide.011")) }
        }
        if (ui.installedBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (picked.isNotEmpty()) BatchBar(vm, actions, picked)
        LazyColumn(Modifier.fillMaxSize()) {
            items(list, key = { it.pkg }) { a ->
                AppRow(
                    a, running[a.pkg] ?: 0, ui.autostart[a.pkg], ui.bgBlocked[a.pkg] == true,
                    rules[a.pkg]?.policy?.ru, a.pkg in s.respawners, a.pkg in s.netBlocked,
                    selected = a.pkg in picked,
                    onLongClick = { if (a.pkg in picked) picked.remove(a.pkg) else picked.add(a.pkg) },
                ) { if (picked.isNotEmpty()) { if (a.pkg in picked) picked.remove(a.pkg) else picked.add(a.pkg) } else open = a }
                HorizontalDivider()
            }
        }
    }
    open?.let { a -> AppSheet(vm, actions, a) { open = null } }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun AppRow(
    a: AppEntry, procs: Int, auto: Autostart?, blocked: Boolean, rule: String?, returns: Boolean, noNet: Boolean,
    selected: Boolean = false, onLongClick: () -> Unit = {}, onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .let { if (selected) it.background(MaterialTheme.colorScheme.secondaryContainer) else it }
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selected) androidx.compose.material3.Checkbox(checked = true, onCheckedChange = { onClick() })
        else AppIcon(a.pkg, a.label, 40.dp, grey = a.suspended || !a.enabled)
        Spacer(Modifier.size(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    a.label,
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (!a.enabled || a.suspended) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                )
                rule?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary) }
            }
            val tags = buildList {
                if (procs > 0) add("● " + tr("apps.running", procs))
                if (a.suspended) add("❄ " + tr("freeze.frozen"))
                if (!a.enabled) add(tr("apps.disabled"))
                if (noNet) add("🚫 " + tr("fw.short"))
                if (auto != null) add(if (blocked) tr("apps.auto_blocked") else tr("apps.auto_n", auto.triggers.size))
                if (returns) add(tr("respawn.badge"))
            }
            Text(
                if (tags.isEmpty()) a.pkg else tags.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
                color = if (tags.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.tertiary,
            )
        }
    }
}

/** Actions for every picked app at once (App Manager's batch operations, in plain words). */
@Composable
private fun BatchBar(vm: MainViewModel, actions: UiActions, picked: MutableList<String>) {
    androidx.compose.material3.Surface(color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr("batch.picked", picked.size), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                TextButton(onClick = { picked.clear() }) { Text(tr("screens.028")) }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val list = picked.toList()
                fun go(a: String) { vm.batch(list, a, actions.applyFirewall); picked.clear() }
                OutlinedButton(onClick = { go("close") }) { Text(tr("procs.052")) }
                OutlinedButton(onClick = { go("freeze") }) { Text(tr("freeze.do")) }
                OutlinedButton(onClick = { go("unfreeze") }) { Text(tr("unfreeze.do")) }
                OutlinedButton(onClick = { go("block_auto") }) { Text(tr("apps.block")) }
                OutlinedButton(onClick = { go("no_net") }) { Text(tr("fw.block")) }
                OutlinedButton(onClick = { go("net") }) { Text(tr("fw.allow")) }
                OutlinedButton(onClick = { go("freeze_list") }) { Text(tr("freeze.add_list")) }
            }
        }
    }
}

/** "Frozen": apps that cannot run until unfrozen, plus the freeze list for the tile and the Home button. */
@Composable
private fun FrozenList(vm: MainViewModel, actions: UiActions) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val s by vm.settings.collectAsStateWithLifecycle()
    var open by remember { mutableStateOf<AppEntry?>(null) }
    val byPkg = remember(ui.installed) { ui.installed.associateBy { it.pkg } }
    val frozen = ui.installed.filter { it.suspended }
    val onList = s.freezeList.mapNotNull { byPkg[it] }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        TabHint(vm, "freeze", tr("freeze.hint"))
        Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            androidx.compose.material3.Button(onClick = { vm.freezeAll(true) }, enabled = onList.isNotEmpty()) { Text(tr("freeze.all")) }
            OutlinedButton(onClick = { vm.freezeAll(false) }, enabled = onList.isNotEmpty()) { Text(tr("unfreeze.all")) }
        }
        Text(tr("freeze.now", frozen.size), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(12.dp))
        if (frozen.isEmpty()) Text(tr("freeze.none"), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 12.dp))
        frozen.forEach { a ->
            Row(Modifier.fillMaxWidth().clickable { open = a }.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                AppIcon(a.pkg, a.label, 36.dp, grey = true)
                Spacer(Modifier.size(10.dp))
                Text(a.label, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                TextButton(onClick = { vm.freeze(a.pkg, false) }) { Text(tr("unfreeze.do")) }
            }
        }
        Text(tr("freeze.list", onList.size), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(12.dp))
        Text(tr("freeze.list_hint"), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 12.dp))
        onList.forEach { a ->
            Row(Modifier.fillMaxWidth().clickable { open = a }.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                AppIcon(a.pkg, a.label, 36.dp, grey = a.suspended)
                Spacer(Modifier.size(10.dp))
                Text(a.label, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                TextButton(onClick = { vm.toggleFreezeList(a.pkg) }) { Text(tr("settings.079")) }
            }
        }
        Spacer(Modifier.size(16.dp))
    }
    open?.let { a -> AppSheet(vm, actions, a) { open = null } }
}

private enum class AutoFilter(val key: String) { USER("apps.f_user"), SYSTEM("apps.f_system"), ALL("procs.005") }

@Composable
internal fun AutostartList(vm: MainViewModel, actions: UiActions) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    var filter by rememberSaveable { mutableStateOf(AutoFilter.USER) }
    var open by remember { mutableStateOf<AppEntry?>(null) }
    val byPkg = remember(ui.installed) { ui.installed.associateBy { it.pkg } }
    val running = remember(ui.procs) { ui.procs.mapNotNull { it.pkg }.toSet() }

    fun Autostart.matches(f: AutoFilter): Boolean {
        val a = byPkg[pkg] ?: return f == AutoFilter.ALL
        return when (f) {
            AutoFilter.USER -> !a.system || a.updatedSystem && a.launcher
            AutoFilter.SYSTEM -> a.system
            AutoFilter.ALL -> true
        }
    }
    val list = ui.autostart.values.filter { it.matches(filter) }
        .sortedWith(compareByDescending<Autostart> { it.pkg in running }.thenByDescending { it.triggers.size }.thenBy { byPkg[it.pkg]?.label?.lowercase() ?: it.pkg })
    val blockedCount = list.count { ui.bgBlocked[it.pkg] == true }

    Column(Modifier.fillMaxSize()) {
        TabHint(vm, "autostart", tr("apps.auto_hint"))
        AskAllCard(vm)
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            AutoFilter.entries.forEach { f ->
                FilterChip(selected = filter == f, onClick = { filter = f }, label = { Text("${tr(f.key)} ${ui.autostart.values.count { it.matches(f) }}") })
            }
        }
        Text(
            tr("apps.auto_count", list.size, blockedCount),
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 12.dp),
        )
        if (vm.backend.collectAsStateWithLifecycle().value == null) Text(
            tr("apps.auto_noaccess"),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(horizontal = 12.dp),
        )
        if (ui.installedBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
        LazyColumn(Modifier.fillMaxSize()) {
            items(list, key = { it.pkg }) { auto ->
                val a = byPkg[auto.pkg]
                val blocked = ui.bgBlocked[auto.pkg] == true
                Row(
                    Modifier.fillMaxWidth().clickable { a?.let { open = it } }.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AppIcon(auto.pkg, a?.label ?: auto.pkg, 36.dp, grey = blocked)
                    Spacer(Modifier.size(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            (if (auto.pkg in running) "● " else "") + (a?.label ?: auto.pkg),
                            style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        Text(auto.triggers.joinToString(" · ") { tr(it) }, style = MaterialTheme.typography.bodySmall)
                        Text(
                            if (blocked) tr("apps.auto_blocked") else tr("apps.auto_allowed"),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (blocked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary,
                        )
                    }
                    Switch(checked = blocked, onCheckedChange = { vm.blockAutostart(auto.pkg, it) })
                }
                HorizontalDivider()
            }
        }
    }
    open?.let { a -> AppSheet(vm, actions, a) { open = null } }
}

/** Everything about one installed app, with its buttons. */
@Composable
private fun AppSheet(vm: MainViewModel, actions: UiActions, a: AppEntry, onDismiss: () -> Unit) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val rules by vm.rules.collectAsStateWithLifecycle()
    val s by vm.settings.collectAsStateWithLifecycle()
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val procs = ui.procs.filter { it.pkg == a.pkg }
    val auto = ui.autostart[a.pkg]
    val blocked = ui.bgBlocked[a.pkg] == true
    val fmt = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 32.dp).verticalScroll(rememberScrollState())) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppIcon(a.pkg, a.label, 56.dp, grey = a.suspended)
                Spacer(Modifier.size(12.dp))
                Column {
                    Text(a.label, style = MaterialTheme.typography.titleLarge)
                    Text(a.pkg, style = MaterialTheme.typography.bodySmall)
                }
            }
            Spacer(Modifier.size(12.dp))
            // The three things people want most, as big switches.
            ToggleRow(tr("freeze.do"), tr("freeze.do_hint"), a.suspended) { vm.freeze(a.pkg, it) }
            ToggleRow(tr("fw.block"), tr("fw.block_hint"), a.pkg in s.netBlocked) { vm.setNetBlocked(a.pkg, it, actions.applyFirewall) }
            ToggleRow(tr("freeze.add_list"), tr("freeze.add_list_hint"), a.pkg in s.freezeList) { vm.toggleFreezeList(a.pkg) }
            Spacer(Modifier.size(8.dp))
            KV(tr("apps.version"), listOfNotNull(a.versionName, "target SDK ${a.targetSdk}").joinToString(" · "))
            KV(tr("apps.source"), when {
                a.system && !a.updatedSystem -> tr("apps.src_preinstalled")
                a.system -> tr("apps.src_updated")
                a.installer == "com.android.vending" -> "Google Play"
                a.installer.isNullOrBlank() -> tr("apps.src_unknown")
                else -> a.installer
            })
            KV(tr("apps.dates"), tr("apps.dates_v", fmt.format(Date(a.firstInstall)), fmt.format(Date(a.lastUpdate))))
            KV("UID", a.uid.toString())
            KV(
                tr("apps.state"),
                buildList {
                    add(if (a.enabled) tr("apps.enabled") else tr("apps.disabled"))
                    add(if (procs.isEmpty()) tr("apps.not_running") else tr("apps.running_mem", procs.size, fmtBytes(procs.sumOf { it.rssKb } * 1024)))
                    if (a.persistent) add(tr("why.persistent"))
                }.joinToString(" · "),
            )

            Text(tr("apps.tab_autostart"), style = MaterialTheme.typography.titleMedium)
            if (auto == null) {
                Text(tr("apps.auto_none"), style = MaterialTheme.typography.bodySmall)
            } else {
                Text(auto.triggers.joinToString(", ") { tr(it) }, style = MaterialTheme.typography.bodyMedium)
                Text(
                    tr("apps.receivers", auto.receivers.size, auto.disabledReceivers),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(tr("apps.block"), style = MaterialTheme.typography.bodyLarge)
                    Text(tr("apps.block_hint"), style = MaterialTheme.typography.bodySmall)
                }
                Switch(checked = blocked, onCheckedChange = { vm.blockAutostart(a.pkg, it) })
            }
            Spacer(Modifier.size(8.dp))

            WhySection(vm, actions, a.pkg, a.pkg in s.respawners)

            Text(tr("procs.057", a.label), style = MaterialTheme.typography.titleMedium)
            PolicyChips(rules[a.pkg]?.policy, allowNone = true) { vm.setRule(a.pkg, it) }
            Spacer(Modifier.size(8.dp))

            Text(tr("procs.046"), style = MaterialTheme.typography.titleMedium)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { vm.closeApp(a.pkg) }, enabled = procs.isNotEmpty()) { Text(tr("procs.052")) }
                OutlinedButton(onClick = { actions.openAppSettings(a.pkg) }) { Text(tr("apps.info")) }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { vm.setAppEnabledAndRefresh(a.pkg, !a.enabled) }) {
                    Text(if (a.enabled) tr("procs.055") else tr("apps.enable"))
                }
                if (!a.system || a.updatedSystem) OutlinedButton(onClick = { actions.uninstall(a.pkg) }) {
                    Text(if (a.system) tr("apps.uninstall_updates") else tr("apps.uninstall"))
                }
            }
        }
    }
}

@Composable
internal fun ToggleRow(title: String, hint: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}


/**
 * One tap: every unimportant app that starts by itself gets the rule "ask", so nothing starts in the
 * background without your yes. Shows the list first; the same card can undo exactly these rules.
 */
@Composable
internal fun AskAllCard(vm: MainViewModel) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val s by vm.settings.collectAsStateWithLifecycle()
    var show by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { vm.loadInstalled() }
    val candidates = remember(ui.installed, ui.autostart, show) { vm.askCandidates() }
    androidx.compose.material3.Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
        Column(Modifier.padding(12.dp)) {
            Text(tr("ask.title"), style = MaterialTheme.typography.titleSmall)
            Text(tr("ask.hint"), style = MaterialTheme.typography.bodySmall)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                androidx.compose.material3.Button(onClick = { show = true }, enabled = candidates.isNotEmpty() && !ui.installedBusy) {
                    Text(if (candidates.isEmpty()) tr("ask.nothing") else tr("ask.button", candidates.size))
                }
                if (s.bulkAsk.isNotEmpty()) OutlinedButton(onClick = { vm.undoAskAll() }) { Text(tr("ask.undo", s.bulkAsk.size)) }
            }
        }
    }
    if (show) {
        var active by remember { mutableStateOf(s.passive || !s.monitorEnabled) }
        val picked = remember(candidates) { androidx.compose.runtime.mutableStateMapOf<String, Boolean>().apply { candidates.forEach { put(it, true) } } }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { show = false },
            title = { Text(tr("ask.title")) },
            text = {
                Column {
                    Text(tr("ask.explain"), style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.size(6.dp))
                    LazyColumn(Modifier.height(280.dp)) {
                        items(candidates, key = { it }) { pkg ->
                            Row(
                                Modifier.fillMaxWidth().clickable { picked[pkg] = !(picked[pkg] ?: true) }.padding(vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                androidx.compose.material3.Checkbox(checked = picked[pkg] ?: true, onCheckedChange = { picked[pkg] = it })
                                AppIcon(pkg, vm.appLabel(pkg) ?: pkg, 28.dp)
                                Spacer(Modifier.size(8.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(vm.appLabel(pkg) ?: pkg, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(ui.autostart[pkg]?.triggers?.joinToString(" · ") { tr(it) }.orEmpty(), style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.Checkbox(checked = active, onCheckedChange = { active = it })
                        Text(tr("ask.active"), style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.askAll(candidates.filter { picked[it] != false }, active)
                    show = false
                }) { Text(tr("ask.apply", candidates.count { picked[it] != false })) }
            },
            dismissButton = { TextButton(onClick = { show = false }) { Text(tr("screens.028")) } },
        )
    }
}

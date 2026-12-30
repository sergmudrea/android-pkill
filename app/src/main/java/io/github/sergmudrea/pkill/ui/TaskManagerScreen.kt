package io.github.sergmudrea.pkill.ui

import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.sergmudrea.pkill.perf.PerfSample
import io.github.sergmudrea.pkill.proc.fmtBytes
import io.github.sergmudrea.pkill.tr

/**
 * The first bottom tab is a task manager with the same tabs as on Windows:
 * Processes · Performance · App history · Startup · Users · Details · Services.
 */
@Composable
fun TaskManagerScreen(vm: MainViewModel, actions: UiActions) {
    var sub by rememberSaveable { mutableIntStateOf(0) }
    val expert = vm.settings.collectAsStateWithLifecycle().value.expertMode
    // Users, Details and Services are for experts; simple mode keeps the four everyday tabs.
    val titles = listOf(tr("app.001"), tr("tm.perf"), tr("tm.history"), tr("tm.startup")) +
        if (expert) listOf(tr("tm.users"), tr("tm.details"), tr("tm.services")) else emptyList()
    if (sub >= titles.size) sub = 0
    Column(Modifier.fillMaxSize()) {
        ScrollableTabRow(selectedTabIndex = sub, edgePadding = 8.dp) {
            titles.forEachIndexed { i, t -> Tab(selected = sub == i, onClick = { sub = i }, text = { Text(t, maxLines = 1) }) }
        }
        when (sub) {
            0 -> Column {
                TabHint(vm, "procs", tr("app.014"))
                ProcessesScreen(vm, actions)
            }
            1 -> PerformanceScreen(vm)
            2 -> HistoryScreen(vm, actions)
            3 -> {
                LaunchedEffect(Unit) { vm.loadInstalled() }
                AutostartList(vm, actions)
            }
            4 -> UsersScreen(vm)
            5 -> DetailsScreen(vm, actions)
            else -> ServicesScreen(vm)
        }
    }
}

// ------------------------------------------------------------------ Performance

@Composable
private fun Spark(values: List<Float>, max: Float, color: Color, second: List<Float>? = null, color2: Color = color) {
    Canvas(Modifier.fillMaxWidth().height(64.dp)) {
        val m = max.coerceAtLeast(1e-6f)
        fun path(v: List<Float>): Path = Path().apply {
            if (v.isEmpty()) return@apply
            val step = if (v.size > 1) size.width / (v.size - 1) else size.width
            v.forEachIndexed { i, x ->
                val pt = Offset(i * step, size.height - (x / m).coerceIn(0f, 1f) * size.height)
                if (i == 0) moveTo(pt.x, pt.y) else lineTo(pt.x, pt.y)
            }
        }
        drawLine(color.copy(alpha = 0.25f), Offset(0f, size.height), Offset(size.width, size.height), 2f)
        drawPath(path(values), color, style = Stroke(width = 4f))
        second?.let { drawPath(path(it), color2, style = Stroke(width = 4f)) }
    }
}

@Composable
private fun PerfCard(title: String, value: String, content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 5.dp)) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Text(value, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            }
            Spacer(Modifier.size(6.dp))
            content()
        }
    }
}

private fun rate(bps: Long) = fmtBytes(bps) + "/s"

private fun uptime(ms: Long): String {
    val m = ms / 60_000
    return tr("tm.uptime_v", m / 1440, (m / 60) % 24, m % 60)
}

@Composable
private fun PerformanceScreen(vm: MainViewModel) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    DisposableEffect(Unit) {
        vm.startPerf()
        onDispose { vm.stopPerf() }
    }
    val h = ui.perf
    val last: PerfSample? = h.lastOrNull()
    val primary = MaterialTheme.colorScheme.primary
    val tertiary = MaterialTheme.colorScheme.tertiary
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 6.dp)) {
        TabHint(vm, "perf", tr("tm.perf_hint"))
        if (last == null) {
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(12.dp))
            return@Column
        }
        // CPU
        PerfCard(tr("tm.cpu"), last.cpuPct?.let { "%.0f %%".format(it) } ?: "—") {
            if (last.cpuPct == null) Text(tr("tm.cpu_noaccess"), style = MaterialTheme.typography.bodySmall)
            else Spark(h.map { it.cpuPct ?: 0f }, 100f, primary)
            val cores = last.coreMhz
            if (cores.any { it != null }) Text(
                tr("tm.cores", cores.size) + "  " + cores.joinToString("  ") { it?.let { "$it" } ?: "off" } + " MHz",
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            )
            Text(tr("tm.procs_n", ui.procs.size) + " · " + tr("tm.uptime") + " " + uptime(last.uptimeMs), style = MaterialTheme.typography.bodySmall)
        }
        // Memory
        val used = (last.memTotalKb - last.memAvailKb).coerceAtLeast(0)
        PerfCard(tr("procs.036"), if (last.memTotalKb > 0) "%.0f %%".format(used * 100f / last.memTotalKb) else "—") {
            Spark(h.map { (it.memTotalKb - it.memAvailKb).toFloat() }, last.memTotalKb.toFloat(), primary)
            Text(
                tr("tm.mem_v", fmtBytes(used * 1024), fmtBytes(last.memTotalKb * 1024), fmtBytes(last.memAvailKb * 1024), fmtBytes(last.cachedKb * 1024)),
                style = MaterialTheme.typography.bodySmall,
            )
            if (last.swapTotalKb > 0) Text(
                tr("tm.swap_v", fmtBytes((last.swapTotalKb - last.swapFreeKb) * 1024), fmtBytes(last.swapTotalKb * 1024)),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        // Network
        PerfCard(tr("events.014"), "↓ ${rate(last.rxBps)}  ↑ ${rate(last.txBps)}") {
            val mx = h.maxOf { maxOf(it.rxBps, it.txBps) }.toFloat()
            Spark(h.map { it.rxBps.toFloat() }, mx, primary, h.map { it.txBps.toFloat() }, tertiary)
            Text(tr("tm.net_legend"), style = MaterialTheme.typography.bodySmall)
        }
        // Storage
        if (last.storageTotal > 0) {
            val usedS = last.storageTotal - last.storageFree
            PerfCard(tr("tm.storage"), "%.0f %%".format(usedS * 100f / last.storageTotal)) {
                LinearProgressIndicator(progress = { usedS.toFloat() / last.storageTotal }, modifier = Modifier.fillMaxWidth())
                Text(tr("tm.storage_v", fmtBytes(usedS), fmtBytes(last.storageTotal), fmtBytes(last.storageFree)), style = MaterialTheme.typography.bodySmall)
            }
        }
        // Battery
        PerfCard(tr("tm.battery"), last.batteryPct?.let { "$it %" } ?: "—") {
            val ma = h.mapNotNull { it.batteryMa?.toFloat() }
            if (ma.size > 1) Spark(ma.map { kotlin.math.abs(it) }, ma.maxOf { kotlin.math.abs(it) }, tertiary)
            Text(
                listOfNotNull(
                    if (last.charging) tr("tm.charging") else tr("tm.discharging"),
                    last.batteryTempC?.let { "%.1f °C".format(it) },
                    last.batteryMa?.let { tr("tm.current", it) },
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        // Device
        PerfCard(tr("tm.device"), "") {
            Text("${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})", style = MaterialTheme.typography.bodySmall)
            Text(Build.HARDWARE + " · " + Build.SUPPORTED_ABIS.joinToString(), style = MaterialTheme.typography.bodySmall)
        }
    }
}

// ------------------------------------------------------------------ App history

private enum class HistSort(val key: String) { SCREEN("tm.h_screen"), NET("events.014"), RECENT("tm.h_recent") }

@Composable
private fun HistoryScreen(vm: MainViewModel, actions: UiActions) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    var sort by rememberSaveable { mutableStateOf(HistSort.SCREEN) }
    LaunchedEffect(ui.usageAccess) { if (ui.usageAccess && ui.history.isEmpty()) vm.loadHistory(ui.historyDays) }
    Column(Modifier.fillMaxSize()) {
        TabHint(vm, "history", tr("tm.history_hint"))
        if (!ui.usageAccess) {
            UsageAccessCard(actions)
            return@Column
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(1, 7, 30).forEach { d ->
                FilterChip(selected = ui.historyDays == d, onClick = { vm.loadHistory(d) }, label = { Text(tr("tm.days", d)) })
            }
            HistSort.entries.forEach { o -> FilterChip(selected = sort == o, onClick = { sort = o }, label = { Text(tr(o.key)) }) }
        }
        if (ui.historyBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
        val list = when (sort) {
            HistSort.SCREEN -> ui.history.sortedByDescending { it.foregroundMs }
            HistSort.NET -> ui.history.sortedByDescending { it.rxBytes + it.txBytes }
            HistSort.RECENT -> ui.history.sortedByDescending { it.lastUsed }
        }
        Text(
            tr("tm.history_total", list.size, fmtDuration(list.sumOf { it.foregroundMs }), fmtBytes(list.sumOf { it.rxBytes + it.txBytes })),
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
        )
        val fmt = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT)
        LazyColumn(Modifier.fillMaxSize()) {
            items(list, key = { it.pkg + it.uid }) { a ->
                Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
                    Text(a.label, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        tr("tm.history_row", fmtDuration(a.foregroundMs), fmtBytes(a.rxBytes), fmtBytes(a.txBytes),
                            if (a.lastUsed > 0) fmt.format(java.util.Date(a.lastUsed)) else "—"),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                HorizontalDivider()
            }
        }
    }
}

private fun fmtDuration(ms: Long): String {
    val m = ms / 60_000
    return when {
        m >= 60 -> tr("noroot.001", m / 60, m % 60)
        m >= 1 -> tr("noroot.002", m)
        else -> tr("noroot.003")
    }
}

// ------------------------------------------------------------------ Users

@Composable
private fun UsersScreen(vm: MainViewModel) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val backend by vm.backend.collectAsStateWithLifecycle()
    LaunchedEffect(backend) { vm.loadUsers() }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        TabHint(vm, "users", tr("tm.users_hint"))
        val byUser = ui.procs.groupBy { it.uid / 100_000 }
        val ids = (ui.users.map { it.id } + byUser.keys).distinct().sorted()
        if (ids.isEmpty()) {
            Text(tr("tm.users_noaccess"), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(12.dp))
        }
        ids.forEach { id ->
            val u = ui.users.firstOrNull { it.id == id }
            val ps = byUser[id].orEmpty()
            Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 5.dp)) {
                Column(Modifier.padding(12.dp)) {
                    Text(
                        (u?.name ?: tr("tm.user_n", id)) + if (id == 0) " · " + tr("tm.owner") else "",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        listOfNotNull(
                            "ID $id",
                            u?.let { if (it.running) tr("tm.running") else tr("tm.stopped") },
                            tr("tm.user_procs", ps.size, fmtBytes(ps.sumOf { it.rssKb } * 1024)),
                            tr("tm.user_apps", ps.mapNotNull { it.pkg }.distinct().size),
                        ).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (id in 10..99 || id >= 150) Text(tr("tm.user_profile"), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

// ------------------------------------------------------------------ Services

private enum class SvcFilter(val key: String) { APP("tm.svc_app"), NATIVE("tm.svc_native"), ALL("procs.005") }

@Composable
private fun ServicesScreen(vm: MainViewModel) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val backend by vm.backend.collectAsStateWithLifecycle()
    var filter by rememberSaveable { mutableStateOf(SvcFilter.APP) }
    var runningOnly by rememberSaveable { mutableStateOf(true) }
    var query by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(backend) { vm.loadServices() }
    val q = query.trim().lowercase()
    val list = ui.services.asSequence()
        .filter { s -> when (filter) { SvcFilter.APP -> !s.native; SvcFilter.NATIVE -> s.native; SvcFilter.ALL -> true } }
        .filter { s -> !runningOnly || s.state == "running" }
        .filter { s -> q.isEmpty() || q in s.name.lowercase() }
        .sortedWith(compareByDescending<io.github.sergmudrea.pkill.perf.ServiceRow> { it.foreground }.thenBy { it.name })
        .toList()
    Column(Modifier.fillMaxSize()) {
        TabHint(vm, "services", tr("tm.svc_hint"))
        OutlinedTextField(
            value = query, onValueChange = { query = it }, singleLine = true,
            placeholder = { Text(tr("tm.svc_search")) },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        )
        Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SvcFilter.entries.forEach { f -> FilterChip(selected = filter == f, onClick = { filter = f }, label = { Text(tr(f.key)) }) }
            FilterChip(selected = runningOnly, onClick = { runningOnly = !runningOnly }, label = { Text(tr("tm.running")) })
            TextButton(onClick = { vm.loadServices() }, enabled = !ui.servicesBusy) { Text(tr("guide.011")) }
        }
        if (backend == null && filter != SvcFilter.NATIVE) Text(
            tr("tm.svc_noaccess"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(horizontal = 12.dp),
        )
        if (ui.servicesBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
        Text(tr("tm.svc_count", list.size), style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
        LazyColumn(Modifier.fillMaxSize()) {
            items(list, key = { (if (it.native) "n:" else "a:") + it.name }) { s ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            (s.pkg?.let { vm.appLabel(it) }?.let { "$it · " } ?: "") + s.name,
                            style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            listOfNotNull(
                                if (s.native) tr("tm.svc_native1") else null,
                                s.state.ifBlank { null }?.let { st -> if (st == "running") tr("tm.running") else if (st == "stopped") tr("tm.stopped") else st },
                                s.pid?.let { "PID $it" },
                                s.process?.takeIf { it != s.pkg },
                                if (s.foreground) tr("tm.svc_fg") else null,
                                if (s.started) tr("tm.svc_started") else if (!s.native) tr("tm.svc_bound") else null,
                            ).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (s.foreground) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (!s.native && s.pkg != null && s.pid != null) {
                        TextButton(onClick = { vm.closeApp(s.pkg) }) { Text(tr("tm.svc_stop")) }
                    }
                }
                HorizontalDivider()
            }
        }
    }
}

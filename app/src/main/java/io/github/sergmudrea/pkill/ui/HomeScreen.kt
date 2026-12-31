package io.github.sergmudrea.pkill.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.sergmudrea.pkill.proc.fmtBytes
import io.github.sergmudrea.pkill.shell.BackendType
import io.github.sergmudrea.pkill.tr

/**
 * The first screen: how the phone is doing, one big "Speed up" button, what uses the most right now,
 * anything that needs attention, quick actions and the latest events. Plain words, no PIDs.
 */
@Composable
fun HomeScreen(
    vm: MainViewModel,
    actions: UiActions,
    openTab: (Int) -> Unit,
    openApps: (Int) -> Unit,
    openJournal: () -> Unit,
) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val s by vm.settings.collectAsStateWithLifecycle()
    val backend by vm.backend.collectAsStateWithLifecycle()
    val events by vm.log.collectAsStateWithLifecycle()
    DisposableEffect(Unit) {
        vm.startPerf()
        onDispose { vm.stopPerf() }
    }
    LaunchedEffect(backend) {
        if (backend != null && ui.procs.isEmpty() && !ui.scanning) vm.scan(false)
        vm.loadInstalled()
    }
    val last = ui.perf.lastOrNull()

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
        // ---- 1. Protection status, in words a person understands
        val (statusTitle, statusText) = when (backend?.type) {
            BackendType.ROOT -> tr("home.access_root") to tr("home.access_root_d")
            BackendType.ADB, BackendType.SHIZUKU -> tr("home.access_adb") to tr("home.access_adb_d")
            else -> tr("home.access_none") to tr("home.access_none_d")
        }
        HomeCard(onClick = if (backend == null) ({ openTab(4) }) else null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(statusTitle, style = MaterialTheme.typography.titleMedium)
                    Text(statusText, style = MaterialTheme.typography.bodySmall)
                }
            }
            Spacer(Modifier.size(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(tr("home.guard"), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        if (!s.monitorEnabled) tr("home.guard_off") else if (s.passive) tr("home.guard_watch") else tr("home.guard_active"),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Switch(checked = s.monitorEnabled, onCheckedChange = { vm.setMonitor(it) })
            }
            if (io.github.sergmudrea.pkill.xposed.XposedStatus.active) Text(
                tr("home.xposed_on"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary,
            )
        }

        // ---- 2. Phone health: four round gauges
        HomeCard(onClick = { openTab(2) }) {
            Text(tr("home.health"), style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.size(10.dp))
            if (last == null) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            } else {
                val memPct = if (last.memTotalKb > 0) (last.memTotalKb - last.memAvailKb) * 100f / last.memTotalKb else 0f
                val stPct = if (last.storageTotal > 0) (last.storageTotal - last.storageFree) * 100f / last.storageTotal else 0f
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    Gauge(tr("procs.036"), memPct, "${memPct.toInt()}%", fmtBytes(last.memAvailKb * 1024) + " " + tr("home.free"))
                    Gauge(tr("tm.cpu"), last.cpuPct ?: -1f, last.cpuPct?.let { "${it.toInt()}%" } ?: "—", tr("home.load"))
                    Gauge(
                        tr("tm.battery"), (last.batteryPct ?: 0).toFloat(), last.batteryPct?.let { "$it%" } ?: "—",
                        last.batteryTempC?.let { "%.0f °C".format(it) } ?: "", invert = true,
                    )
                    Gauge(tr("tm.storage"), stPct, "${stPct.toInt()}%", fmtBytes(last.storageFree) + " " + tr("home.free"))
                }
                val hot = (last.batteryTempC ?: 0f) >= 42f
                if (hot) Text(tr("home.hot"), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        }

        // ---- 3. The big button
        Button(
            onClick = { vm.prepareClean() },
            enabled = backend != null && !ui.cleaning && !ui.scanning,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).heightIn(min = 64.dp),
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(tr("home.speedup"), style = MaterialTheme.typography.titleMedium)
                Text(tr("home.speedup_d"), style = MaterialTheme.typography.labelSmall)
            }
        }
        if (ui.cleaning) LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 12.dp))
        if (backend == null) Text(
            tr("home.need_access"), style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        )

        // ---- 4. What uses the most now (per app, not per process)
        val top = remember(ui.procs) {
            ui.procs.filter { it.pkg != null }.groupBy { it.pkg!! }
                .map { (pkg, ps) -> Triple(pkg, ps.sumOf { it.rssKb }, ps.sumOf { it.cpuPct.coerceAtLeast(0f).toDouble() }.toFloat()) }
                .filter { !io.github.sergmudrea.pkill.proc.Essentials.isEssential(it.first) }
                .sortedByDescending { it.second }.take(5)
        }
        if (top.isNotEmpty()) HomeCard(onClick = { openTab(2) }) {
            Text(tr("home.top"), style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.size(6.dp))
            top.forEach { (pkg, kb, cpu) ->
                val label = vm.appLabel(pkg) ?: pkg
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    AppIcon(pkg, label, 32.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Text(
                        fmtBytes(kb * 1024) + if (cpu >= 1f) " · ${cpu.toInt()}%" else "",
                        style = MaterialTheme.typography.labelMedium,
                    )
                    TextButton(onClick = { vm.closeApp(pkg) }) { Text(tr("home.close")) }
                }
            }
        }

        // ---- 5. Needs attention
        val suspicious = ui.procs.count { it.suspicious }
        val frozen = ui.installed.count { it.suspended }
        val alerts = buildList<Pair<String, () -> Unit>> {
            if (suspicious > 0) add(tr("home.alert_susp", suspicious) to { openTab(2) })
            if (s.respawners.isNotEmpty()) add(tr("home.alert_back", s.respawners.size) to { openApps(0) })
            if (ui.checks.any { !it.ok && !it.optional }) add(tr("home.alert_fix") to { vm.showStatus(true) })
            if (s.netBlocked.isNotEmpty()) add(tr("home.alert_nonet", s.netBlocked.size) to { openApps(0) })
            if (frozen > 0) add(tr("home.alert_frozen", frozen) to { openApps(2) })
        }
        if (alerts.isNotEmpty()) HomeCard(container = MaterialTheme.colorScheme.secondaryContainer) {
            Text(tr("home.attention"), style = MaterialTheme.typography.titleMedium)
            alerts.forEach { (text, go) ->
                Text("• $text", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.fillMaxWidth().clickable(onClick = go).padding(vertical = 6.dp))
            }
        }

        // ---- 6. Quick actions
        HomeCard {
            Text(tr("home.quick"), style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.size(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                QuickButton(tr("home.q_autostart"), Modifier.weight(1f)) { openApps(1) }
                QuickButton(tr("home.q_freeze"), Modifier.weight(1f)) {
                    if (s.freezeList.isEmpty()) openApps(2) else vm.freezeAll(frozen < s.freezeList.size)
                }
            }
            Spacer(Modifier.size(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                QuickButton(tr("home.q_internet"), Modifier.weight(1f)) { openApps(0) }
                QuickButton(tr("home.q_journal"), Modifier.weight(1f)) { openJournal() }
            }
            Spacer(Modifier.size(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                QuickButton(tr("home.q_ram"), Modifier.weight(1f)) { vm.storageOpen.value = 0 }
                QuickButton(tr("home.q_storage"), Modifier.weight(1f)) { vm.storageOpen.value = 1 }
            }
        }

        // ---- 7. Latest events
        val recent = events.take(5)
        if (recent.isNotEmpty()) HomeCard(onClick = openJournal) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr("home.recent"), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = openJournal) { Text(tr("home.all")) }
            }
            val fmt = remember { java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()) }
            recent.forEach { e ->
                val pkg = e.ev.process.substringBefore(':').takeIf { it.contains('.') }
                val label = pkg?.let { vm.appLabel(it) } ?: e.ev.process
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                    AppIcon(pkg, label, 24.dp)
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(label, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            io.github.sergmudrea.pkill.proc.EventParser.ru(e.ev.tag) + " · " + e.action,
                            style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(fmt.format(java.util.Date(e.ev.timeMs)), style = MaterialTheme.typography.labelSmall)
                }
            }
        }
        Spacer(Modifier.size(12.dp))
    }
}

@Composable
private fun HomeCard(
    onClick: (() -> Unit)? = null,
    container: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    content: @Composable () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = container),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)
            .let { if (onClick != null) it.clickable(onClick = onClick) else it },
    ) { Column(Modifier.padding(14.dp)) { content() } }
}

/** Round gauge: green when fine, orange when busy, red when nearly full ([invert] for battery: low is bad). */
@Composable
private fun Gauge(title: String, pct: Float, big: String, small: String, invert: Boolean = false) {
    val bad = if (invert) pct in 0f..15f else pct >= 90f
    val warn = if (invert) pct in 0f..30f else pct >= 75f
    val color = when {
        pct < 0f -> MaterialTheme.colorScheme.outline
        bad -> MaterialTheme.colorScheme.error
        warn -> Color(0xFFE8A33D)
        else -> MaterialTheme.colorScheme.primary
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(78.dp)) {
        Box(contentAlignment = Alignment.Center) {
            CircularProgressIndicator(
                progress = { (pct.coerceAtLeast(0f) / 100f).coerceIn(0f, 1f) },
                modifier = Modifier.size(62.dp), color = color, strokeWidth = 6.dp,
                trackColor = MaterialTheme.colorScheme.surfaceVariant,
            )
            Text(big, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.size(4.dp))
        Text(title, style = MaterialTheme.typography.labelMedium, maxLines = 1)
        Text(small, style = MaterialTheme.typography.labelSmall, maxLines = 1, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun QuickButton(text: String, modifier: Modifier, onClick: () -> Unit) {
    // Grows with the text: long words and large font sizes must never be cut off.
    FilledTonalButton(
        onClick = onClick,
        modifier = modifier.heightIn(min = 56.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 10.dp),
    ) {
        Text(text, textAlign = TextAlign.Center, style = MaterialTheme.typography.labelLarge)
    }
}

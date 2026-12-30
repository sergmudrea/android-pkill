@file:OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package io.github.sergmudrea.pkill.ui

import io.github.sergmudrea.pkill.tr
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.sergmudrea.pkill.maint.Check

/** Small dismissible explanation at the top of a tab. */
@Composable
fun TabHint(vm: MainViewModel, id: String, text: String) {
    val s by vm.settings.collectAsStateWithLifecycle()
    if (!s.hints || id in s.dismissedHints) return
    Card(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Row(Modifier.padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("💡 $text", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = { vm.dismissHint(id) }) { Text(tr("guide.001")) }
        }
    }
}

/** Runs the repair action for a status line. */
fun runFix(fix: String, vm: MainViewModel, actions: UiActions, goToSettings: () -> Unit) {
    when (fix) {
        "access" -> goToSettings()
        "adb" -> actions.startAdbPairing()
        "usage" -> actions.openUsageAccess()
        "notifications" -> actions.requestNotifications()
        "battery" -> actions.openBatterySettings()
        "monitor" -> vm.setMonitor(true)
        "dns" -> actions.startDnsVpn()
        "bluetooth" -> actions.requestBluetooth()
    }
}

private fun fixLabel(fix: String) = when (fix) {
    "access" -> tr("guide.002")
    "adb" -> tr("guide.003")
    "usage" -> tr("guide.004")
    "notifications" -> tr("guide.005")
    "battery" -> tr("guide.006")
    "monitor" -> tr("guide.007")
    "dns" -> tr("guide.007")
    "bluetooth" -> tr("guide.005")
    else -> tr("guide.008")
}

@Composable
private fun CheckRow(c: Check, onFix: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            when {
                c.ok -> "✅"
                c.optional -> "⚪"
                else -> "⚠️"
            },
            Modifier.padding(end = 10.dp),
        )
        Column(Modifier.weight(1f)) {
            Text(c.title, style = MaterialTheme.typography.bodyLarge)
            Text(c.detail, style = MaterialTheme.typography.bodySmall)
        }
        c.fix?.let { f -> OutlinedButton(onClick = { onFix(f) }) { Text(fixLabel(f)) } }
    }
}

/** "What works right now" — every dependency with a one-tap fix. */
@Composable
fun StatusSheet(vm: MainViewModel, actions: UiActions, goToSettings: () -> Unit) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    if (!ui.statusOpen) return
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = { vm.showStatus(false) }, sheetState = sheet) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 28.dp).verticalScroll(rememberScrollState())) {
            Text(tr("guide.009"), style = MaterialTheme.typography.titleLarge)
            Text(tr("guide.010"), style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.size(8.dp))
            ui.checks.forEach { c ->
                CheckRow(c) { f ->
                    runFix(f, vm, actions) { vm.showStatus(false); goToSettings() }
                }
                HorizontalDivider()
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 10.dp)) {
                OutlinedButton(onClick = { vm.refreshChecks() }) { Text(tr("guide.011")) }
                OutlinedButton(onClick = { vm.showDiagnostics() }) { Text(tr("guide.012")) }
                OutlinedButton(onClick = {
                    actions.shareText(tr("guide.013"), vm.actionLogText())
                }) { Text(tr("guide.014")) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { vm.showStatus(false); vm.showHelp(true) }) { Text(tr("app.011")) }
            }
        }
    }
}

private val HELP: List<Pair<String, String>> = listOf(
    tr("guide.015") to
        tr("guide.016"),
    tr("guide.017") to
        tr("guide.018"),
    tr("guide.019") to
        tr("guide.020"),
    tr("guide.021") to
        tr("guide.022"),
    tr("guide.023") to
        tr("guide.024"),
    tr("guide.025") to
        tr("guide.026"),
    tr("guide.027") to
        tr("guide.028"),
    tr("guide.029") to
        tr("guide.030"),
    tr("guide.031") to
        tr("guide.032"),
    tr("guide.033") to
        tr("guide.034"),
    tr("guide.035") to
        tr("guide.036"),
    tr("guide.037") to
        tr("guide.038"),
)

@Composable
fun HelpDialog(vm: MainViewModel) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    if (!ui.helpOpen) return
    Dialog(onDismissRequest = { vm.showHelp(false) }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding().padding(16.dp).verticalScroll(rememberScrollState())) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("app.011"), Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
                    TextButton(onClick = { vm.showHelp(false) }) { Text(tr("app.012")) }
                }
                HELP.forEach { (t, body) ->
                    Spacer(Modifier.size(12.dp))
                    Text(t, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                    Text(body, style = MaterialTheme.typography.bodyMedium)
                }
                Spacer(Modifier.size(24.dp))
            }
        }
    }
}

/** First-run wizard: five short steps, each with one clear action and a live status. */
@Composable
fun Onboarding(vm: MainViewModel, actions: UiActions) {
    var step by rememberSaveable { mutableIntStateOf(0) }
    val ui by vm.ui.collectAsStateWithLifecycle()
    val s by vm.settings.collectAsStateWithLifecycle()
    val backend by vm.backend.collectAsStateWithLifecycle()
    val pairState by vm.adbPairState.collectAsStateWithLifecycle()
    val total = 5

    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding().padding(20.dp)) {
            LinearProgressIndicator(progress = { (step + 1f) / total }, modifier = Modifier.fillMaxWidth())
            Text(tr("guide.039", step + 1, total), style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 6.dp))
            Spacer(Modifier.size(16.dp))
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                when (step) {
                    0 -> {
                        Text(tr("guide.040"), style = MaterialTheme.typography.headlineSmall)
                        Spacer(Modifier.size(12.dp))
                        Text(
                            tr("guide.041"),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        Spacer(Modifier.size(16.dp))
                        // Language first, so nobody has to find Settings in a language they cannot read.
                        val langs by vm.languages.collectAsStateWithLifecycle()
                        Text(tr("lang.title"), style = MaterialTheme.typography.titleMedium)
                        androidx.compose.foundation.layout.FlowRow(
                            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp),
                        ) {
                            langs.forEach { l ->
                                androidx.compose.material3.FilterChip(
                                    selected = l.code == vm.activeLanguage,
                                    onClick = {
                                        if (l.code != vm.activeLanguage) {
                                            vm.setLanguage(l.code)
                                            actions.restartApp()
                                        }
                                    },
                                    label = { Text(l.name) },
                                )
                            }
                        }
                    }
                    1 -> {
                        Text(tr("maint.001"), style = MaterialTheme.typography.headlineSmall)
                        Spacer(Modifier.size(8.dp))
                        Text(
                            tr("guide.042") + (backend?.type?.label ?: tr("app.007")),
                            style = MaterialTheme.typography.titleMedium,
                            color = if (backend != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                        )
                        Spacer(Modifier.size(8.dp))
                        Text(tr("guide.043"), style = MaterialTheme.typography.bodyLarge)
                        OutlinedButton(onClick = { vm.detect() }) { Text(tr("guide.044")) }
                        Spacer(Modifier.size(12.dp))
                        Text(
                            tr("guide.045"),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        Button(onClick = actions.startAdbPairing) { Text(tr("guide.003")) }
                        if (pairState.isNotBlank()) Text(pairState, color = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.size(8.dp))
                        Text(tr("guide.046"), style = MaterialTheme.typography.bodySmall)
                    }
                    2 -> {
                        Text(tr("guide.047"), style = MaterialTheme.typography.headlineSmall)
                        Spacer(Modifier.size(8.dp))
                        ui.checks.filter { it.fix in setOf("usage", "notifications", "battery") || it.title in setOf(tr("maint.003"), tr("maint.005"), tr("maint.007")) }
                            .forEach { c -> CheckRow(c) { f -> runFix(f, vm, actions) {} } }
                        Spacer(Modifier.size(8.dp))
                        Text(
                            tr("guide.048"),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        OutlinedButton(onClick = { vm.refreshChecks() }) { Text(tr("guide.011")) }
                    }
                    3 -> {
                        Text(tr("guide.049"), style = MaterialTheme.typography.headlineSmall)
                        Spacer(Modifier.size(8.dp))
                        Text(
                            tr("guide.050"),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        Spacer(Modifier.size(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            (if (s.passive) Button(onClick = {}) { Text(tr("guide.051")) } else OutlinedButton(onClick = { vm.updateSettings { it.copy(passive = true) } }) { Text(tr("guide.052")) })
                            (if (!s.passive) Button(onClick = {}) { Text(tr("guide.053")) } else OutlinedButton(onClick = { vm.updateSettings { it.copy(passive = false) } }) { Text(tr("guide.054")) })
                        }
                        Spacer(Modifier.size(12.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(tr("guide.055"), Modifier.weight(1f))
                            androidx.compose.material3.Switch(checked = s.monitorEnabled, onCheckedChange = { vm.setMonitor(it) })
                        }
                    }
                    else -> {
                        Text(tr("guide.056"), style = MaterialTheme.typography.headlineSmall)
                        Spacer(Modifier.size(12.dp))
                        Text(
                            tr("guide.057"),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (step > 0) OutlinedButton(onClick = { step-- }) { Text(tr("guide.058")) }
                Spacer(Modifier.weight(1f))
                if (step < total - 1) {
                    TextButton(onClick = { vm.finishOnboarding() }) { Text(tr("guide.059")) }
                    Button(onClick = { step++; vm.refreshChecks() }) { Text(tr("guide.060")) }
                } else {
                    Button(onClick = { vm.finishOnboarding() }) { Text(tr("guide.061")) }
                }
            }
        }
    }
}

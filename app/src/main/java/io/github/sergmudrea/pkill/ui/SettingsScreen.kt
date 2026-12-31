@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.sergmudrea.pkill.ui

import kotlinx.coroutines.launch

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.sergmudrea.pkill.BuildConfig
import io.github.sergmudrea.pkill.rules.LogCat
import io.github.sergmudrea.pkill.rules.Policy
import io.github.sergmudrea.pkill.shell.BackendPref
import io.github.sergmudrea.pkill.shell.BackendType
import io.github.sergmudrea.pkill.shell.ShizukuBackend
import kotlin.math.roundToInt

/** A collapsible settings group. */
@Composable
private fun Section(title: String, subtitle: String, startOpen: Boolean = false, content: @Composable () -> Unit) {
    var open by rememberSaveable(title) { mutableStateOf(startOpen) }
    Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 5.dp)) {
        Row(
            Modifier.fillMaxWidth().clickable { open = !open }.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(subtitle, style = MaterialTheme.typography.bodySmall)
            }
            Text(if (open) "▲" else "▼")
        }
        if (open) {
            Column(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp)) { content() }
        }
    }
}

@Composable
private fun SwitchRow(title: String, hint: String? = null, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun SliderRow(title: String, value: Int, range: IntRange, unit: String, onChange: (Int) -> Unit) {
    Text("$title: $value $unit", style = MaterialTheme.typography.bodyLarge)
    Slider(
        value = value.toFloat(),
        onValueChange = { onChange(it.roundToInt()) },
        valueRange = range.first.toFloat()..range.last.toFloat(),
    )
}

@Composable
private fun <T> ChoiceRow(title: String, options: List<Pair<T, String>>, current: T, onPick: (T) -> Unit) {
    Text(title, style = MaterialTheme.typography.bodyLarge)
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEach { (v, label) -> FilterChip(selected = current == v, onClick = { onPick(v) }, label = { Text(label) }) }
    }
    Spacer(Modifier.size(6.dp))
}

@Composable
fun SettingsScreen(vm: MainViewModel, actions: UiActions) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val ui by vm.ui.collectAsStateWithLifecycle()
    val backend by vm.backend.collectAsStateWithLifecycle()
    val dnsOn by vm.dnsVpnRunning.collectAsStateWithLifecycle()
    val pairState by vm.adbPairState.collectAsStateWithLifecycle()
    var confirmReset by remember { mutableStateOf(false) }
    var confirmForgetAdb by remember { mutableStateOf(false) }

    val languages by vm.languages.collectAsStateWithLifecycle()

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 6.dp)) {

        // ---------------------------------------------------------------- 0. Language (bilingual title so anyone finds it)
        val shownName = languages.firstOrNull { it.code == vm.activeLanguage }?.name ?: vm.activeLanguage
        Section(tr("lang.title"), shownName) {
            ChoiceRow(
                tr("lang.pick"),
                listOf(io.github.sergmudrea.pkill.I18n.SYSTEM to tr("lang.system")) + languages.map { it.code to it.name },
                s.language,
            ) { v -> vm.setLanguage(v) }
            val pending = io.github.sergmudrea.pkill.I18n.resolve(LocalContext.current, s.language) != vm.activeLanguage
            if (pending) {
                Text(tr("lang.restart_hint"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                Button(onClick = actions.restartApp) { Text(tr("lang.restart")) }
            }
            if (vm.activeLanguage != io.github.sergmudrea.pkill.I18n.MAIN) {
                val miss = vm.missingKeys(vm.activeLanguage)
                if (miss > 0) Text(tr("lang.missing", miss), style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.size(6.dp))
            Text(tr("lang.translate_hint"), style = MaterialTheme.typography.bodySmall)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(onClick = { actions.exportTranslation(io.github.sergmudrea.pkill.I18n.MAIN) }) { Text(tr("lang.export_en")) }
                if (vm.activeLanguage != io.github.sergmudrea.pkill.I18n.MAIN) {
                    OutlinedButton(onClick = { actions.exportTranslation(vm.activeLanguage) }) { Text(tr("lang.export_current")) }
                }
                OutlinedButton(onClick = actions.importTranslation) { Text(tr("lang.import")) }
            }
            languages.firstOrNull { it.code == s.language && !it.builtIn }?.let { lang ->
                TextButton(onClick = { vm.removeTranslation(lang.code) }) { Text(tr("lang.remove", lang.name)) }
            }
        }

        // ---------------------------------------------------------------- 1. Access
        // ---------------------------------------------------------------- Simple / expert
        Section(tr("expert.title"), if (s.expertMode) tr("expert.on") else tr("expert.off")) {
            SwitchRow(tr("expert.switch"), tr("expert.hint"), s.expertMode) { vm.setExpert(it) }
        }

        Section(tr("settings.001"), tr("settings.003", backend?.type?.label ?: tr("settings.002")), startOpen = backend == null) {
            Text(
                tr("settings.004"),
                style = MaterialTheme.typography.bodySmall,
            )
            Spacer(Modifier.size(6.dp))
            BackendPref.entries.forEach { b ->
                Row(
                    Modifier.fillMaxWidth().clickable { vm.updateSettings { it.copy(backendPref = b) } },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = s.backendPref == b, onClick = { vm.updateSettings { it.copy(backendPref = b) } })
                    Text(
                        when (b) {
                            BackendPref.AUTO -> tr("settings.005")
                            BackendPref.ROOT -> tr("settings.006")
                            BackendPref.SHIZUKU -> tr("settings.007")
                            BackendPref.ADB -> tr("settings.008")
                        },
                    )
                }
            }
            OutlinedButton(onClick = { vm.detect() }) { Text(tr("settings.009")) }

            HorizontalDivider(Modifier.padding(vertical = 10.dp))
            Text(tr("settings.010"), style = MaterialTheme.typography.titleSmall)
            Text(
                when {
                    backend?.type == BackendType.ADB -> tr("settings.011")
                    vm.adbPaired() -> tr("settings.012")
                    else -> tr("settings.013")
                },
                style = MaterialTheme.typography.bodySmall,
            )
            if (pairState.isNotBlank()) Text(pairState, color = MaterialTheme.colorScheme.primary)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = actions.startAdbPairing) { Text(tr("guide.003")) }
                OutlinedButton(onClick = { vm.connectAdb() }) { Text(tr("settings.014")) }
            }
            if (vm.adbPaired()) TextButton(onClick = { confirmForgetAdb = true }) { Text(tr("settings.015")) }

            // ---- keep adb working without Wi-Fi (until reboot)
            if (vm.adbPaired()) {
                val local by vm.adbLocal.collectAsStateWithLifecycle()
                LaunchedEffect(Unit) { vm.refreshAdbLocal() }
                HorizontalDivider(Modifier.padding(vertical = 10.dp))
                SwitchRow(tr("adb.tcp_title"), tr("adb.tcp_hint"), local) { vm.setAdbLocal(it) }
                if (local) Text(tr("adb.tcp_warn"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            // ---- auto-tap: no adb, no Wi-Fi
            HorizontalDivider(Modifier.padding(vertical = 10.dp))
            val ctx = androidx.compose.ui.platform.LocalContext.current
            var autoOn by remember { mutableStateOf(io.github.sergmudrea.pkill.auto.AutoTap.active) }
            LaunchedEffect(Unit) { autoOn = io.github.sergmudrea.pkill.auto.AutoTap.active }
            Text(tr("auto.title"), style = MaterialTheme.typography.titleSmall)
            Text(tr("auto.text"), style = MaterialTheme.typography.bodySmall)
            if (!io.github.sergmudrea.pkill.auto.AutoTap.available) {
                Text(if (io.github.sergmudrea.pkill.BuildConfig.SELF_INSTALL) tr("auto.std") else tr("auto.play"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            } else Text(
                if (autoOn) tr("auto.on") else tr("auto.off"),
                style = MaterialTheme.typography.bodySmall,
                color = if (autoOn) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (io.github.sergmudrea.pkill.auto.AutoTap.available && !autoOn) {
                val scope = androidx.compose.runtime.rememberCoroutineScope()
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (io.github.sergmudrea.pkill.auto.AutoTap.canSelfEnable(ctx)) {
                        Button(onClick = { scope.launch { autoOn = io.github.sergmudrea.pkill.auto.AutoTap.ensure(ctx) } }) { Text(tr("auto.enable")) }
                    } else {
                        Button(onClick = { actions.openIntent(android.content.Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)) }) { Text(tr("auto.open")) }
                        OutlinedButton(onClick = { actions.openAppSettings(ctx.packageName) }) { Text(tr("auto.restricted_btn")) }
                    }
                }
                if (!io.github.sergmudrea.pkill.auto.AutoTap.canSelfEnable(ctx)) Text(tr("auto.restricted"), style = MaterialTheme.typography.labelSmall)
            }
            // Install the full edition / any update through adb: Play Protect does not block shell installs.
            // Not in the Google Play build: Play forbids apps updating themselves outside Play.
            if (io.github.sergmudrea.pkill.BuildConfig.SELF_INSTALL) {
                Text(tr("inst.hint"), style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 6.dp))
                OutlinedButton(enabled = backend != null, onClick = actions.pickApkToInstall) { Text(tr("inst.btn")) }
            }

            HorizontalDivider(Modifier.padding(vertical = 10.dp))
            Text(tr("settings.016"), style = MaterialTheme.typography.titleSmall)
            OutlinedButton(onClick = actions.requestShizuku) {
                Text(if (ShizukuBackend.binderAlive()) tr("settings.017") else tr("settings.018"))
            }
        }

        // ---------------------------------------------------------------- 2. Monitor
        Section(tr("settings.019"), if (!s.monitorEnabled) tr("maint.010") else if (s.passive) tr("settings.020") else tr("settings.021")) {
            SwitchRow(tr("settings.022"), tr("settings.023"), s.monitorEnabled) { vm.setMonitor(it) }
            ChoiceRow(
                tr("settings.024"),
                listOf(true to tr("settings.025"), false to tr("settings.026")),
                s.passive,
            ) { v -> vm.updateSettings { it.copy(passive = v) } }
            Text(
                if (s.passive) tr("settings.027")
                else tr("settings.028"),
                style = MaterialTheme.typography.bodySmall,
            )
            SliderRow(tr("settings.029"), s.sweepSec, 3..120, tr("settings.030")) { v -> vm.updateSettings { it.copy(sweepSec = v) } }
        }

        // ---------------------------------------------------------------- 3. Rules
        Section(tr("settings.031"), tr("settings.032", s.defaultPolicy.ru)) {
            ChoiceRow(
                tr("settings.033"),
                Policy.entries.map { it to it.ru },
                s.defaultPolicy,
            ) { p -> vm.updateSettings { it.copy(defaultPolicy = p) } }
            Text(tr("settings.034"), style = MaterialTheme.typography.bodySmall)
            SwitchRow(tr("settings.035"), tr("settings.036"), s.protectSystem) { v ->
                vm.updateSettings { it.copy(protectSystem = v) }
            }
            SliderRow(tr("settings.037"), s.askTimeoutSec, 10..120, tr("settings.030")) { v -> vm.updateSettings { it.copy(askTimeoutSec = v) } }
            ChoiceRow(tr("settings.038"), listOf(Policy.DENY to tr("settings.039"), Policy.ALLOW to tr("settings.040")), s.askFallback) { p ->
                vm.updateSettings { it.copy(askFallback = p) }
            }
        }

        // ---------------------------------------------------------------- 4. Network
        Section(tr("settings.041"), if (dnsOn) tr("noroot.021") else tr("settings.042")) {
            SwitchRow(tr("settings.043"), tr("settings.044"), dnsOn) {
                if (it) actions.startDnsVpn() else actions.stopDnsVpn()
            }
            SwitchRow(tr("settings.045"), tr("settings.046"), s.netLog) { v ->
                vm.updateSettings { it.copy(netLog = v) }
            }
            SliderRow(tr("settings.047"), s.netLogSec, 5..300, tr("settings.030")) { v -> vm.updateSettings { it.copy(netLogSec = v) } }
            SliderRow(tr("settings.048"), s.netRefreshSec, 1..30, tr("settings.030")) { v -> vm.updateSettings { it.copy(netRefreshSec = v) } }
            Text(tr("settings.049"), style = MaterialTheme.typography.bodySmall)
        }

        // ---------------------------------------------------------------- 5. Journal
        Section(tr("settings.050"), tr("settings.051", s.logCats.size, LogCat.entries.size, s.journalMax)) {
            Text(tr("settings.052"), style = MaterialTheme.typography.bodyLarge)
            LogCat.entries.forEach { c ->
                Row(
                    Modifier.fillMaxWidth().clickable { vm.toggleLogCat(c) },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = c in s.logCats, onCheckedChange = { vm.toggleLogCat(c) })
                    Text(c.ru, style = MaterialTheme.typography.bodyMedium)
                }
            }
            Text(tr("settings.053"), style = MaterialTheme.typography.bodySmall)
            SliderRow(tr("settings.054"), s.journalMax, 50..2000, "") { v -> vm.updateSettings { it.copy(journalMax = (v / 50) * 50) } }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = actions.exportJournal) { Text(tr("settings.055")) }
                OutlinedButton(onClick = { vm.clearLog() }) { Text(tr("noroot.023")) }
            }
            OutlinedButton(onClick = { vm.showBootLog() }) { Text(tr("settings.056")) }
        }

        // ---------------------------------------------------------------- 6. Processes
        Section(tr("settings.057"), tr("settings.058")) {
            ChoiceRow(
                tr("settings.059"),
                ProcFilter.entries.map { it.name to it.ru },
                s.defaultFilter,
            ) { v -> vm.updateSettings { it.copy(defaultFilter = v) } }
            ChoiceRow(
                tr("settings.060"),
                ProcSort.entries.map { it.name to it.ru },
                s.defaultSort,
            ) { v -> vm.updateSettings { it.copy(defaultSort = v) } }
            SwitchRow(tr("settings.061"), tr("settings.062"), s.showKernel) { v -> vm.updateSettings { it.copy(showKernel = v) } }
            SwitchRow(
                tr("settings.063"),
                tr("settings.064"),
                s.groupProcs,
            ) { v -> vm.updateSettings { it.copy(groupProcs = v) } }
            TextButton(onClick = { vm.updateSettings { it.copy(collapsedGroups = emptySet()) } }) { Text(tr("settings.065")) }
        }

        // ---------------------------------------------------------------- 6b. Clean memory
        Section(tr("settings.066"), tr("settings.067", s.cleanKeep.size)) {
            Text(
                tr("settings.068"),
                style = MaterialTheme.typography.bodySmall,
            )
            SwitchRow(tr("settings.069"), tr("settings.070"), s.cleanKeepFgs) { v ->
                vm.updateSettings { it.copy(cleanKeepFgs = v) }
            }
            SwitchRow(tr("settings.071"), null, s.cleanKeepAllowRules) { v ->
                vm.updateSettings { it.copy(cleanKeepAllowRules = v) }
            }
            SwitchRow(
                tr("settings.072"),
                tr("settings.073"),
                s.cleanSystemApps,
            ) { v -> vm.updateSettings { it.copy(cleanSystemApps = v) } }
            SwitchRow(tr("settings.074"), tr("settings.075"), s.cleanKillAll) { v ->
                vm.updateSettings { it.copy(cleanKillAll = v) }
            }
            Text(tr("settings.076"), style = MaterialTheme.typography.bodyLarge)
            var newKeep by rememberSaveable { mutableStateOf("") }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                androidx.compose.material3.OutlinedTextField(
                    value = newKeep, onValueChange = { newKeep = it.trim() },
                    label = { Text(tr("settings.077")) },
                    singleLine = true, modifier = Modifier.weight(1f),
                )
                OutlinedButton(
                    onClick = { if (newKeep.contains('.')) vm.updateSettings { it.copy(cleanKeep = it.cleanKeep + newKeep) }; newKeep = "" },
                    enabled = newKeep.contains('.'),
                ) { Text(tr("screens.014")) }
            }
            if (s.cleanKeep.isEmpty()) Text(tr("settings.078"), style = MaterialTheme.typography.bodySmall)
            s.cleanKeep.sorted().forEach { k ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(k, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = { vm.removeKeep(k) }) { Text(tr("settings.079")) }
                }
            }
        }

        // ---------------------------------------------------------------- 7. Look
        Section(tr("settings.080"), tr("settings.081")) {
            ChoiceRow(tr("settings.082"), listOf(0 to tr("settings.083"), 1 to tr("settings.084"), 2 to tr("settings.085")), s.theme) { v -> vm.updateSettings { it.copy(theme = v) } }
            SwitchRow(tr("settings.086"), null, s.dynamicColor) { v -> vm.updateSettings { it.copy(dynamicColor = v) } }
            ChoiceRow(
                tr("settings.087"),
                listOf(0.85f to tr("settings.088"), 1f to tr("settings.089"), 1.15f to tr("settings.090"), 1.3f to tr("settings.091")),
                s.textScale,
            ) { v -> vm.updateSettings { it.copy(textScale = v) } }
            ChoiceRow(
                tr("settings.092"),
                listOf(0 to tr("home.tab"), 1 to tr("apps.tab"), 2 to tr("home.tasks"), 3 to tr("app.002"), 4 to tr("app.005")),
                s.startTab,
            ) { v -> vm.updateSettings { it.copy(startTab = v) } }
            SwitchRow(tr("settings.093"), tr("settings.094"), s.hints) { v ->
                vm.updateSettings { it.copy(hints = v, dismissedHints = if (v) emptySet() else it.dismissedHints) }
            }
        }

        // ---------------------------------------------------------------- 8. Maintenance
        Section(tr("settings.095"), tr("settings.096")) {
            Button(onClick = { vm.showStatus(true) }) { Text(tr("settings.097")) }
            Spacer(Modifier.size(6.dp))
            SwitchRow(
                tr("maint.007"),
                tr("settings.098"),
                ui.batteryOk,
            ) { actions.openBatterySettings() }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = actions.exportBackup) { Text(tr("settings.099")) }
                OutlinedButton(onClick = actions.importBackup) { Text(tr("settings.100")) }
            }
            Text(tr("settings.101"), style = MaterialTheme.typography.bodySmall)
            Text(tr("guide.014"), style = MaterialTheme.typography.titleSmall)
            Text(
                tr("settings.102"),
                style = MaterialTheme.typography.bodySmall,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { actions.shareText(tr("guide.013"), vm.actionLogText()) }) { Text(tr("settings.103")) }
                OutlinedButton(onClick = { vm.showActionLog() }) { Text(tr("settings.104")) }
                TextButton(onClick = { vm.clearActionLog() }) { Text(tr("noroot.023")) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { vm.showDiagnostics() }) { Text(tr("guide.012")) }
                OutlinedButton(onClick = { actions.openUrl("https://github.com/sergmudrea/android-pkill/releases/latest") }) { Text(tr("settings.105")) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { vm.restartOnboarding() }) { Text(tr("settings.106")) }
                TextButton(onClick = { confirmReset = true }) { Text(tr("settings.107")) }
            }
            Text(tr("settings.108", BuildConfig.VERSION_NAME), style = MaterialTheme.typography.bodySmall)
        }

        // ---------------------------------------------------------------- 9. Advanced
        Section(tr("settings.109"), tr("settings.110")) {
            // LSPosed module: block before start (Thanox's strongest idea).
            Text(tr("xp.title"), style = MaterialTheme.typography.titleSmall)
            val xpOn = io.github.sergmudrea.pkill.xposed.XposedStatus.active
            Text(
                if (xpOn) tr("xp.active") else tr("xp.inactive"),
                style = MaterialTheme.typography.bodySmall,
                color = if (xpOn) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (xpOn) {
                SwitchRow(tr("xp.block"), tr("xp.block_hint"), s.xposedBlock) { vm.setXposed(block = it) }
                SwitchRow(tr("xp.open"), tr("xp.open_hint"), s.xposedBlockOpen) { vm.setXposed(open = it) }
            } else {
                Text(tr("xp.howto"), style = MaterialTheme.typography.bodySmall)
            }
            HorizontalDivider(Modifier.padding(vertical = 10.dp))
            DeviceOwnerSection(vm)
            HorizontalDivider(Modifier.padding(vertical = 10.dp))
            Text(tr("settings.111"), style = MaterialTheme.typography.titleSmall)
            Text(
                when (ui.moduleInstalled) {
                    true -> tr("settings.112")
                    false -> tr("settings.113")
                    null -> tr("settings.114")
                },
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Spacer(Modifier.size(24.dp))
    }

    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text(tr("settings.115")) },
            text = { Text(tr("settings.116")) },
            confirmButton = { TextButton(onClick = { confirmReset = false; vm.resetSettings() }) { Text(tr("settings.117")) } },
            dismissButton = { TextButton(onClick = { confirmReset = false }) { Text(tr("screens.028")) } },
        )
    }
    if (confirmForgetAdb) {
        AlertDialog(
            onDismissRequest = { confirmForgetAdb = false },
            title = { Text(tr("settings.118")) },
            text = { Text(tr("settings.119")) },
            confirmButton = { TextButton(onClick = { confirmForgetAdb = false; vm.forgetAdb() }) { Text(tr("settings.120")) } },
            dismissButton = { TextButton(onClick = { confirmForgetAdb = false }) { Text(tr("screens.028")) } },
        )
    }
}

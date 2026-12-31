@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.sergmudrea.pkill.ui

import io.github.sergmudrea.pkill.tr
import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.sergmudrea.pkill.Graph
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun fmtTime(ms: Long): String = SimpleDateFormat("dd.MM HH:mm:ss", Locale.getDefault()).format(Date(ms))

@Composable
fun PkillTheme(content: @Composable () -> Unit) {
    val s by Graph.settings.state.collectAsStateWithLifecycle()
    val dark = when (s.theme) {
        1 -> false
        2 -> true
        else -> isSystemInDarkTheme()
    }
    val ctx = LocalContext.current
    val scheme = when {
        s.dynamicColor && Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        dark -> darkColorScheme()
        else -> lightColorScheme()
    }
    val d = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(d.density, d.fontScale * s.textScale)) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}

private data class Tab(val title: String, val icon: ImageVector)

private val TABS = listOf(
    Tab(tr("home.tab"), Icons.Default.Home),
    Tab(tr("apps.tab"), Icons.Default.Menu),
    Tab(tr("home.tasks"), Icons.AutoMirrored.Filled.List),
    Tab(tr("app.002"), Icons.Default.Share),
    Tab(tr("app.005"), Icons.Default.Settings),
)

@Composable
fun AppRoot(vm: MainViewModel, actions: UiActions) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    if (!settings.onboarded) {
        Onboarding(vm, actions)
        return
    }
    var tab by rememberSaveable { mutableIntStateOf(settings.startTab.coerceIn(0, 4)) }
    // The journal opens over any tab (bell icon, Home cards); Back closes it.
    var journal by rememberSaveable { mutableStateOf(false) }
    val storage by vm.storageOpen.collectAsStateWithLifecycle()
    androidx.activity.compose.BackHandler(enabled = journal) { journal = false }
    androidx.activity.compose.BackHandler(enabled = !journal && tab != 0) { tab = 0 }
    val backend by vm.backend.collectAsStateWithLifecycle()
    val ui by vm.ui.collectAsStateWithLifecycle()
    val snack = remember { SnackbarHostState() }
    LaunchedEffect(Unit) { vm.toast.collect { snack.showSnackbar(it) } }
    LaunchedEffect(Unit) { vm.refreshChecks() }
    val problems = ui.checks.count { !it.ok && !it.optional }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column(Modifier.clickable { vm.showStatus(true) }) {
                        Text("android-pkill")
                        Text(
                            tr("app.008", backend?.type?.label ?: if (ui.usageAccess) tr("app.006") else tr("app.007")) +
                                if (problems > 0) tr("app.009", problems) else "",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (problems > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                actions = {
                    IconButton(onClick = { journal = !journal }) {
                        Icon(Icons.Default.Notifications, tr("app.003"), tint = if (journal) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                    }
                    IconButton(onClick = { vm.showStatus(true) }) {
                        Icon(
                            if (problems > 0) Icons.Default.Warning else Icons.Default.CheckCircle,
                            tr("app.010"),
                            tint = if (problems > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                        )
                    }
                    IconButton(onClick = { vm.showHelp(true) }) { Icon(Icons.Default.Info, tr("app.011")) }
                },
            )
        },
        bottomBar = {
            NavigationBar {
                TABS.forEachIndexed { i, t ->
                    NavigationBarItem(
                        selected = tab == i && !journal && storage == null,
                        onClick = { tab = i; journal = false; vm.storageOpen.value = null },
                        icon = { Icon(t.icon, null) },
                        label = {
                            Text(
                                t.title,
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                maxLines = 1,
                                softWrap = false,
                            )
                        },
                    )
                }
            }
        },
        snackbarHost = { SnackbarHost(snack) },
    ) { pad ->
        ui.textDialog?.let { (title, text) ->
            AlertDialog(
                onDismissRequest = { vm.closeDialog() },
                title = { Text(title) },
                text = {
                    SelectionContainer {
                        Text(
                            text,
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.verticalScroll(rememberScrollState()),
                        )
                    }
                },
                confirmButton = { TextButton(onClick = { vm.closeDialog() }) { Text(tr("app.012")) } },
                dismissButton = { TextButton(onClick = { actions.copyText(text) }) { Text(tr("app.013")) } },
            )
        }
        Box(Modifier.padding(pad)) {
            if (storage != null) StorageScreen(vm, actions, storage ?: 0) { vm.storageOpen.value = null }
            else if (journal) Column {
                TabHint(vm, "log", tr("app.016"))
                EventsScreen(vm)
            } else when (tab) {
                0 -> HomeScreen(
                    vm, actions,
                    openTab = { tab = it },
                    openApps = { vm.appsSub.value = it; tab = 1 },
                    openJournal = { journal = true },
                )
                1 -> AppsScreen(vm, actions)
                2 -> TaskManagerScreen(vm, actions)
                3 -> Column {
                    TabHint(vm, "net", tr("app.015"))
                    NetworkScreen(vm, actions)
                }
                else -> SettingsScreen(vm, actions)
            }
        }
    }
    StatusSheet(vm, actions) { tab = 4 }
    HelpDialog(vm)
}

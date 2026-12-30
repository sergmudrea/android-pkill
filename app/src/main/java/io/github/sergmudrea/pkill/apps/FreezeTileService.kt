package io.github.sergmudrea.pkill.apps

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import io.github.sergmudrea.pkill.ActionLog
import io.github.sergmudrea.pkill.Graph
import io.github.sergmudrea.pkill.monitor.Enforcer
import io.github.sergmudrea.pkill.shell.ShellManager
import io.github.sergmudrea.pkill.tr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Quick Settings tile (pull down the shade twice → edit → add "Freeze apps").
 * One tap freezes every app on the freeze list; the next tap unfreezes them.
 */
class FreezeTileService : TileService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun frozenNow(): Boolean {
        val list = Graph.settings.state.value.freezeList
        if (list.isEmpty()) return false
        val pm = packageManager
        return list.all { p ->
            runCatching { pm.getApplicationInfo(p, 0).flags and android.content.pm.ApplicationInfo.FLAG_SUSPENDED != 0 }.getOrDefault(true)
        }
    }

    private fun refresh() {
        val t = qsTile ?: return
        val list = Graph.settings.state.value.freezeList
        t.state = when {
            list.isEmpty() -> Tile.STATE_UNAVAILABLE
            frozenNow() -> Tile.STATE_ACTIVE
            else -> Tile.STATE_INACTIVE
        }
        t.label = tr("freeze.tile")
        if (android.os.Build.VERSION.SDK_INT >= 29) t.subtitle = if (list.isEmpty()) tr("freeze.tile_empty") else tr("freeze.tile_n", list.size)
        t.updateTile()
    }

    override fun onStartListening() {
        Graph.init(this)
        refresh()
    }

    override fun onClick() {
        Graph.init(this)
        val list = Graph.settings.state.value.freezeList
        if (list.isEmpty()) return
        val freeze = !frozenNow()
        scope.launch {
            if (ShellManager.backend.value == null) ShellManager.detect(Graph.settings.state.value.backendPref)
            var ok = 0
            for (p in list) if (Enforcer.freeze(this@FreezeTileService, p, freeze).ok) ok++
            ActionLog.add("FREEZE", tr(if (freeze) "freeze.done" else "freeze.undone", ok, list.size))
            kotlinx.coroutines.withContext(Dispatchers.Main) { refresh() }
        }
    }
}

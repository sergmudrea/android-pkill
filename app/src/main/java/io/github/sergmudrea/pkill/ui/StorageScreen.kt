@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package io.github.sergmudrea.pkill.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.sergmudrea.pkill.storage.DupGroup
import io.github.sergmudrea.pkill.storage.FileItem
import io.github.sergmudrea.pkill.storage.Kind
import io.github.sergmudrea.pkill.storage.Leftover
import io.github.sergmudrea.pkill.storage.Node
import io.github.sergmudrea.pkill.storage.StorageModel
import io.github.sergmudrea.pkill.storage.StorageScan
import io.github.sergmudrea.pkill.storage.Treemap
import io.github.sergmudrea.pkill.proc.fmtBytes
import io.github.sergmudrea.pkill.tr

private val KIND_COLORS = mapOf(
    Kind.IMAGE to Color(0xFF4CAF50), Kind.VIDEO to Color(0xFFE53935), Kind.AUDIO to Color(0xFF8E24AA),
    Kind.DOC to Color(0xFF1E88E5), Kind.ARCHIVE to Color(0xFFFB8C00), Kind.APK to Color(0xFF00ACC1),
    Kind.OTHER to Color(0xFF9E9E9E),
)
private val DIR_COLORS = listOf(
    Color(0xFF5C6BC0), Color(0xFF26A69A), Color(0xFFAB47BC), Color(0xFFFFA726), Color(0xFF42A5F5),
    Color(0xFFEF5350), Color(0xFF66BB6A), Color(0xFF8D6E63), Color(0xFF78909C), Color(0xFFEC407A),
)

/** Shared storage like WinDirStat: tiles sized by weight, folders you can open, big files, copies, cleanup. */
@Composable
fun StorageScreen(vm: MainViewModel, actions: UiActions, startTab: Int = 0, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val st by StorageModel.ui.collectAsStateWithLifecycle()
    var sub by remember { mutableIntStateOf(startTab) }
    val path = remember { mutableStateListOf<Node>() }
    var access by remember { mutableStateOf(StorageModel.hasAccess(ctx)) }
    LaunchedEffect(Unit) {
        StorageModel.refreshSpace()
        access = StorageModel.hasAccess(ctx)
        if (access && st.report == null && !st.scanning) StorageModel.scan(ctx)
        if (st.apps == null) StorageModel.loadApps(ctx)
    }
    androidx.activity.compose.BackHandler(enabled = true) {
        if (sub == 1 && path.size > 1) path.removeAt(path.size - 1) else onClose()
    }
    st.message?.let { m ->
        AlertDialog(
            onDismissRequest = { StorageModel.clearMessage() },
            text = { Text(m) },
            confirmButton = { TextButton(onClick = { StorageModel.clearMessage() }) { Text(tr("app.012")) } },
        )
    }

    Column(Modifier.fillMaxSize()) {
        // ---- phone storage bar
        Column(Modifier.padding(12.dp)) {
            val used = (st.total - st.free).coerceAtLeast(0)
            Text(tr("st.title"), style = MaterialTheme.typography.titleMedium)
            if (st.total > 0) {
                Text(tr("st.used", fmtBytes(used), fmtBytes(st.total), fmtBytes(st.free)), style = MaterialTheme.typography.bodySmall)
                LinearProgressIndicator(progress = { used.toFloat() / st.total }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
            }
            st.report?.let { r ->
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    r.byKind.entries.sortedByDescending { it.value }.forEach { (k, v) ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(10.dp).background(KIND_COLORS.getValue(k), RoundedCornerShape(2.dp)))
                            Text(" " + tr(k.key) + " " + fmtBytes(v), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }
        if (!access) {
            Card(Modifier.padding(12.dp)) {
                Column(Modifier.padding(12.dp)) {
                    Text(tr("st.access_title"), style = MaterialTheme.typography.titleSmall)
                    Text(tr("st.access_text"), style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { actions.openIntent(StorageModel.accessIntent(ctx)) }) { Text(tr("st.access_btn")) }
                        OutlinedButton(onClick = {
                            access = StorageModel.hasAccess(ctx)
                            if (access) StorageModel.scan(ctx)
                        }) { Text(tr("st.access_check")) }
                    }
                }
            }
        }
        SecondaryTabRow(selectedTabIndex = sub) {
            listOf(tr("st.tab_ram"), tr("st.tab_folders"), tr("st.tab_big"), tr("st.tab_dups"), tr("st.tab_clean")).forEachIndexed { i, t ->
                Tab(selected = sub == i, onClick = { sub = i }, text = { Text(t, maxLines = 1) })
            }
        }
        if (st.scanning) Column(Modifier.padding(12.dp)) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(tr("st.scanning", st.scanned, st.scanDir), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            TextButton(onClick = { StorageModel.stop() }) { Text(tr("st.stop")) }
        }
        st.busy?.let { b ->
            Column(Modifier.padding(horizontal = 12.dp)) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(b, style = MaterialTheme.typography.bodySmall)
            }
        }
        when (sub) {
            0 -> RamTab(vm)
            1 -> FoldersTab(st.report?.root, st.version, path) { StorageModel.scan(ctx) }
            2 -> BigTab(st.report?.big.orEmpty(), st.version)
            3 -> DupsTab(st.dups, st.dupProgress, st.report != null)
            else -> CleanTab(actions)
        }
    }
}

// ---------------------------------------------------------------- folders + treemap
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FoldersTab(root: Node?, version: Int, path: MutableList<Node>, rescan: () -> Unit) {
    if (root == null) {
        Box(Modifier.fillMaxSize().padding(24.dp)) { Text(tr("st.no_scan")) }
        return
    }
    if (path.isEmpty() || path.first() !== root) { path.clear(); path += root }
    val cur = path.last()
    val children = remember(cur, version) { cur.sorted() }
    var ask by remember { mutableStateOf<Node?>(null) }
    ask?.let { n ->
        ConfirmDelete(listOf(n.path), n.size, onDone = { ask = null })
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                path.joinToString(" › ") { if (it === root) tr("st.root") else it.name },
                style = MaterialTheme.typography.labelMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(fmtBytes(cur.size), style = MaterialTheme.typography.labelLarge)
            TextButton(onClick = rescan) { Text(tr("st.rescan")) }
        }
        TreemapView(children, cur.size, version, onOpen = { n -> if (n.isDir) path += n }, onLong = { ask = it })
        Text(tr("st.hint_tiles"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 12.dp))
        LazyColumn(Modifier.fillMaxSize()) {
            items(children.take(500), key = { it.path }) { n ->
                val frac = if (cur.size > 0) n.size.toFloat() / cur.size else 0f
                Column(
                    Modifier.fillMaxWidth()
                        .combinedClickable(onClick = { if (n.isDir) path += n }, onLongClick = { ask = n })
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(12.dp).background(colorOf(n, children.indexOf(n)), RoundedCornerShape(3.dp)))
                        Spacer(Modifier.width(8.dp))
                        Text((if (n.isDir) "📁 " else "") + n.name, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        Text(fmtBytes(n.size), style = MaterialTheme.typography.labelMedium)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        LinearProgressIndicator(progress = { frac }, modifier = Modifier.weight(1f).height(6.dp).clip(RoundedCornerShape(3.dp)))
                        Text(
                            " %.1f%%".format(frac * 100) + if (n.isDir) " · " + tr("st.files", n.files) else "",
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
            }
        }
    }
}

private fun colorOf(n: Node, i: Int): Color =
    if (n.isDir) DIR_COLORS[(i.coerceAtLeast(0)) % DIR_COLORS.size] else KIND_COLORS.getValue(n.kind)

@Composable
private fun TreemapView(children: List<Node>, total: Long, version: Int, onOpen: (Node) -> Unit, onLong: (Node) -> Unit) {
    val shown = remember(children, version) { children.filter { it.size > 0 }.take(80) }
    Tiles(
        names = shown.map { it.name }, sizes = shown.map { it.size },
        colors = shown.mapIndexed { i, n -> colorOf(n, i) },
        key = version,
        onTap = { onOpen(shown[it]) }, onLong = { onLong(shown[it]) },
    )
}

/** Squarified tiles: each rectangle's area is its share of the total. */
@Composable
internal fun Tiles(
    names: List<String>, sizes: List<Long>, colors: List<Color>, key: Any?,
    height: androidx.compose.ui.unit.Dp = 220.dp, format: (Long) -> String = ::fmtBytes,
    onTap: (Int) -> Unit = {}, onLong: (Int) -> Unit = {},
) {
    val measurer = rememberTextMeasurer()
    var size by remember { mutableStateOf(Size.Zero) }
    val rects = remember(sizes, size, key) { Treemap.layout(sizes.map { it.toDouble() }, size.width, size.height) }
    Canvas(
        Modifier.fillMaxWidth().height(height).padding(horizontal = 12.dp).clip(RoundedCornerShape(8.dp))
            .pointerInput(rects) {
                fun hit(o: Offset) = rects.indexOfFirst { r -> o.x >= r.x && o.x < r.x + r.w && o.y >= r.y && o.y < r.y + r.h }
                detectTapGestures(
                    onTap = { o -> hit(o).takeIf { it >= 0 }?.let(onTap) },
                    onLongPress = { o -> hit(o).takeIf { it >= 0 }?.let(onLong) },
                )
            },
    ) {
        size = this.size
        rects.forEachIndexed { i, r ->
            if (r.w <= 0 || r.h <= 0 || i >= names.size) return@forEachIndexed
            drawRect(colors[i], Offset(r.x, r.y), Size(r.w, r.h))
            drawRect(Color.Black.copy(alpha = 0.35f), Offset(r.x, r.y), Size(r.w, r.h), style = Stroke(1.5f))
            if (r.w > 70 && r.h > 36) {
                val layout = measurer.measure(
                    names[i] + "\n" + format(sizes[i]), TextStyle(color = Color.White, fontSize = 10.sp),
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                    constraints = androidx.compose.ui.unit.Constraints(maxWidth = (r.w - 8).toInt().coerceAtLeast(1)),
                )
                drawText(layout, topLeft = Offset(r.x + 4, r.y + 3))
            }
        }
    }
}

// ---------------------------------------------------------------- RAM: who eats how much
private data class RamApp(val key: String, val label: String, val kb: Long, val procs: Int)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RamTab(vm: MainViewModel) {
    val ctx = LocalContext.current
    val ui by vm.ui.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.scan(false) }
    val mi = remember(ui.procs) {
        android.app.ActivityManager.MemoryInfo().also { ctx.getSystemService(android.app.ActivityManager::class.java).getMemoryInfo(it) }
    }
    val apps = remember(ui.procs) {
        ui.procs.filter { it.rssKb > 0 }.groupBy { it.pkg ?: it.name }.map { (k, list) ->
            RamApp(k, vm.appLabel(k) ?: k, list.sumOf { it.rssKb }, list.size)
        }.sortedByDescending { it.kb }
    }
    var open by remember { mutableStateOf<RamApp?>(null) }
    open?.let { a ->
        AlertDialog(
            onDismissRequest = { open = null },
            title = { Text(a.label) },
            text = { Text(tr("st.ram_app", fmtBytes(a.kb * 1024), a.procs)) },
            confirmButton = {
                TextButton(enabled = a.key.contains('.'), onClick = { vm.closeApp(a.key); open = null }) { Text(tr("home.close")) }
            },
            dismissButton = { TextButton(onClick = { open = null }) { Text(tr("st.cancel")) } },
        )
    }
    val used = mi.totalMem - mi.availMem
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(12.dp)) {
            Text(tr("st.ram_used", fmtBytes(used), fmtBytes(mi.totalMem), fmtBytes(mi.availMem)), style = MaterialTheme.typography.bodySmall)
            LinearProgressIndicator(progress = { used.toFloat() / mi.totalMem.coerceAtLeast(1) }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
            Text(tr("st.ram_hint"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val top = apps.take(40)
        Tiles(
            names = top.map { it.label }, sizes = top.map { it.kb * 1024 },
            colors = top.indices.map { DIR_COLORS[it % DIR_COLORS.size] }, key = ui.procs, height = 180.dp,
            onTap = { open = top[it] },
        )
        if (apps.isEmpty()) Text(tr("st.ram_none"), Modifier.padding(12.dp))
        val max = apps.firstOrNull()?.kb ?: 1
        LazyColumn(Modifier.fillMaxSize()) {
            items(apps, key = { it.key }) { a ->
                Column(Modifier.fillMaxWidth().combinedClickable(onClick = { open = a }).padding(horizontal = 12.dp, vertical = 6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (a.key.contains('.')) AppIcon(a.key, a.label, 24.dp) else Box(Modifier.size(24.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(a.label, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        Text(fmtBytes(a.kb * 1024), style = MaterialTheme.typography.labelMedium)
                    }
                    // The biggest one fills the whole bar, the rest in proportion to it.
                    LinearProgressIndicator(
                        progress = { a.kb.toFloat() / max },
                        modifier = Modifier.fillMaxWidth().padding(top = 3.dp).height(8.dp).clip(RoundedCornerShape(4.dp)),
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------- big files
@Composable
private fun BigTab(big: List<FileItem>, version: Int) {
    val sel = remember(version) { mutableStateListOf<String>() }
    var ask by remember { mutableStateOf(false) }
    if (ask) ConfirmDelete(sel.toList(), big.filter { it.path in sel }.sumOf { it.size }) { ask = false; sel.clear() }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(tr("st.big_hint", fmtBytes(StorageScan.BIG_MIN)), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            Button(enabled = sel.isNotEmpty(), onClick = { ask = true }) { Text(tr("st.delete_n", sel.size)) }
        }
        if (big.isEmpty()) Text(tr("st.none"), Modifier.padding(12.dp))
        LazyColumn {
            items(big, key = { it.path }) { f -> FileRow(f, f.path in sel) { if (it) sel += f.path else sel -= f.path } }
        }
    }
}

@Composable
private fun FileRow(f: FileItem, checked: Boolean, onCheck: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked, onCheck)
        Box(Modifier.size(10.dp).background(KIND_COLORS.getValue(Kind.of(f.name)), RoundedCornerShape(2.dp)))
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(f.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(f.path.removePrefix(StorageModel.root).substringBeforeLast('/'), style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(fmtBytes(f.size), style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(end = 8.dp))
    }
}

// ---------------------------------------------------------------- duplicates
@Composable
private fun DupsTab(dups: List<DupGroup>?, progress: Pair<Int, Int>?, scanned: Boolean) {
    val sel = remember(dups) {
        mutableStateListOf<String>().apply { dups?.forEach { g -> val k = StorageScan.keeper(g); addAll(g.files.filter { it != k }.map { it.path }) } }
    }
    var ask by remember { mutableStateOf(false) }
    val selSize = dups.orEmpty().sumOf { g -> g.files.count { it.path in sel } * g.size }
    if (ask) ConfirmDelete(sel.toList(), selSize) { ask = false }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (dups == null) tr("st.dup_hint") else tr("st.dup_found", dups.size, fmtBytes(dups.sumOf { it.waste })),
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f),
            )
            if (dups == null) Button(enabled = scanned && progress == null, onClick = { StorageModel.findDuplicates() }) { Text(tr("st.dup_find")) }
            else Button(enabled = sel.isNotEmpty(), onClick = { ask = true }) { Text(tr("st.delete_n", sel.size)) }
        }
        progress?.let { (a, b) ->
            LinearProgressIndicator(progress = { if (b > 0) a.toFloat() / b else 0f }, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp))
        }
        if (dups != null) Text(tr("st.dup_keep"), style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 12.dp))
        LazyColumn {
            dups.orEmpty().forEach { g ->
                item(key = "h" + g.files.first().path) {
                    Text(tr("st.dup_group", g.files.size, fmtBytes(g.size)), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(start = 12.dp, top = 10.dp))
                }
                items(g.files, key = { "f" + it.path }) { f ->
                    FileRow(f, f.path in sel) { on ->
                        // Never let every copy of a group be selected.
                        if (on && g.files.count { it.path in sel } >= g.files.size - 1) return@FileRow
                        if (on) sel += f.path else sel -= f.path
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- cache, leftovers, apps by size
@Composable
private fun CleanTab(actions: UiActions) {
    val ctx = LocalContext.current
    val st by StorageModel.ui.collectAsStateWithLifecycle()
    val adb = io.github.sergmudrea.pkill.shell.ShellManager.backend.collectAsStateWithLifecycle().value != null
    val leftSel = remember(st.leftovers) { mutableStateListOf<String>().apply { st.leftovers?.let { l -> addAll(l.map { it.path }) } } }
    var askLeft by remember { mutableStateOf(false) }
    if (askLeft) {
        val items = st.leftovers.orEmpty().filter { it.path in leftSel }
        AlertDialog(
            onDismissRequest = { askLeft = false },
            title = { Text(tr("st.confirm_title")) },
            text = { Text(tr("st.left_confirm", items.size, fmtBytes(items.sumOf { it.size }))) },
            confirmButton = { TextButton(onClick = { askLeft = false; StorageModel.deleteLeftovers(ctx, items) }) { Text(tr("st.delete")) } },
            dismissButton = { TextButton(onClick = { askLeft = false }) { Text(tr("st.cancel")) } },
        )
    }
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        item {
            val apps = st.apps.orEmpty()
            val cache = apps.sumOf { it.cache }
            Card(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Column(Modifier.padding(12.dp)) {
                    Text(tr("st.cache_title"), style = MaterialTheme.typography.titleSmall)
                    Text(
                        if (st.apps == null) tr("st.cache_unknown") else tr("st.cache_total", fmtBytes(cache)),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(if (adb) tr("st.cache_how_adb") else tr("st.cache_how_auto"), style = MaterialTheme.typography.labelSmall)
                    Button(
                        enabled = st.busy == null,
                        onClick = {
                            val top = apps.filter { it.cache > 1024 * 1024 }.sortedByDescending { it.cache }.take(25).map { it.pkg }
                            StorageModel.clearCaches(ctx, top)
                        },
                    ) { Text(tr("st.cache_btn")) }
                }
            }
        }
        item {
            Card(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Column(Modifier.padding(12.dp)) {
                    Text(tr("st.left_title"), style = MaterialTheme.typography.titleSmall)
                    Text(if (adb) tr("st.left_how_adb") else tr("st.left_how"), style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(enabled = st.busy == null, onClick = { StorageModel.findLeftovers(ctx) }) { Text(tr("st.left_find")) }
                        if (!st.leftovers.isNullOrEmpty()) Button(enabled = leftSel.isNotEmpty() && st.busy == null, onClick = { askLeft = true }) {
                            Text(tr("st.delete_n", leftSel.size))
                        }
                    }
                    st.leftovers?.let { l ->
                        if (l.isEmpty()) Text(tr("st.left_none"), style = MaterialTheme.typography.bodySmall)
                        l.forEach { x: Leftover ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(x.path in leftSel, { on -> if (on) leftSel += x.path else leftSel -= x.path })
                                Column(Modifier.weight(1f)) {
                                    Text(x.pkg, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(x.path.removePrefix(StorageModel.root + "/").substringBeforeLast('/'), style = MaterialTheme.typography.labelSmall)
                                }
                                Text(fmtBytes(x.size), style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
            }
        }
        item {
            Text(tr("st.apps_title"), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 10.dp))
            if (st.apps == null) Text(tr("st.apps_need"), style = MaterialTheme.typography.bodySmall)
        }
        val apps = st.apps.orEmpty()
        val max = apps.firstOrNull()?.total ?: 1
        items(apps.take(40), key = { "a" + it.pkg }) { a ->
            Column(
                Modifier.fillMaxWidth().combinedClickableCompat { actions.openAppSettings(a.pkg) }.padding(vertical = 6.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AppIcon(a.pkg, a.label, 28.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(a.label, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Text(fmtBytes(a.total), style = MaterialTheme.typography.labelMedium)
                }
                LinearProgressIndicator(progress = { a.total.toFloat() / max }, modifier = Modifier.fillMaxWidth().padding(top = 3.dp).height(5.dp))
                Text(
                    tr("st.app_parts", fmtBytes(a.app), fmtBytes((a.data - a.cache).coerceAtLeast(0)), fmtBytes(a.cache)),
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
private fun Modifier.combinedClickableCompat(onClick: () -> Unit) = this.combinedClickable(onClick = onClick)

@Composable
private fun ConfirmDelete(paths: List<String>, bytes: Long, onDone: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text(tr("st.confirm_title")) },
        text = {
            Column {
                Text(tr("st.confirm_text", paths.size, fmtBytes(bytes)))
                paths.take(5).forEach { Text("• " + it.removePrefix(StorageModel.root), style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                if (paths.size > 5) Text("…", style = MaterialTheme.typography.labelSmall)
            }
        },
        confirmButton = { TextButton(onClick = { StorageModel.delete(paths); onDone() }) { Text(tr("st.delete")) } },
        dismissButton = { TextButton(onClick = onDone) { Text(tr("st.cancel")) } },
    )
}

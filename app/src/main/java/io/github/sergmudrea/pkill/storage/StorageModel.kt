package io.github.sergmudrea.pkill.storage

import android.app.usage.StorageStatsManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Process
import android.os.StatFs
import android.os.storage.StorageManager
import android.provider.Settings
import io.github.sergmudrea.pkill.ActionLog
import io.github.sergmudrea.pkill.auto.AutoTap
import io.github.sergmudrea.pkill.proc.Names
import io.github.sergmudrea.pkill.shell.ShellManager
import io.github.sergmudrea.pkill.tr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

data class AppSize(val pkg: String, val label: String, val app: Long, val data: Long, val cache: Long) {
    val total: Long get() = app + data
}

data class Leftover(val path: String, val pkg: String, val size: Long)

data class StorageUi(
    val total: Long = 0,
    val free: Long = 0,
    val report: StorageReport? = null,
    /** Bumped after deletions so the screen redraws the tree (the tree itself is mutable). */
    val version: Int = 0,
    val scanning: Boolean = false,
    val scanned: Int = 0,
    val scanDir: String = "",
    val dups: List<DupGroup>? = null,
    val dupProgress: Pair<Int, Int>? = null,
    val apps: List<AppSize>? = null,
    val leftovers: List<Leftover>? = null,
    val busy: String? = null,
    val message: String? = null,
)

/** "Storage" section: what fills the phone, big files, duplicates, leftovers of removed apps, caches. */
object StorageModel {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _ui = MutableStateFlow(StorageUi())
    val ui: StateFlow<StorageUi> = _ui.asStateFlow()
    private var job: Job? = null
    @Volatile private var cancel = false
    val root: String get() = Environment.getExternalStorageDirectory().absolutePath

    fun hasAccess(ctx: Context): Boolean =
        if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
        else ctx.checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) == android.content.pm.PackageManager.PERMISSION_GRANTED

    fun accessIntent(ctx: Context): Intent =
        if (Build.VERSION.SDK_INT >= 30) Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${ctx.packageName}"))
        else Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}"))

    fun refreshSpace() {
        runCatching {
            val st = StatFs(Environment.getDataDirectory().absolutePath)
            _ui.update { it.copy(total = st.totalBytes, free = st.availableBytes) }
        }
    }

    fun clearMessage() = _ui.update { it.copy(message = null) }

    fun scan(ctx: Context) {
        if (_ui.value.scanning) return
        refreshSpace()
        cancel = false
        _ui.update { it.copy(scanning = true, scanned = 0, dups = null, scanDir = "") }
        job = scope.launch {
            val r = runCatching {
                StorageScan.scan(root, { cancel }) { n, d -> _ui.update { it.copy(scanned = n, scanDir = d.removePrefix(root)) } }
            }.onFailure { ActionLog.error("STORAGE", "scan", it) }.getOrNull()
            _ui.update { it.copy(scanning = false, report = r ?: it.report, version = it.version + 1) }
            ActionLog.add("STORAGE", tr("st.log_scan", r?.root?.files ?: 0, io.github.sergmudrea.pkill.proc.fmtBytes(r?.root?.size ?: 0)))
            loadApps(ctx)
        }
    }

    fun stop() {
        cancel = true
    }

    fun findDuplicates() {
        val rep = _ui.value.report ?: return
        cancel = false
        _ui.update { it.copy(dupProgress = 0 to 1) }
        scope.launch {
            val d = StorageScan.duplicates(rep.all, cancelled = { cancel }) { a, b -> _ui.update { it.copy(dupProgress = a to b) } }
            _ui.update { it.copy(dups = d, dupProgress = null) }
        }
    }

    /** Deletes files or folders inside shared storage. The caller has already asked the user. */
    fun delete(paths: List<String>) = scope.launch {
        val rep = _ui.value.report
        var ok = 0; var freed = 0L; var bad = 0
        for (p in paths) {
            if (!StorageScan.deletable(p, root)) { bad++; continue }
            val size = File(p).let { f -> if (f.isDirectory) f.walkBottomUp().filter { it.isFile }.sumOf { it.length() } else f.length() }
            if (StorageScan.delete(p)) {
                ok++; freed += size
                rep?.let { StorageScan.removeFromTree(it.root, p) }
            } else bad++
        }
        ActionLog.add("STORAGE", tr("st.log_del", ok, bad, io.github.sergmudrea.pkill.proc.fmtBytes(freed)))
        val gone = paths.toSet()
        _ui.update { s ->
            s.copy(
                version = s.version + 1,
                report = rep?.copy(big = rep.big.filter { it.path !in gone }, all = rep.all.filter { it.path !in gone }),
                dups = s.dups?.map { g -> g.copy(files = g.files.filter { it.path !in gone }) }?.filter { it.files.size > 1 },
                message = tr("st.deleted", ok, io.github.sergmudrea.pkill.proc.fmtBytes(freed)) + if (bad > 0) tr("st.del_bad", bad) else "",
            )
        }
        refreshSpace()
    }

    // ---- apps by size (needs Usage access, which the app asks for anyway)
    fun loadApps(ctx: Context) = scope.launch {
        if (Build.VERSION.SDK_INT < 26) return@launch
        val ssm = ctx.getSystemService(StorageStatsManager::class.java) ?: return@launch
        val pm = ctx.packageManager
        val list = runCatching { pm.getInstalledApplications(0) }.getOrDefault(emptyList()).mapNotNull { ai ->
            runCatching {
                val s = ssm.queryStatsForPackage(StorageManager.UUID_DEFAULT, ai.packageName, Process.myUserHandle())
                AppSize(ai.packageName, pm.getApplicationLabel(ai).toString(), s.appBytes, s.dataBytes, s.cacheBytes)
            }.getOrNull()
        }.sortedByDescending { it.total }
        _ui.update { it.copy(apps = list) }
    }

    /**
     * Clears app caches. With adb: Android's own "trim caches" for every app at once.
     * Without adb: the auto-tap service presses "Clear cache" in each app's Storage screen.
     */
    fun clearCaches(ctx: Context, pkgs: List<String>) = scope.launch {
        _ui.update { it.copy(busy = tr("st.cache_busy")) }
        val before = _ui.value.apps?.sumOf { it.cache } ?: 0
        val msg = if (ShellManager.backend.value != null) {
            val r = ShellManager.exec("pm trim-caches 999G", 120_000)
            if (r.ok) null else tr("st.cache_fail", r.err.take(120))
        } else {
            val r = AutoTap.run(ctx, AutoTap.Job.CACHE, pkgs)
            if (r == null) tr("auto.need") else tr("auto.result", r.done, r.skipped, r.failed)
        }
        loadApps(ctx).join()
        val after = _ui.value.apps?.sumOf { it.cache } ?: 0
        _ui.update {
            it.copy(busy = null, message = msg ?: tr("st.cache_done", io.github.sergmudrea.pkill.proc.fmtBytes((before - after).coerceAtLeast(0))))
        }
        refreshSpace()
    }

    // ---- leftovers: folders of apps that are no longer installed
    private val LEFT_DIRS = listOf("Android/data", "Android/media", "Android/obb")

    fun findLeftovers(ctx: Context) = scope.launch {
        _ui.update { it.copy(busy = tr("st.left_busy")) }
        val installed = runCatching {
            ctx.packageManager.getInstalledPackages(android.content.pm.PackageManager.MATCH_UNINSTALLED_PACKAGES).map { it.packageName }.toSet()
        }.getOrDefault(emptySet())
        val found = ArrayList<Leftover>()
        if (ShellManager.backend.value != null) {
            // Android/data and Android/obb are closed to apps on Android 11+, adb can still read them.
            val dirs = LEFT_DIRS.joinToString(" ") { "$root/$it/*" }
            val r = ShellManager.exec("du -sk $dirs 2>/dev/null", 120_000)
            r.out.lineSequence().forEach { line ->
                val parts = line.split('\t', limit = 2)
                val kb = parts.getOrNull(0)?.trim()?.toLongOrNull() ?: return@forEach
                val path = parts.getOrNull(1)?.trim() ?: return@forEach
                val pkg = path.substringAfterLast('/')
                if (looksLikePkg(pkg) && pkg !in installed) found += Leftover(path, pkg, kb * 1024)
            }
        } else {
            LEFT_DIRS.forEach { d ->
                File(root, d).listFiles()?.forEach { f ->
                    if (f.isDirectory && looksLikePkg(f.name) && f.name !in installed) {
                        found += Leftover(f.absolutePath, f.name, f.walkBottomUp().filter { it.isFile }.sumOf { it.length() })
                    }
                }
            }
        }
        _ui.update { it.copy(busy = null, leftovers = found.sortedByDescending { it.size }) }
    }

    private fun looksLikePkg(s: String) = s.contains('.') && Names.safe(s) && !s.startsWith(".")

    fun deleteLeftovers(ctx: Context, items: List<Leftover>) = scope.launch {
        _ui.update { it.copy(busy = tr("st.left_del_busy")) }
        val safe = items.filter { l ->
            looksLikePkg(l.pkg) && LEFT_DIRS.any { l.path == "$root/$it/${l.pkg}" }
        }
        var ok = 0
        if (ShellManager.backend.value != null) {
            val script = safe.joinToString("\n") { "rm -rf '${it.path}' && echo OK" }
            ok = ShellManager.exec(script, 120_000).out.lines().count { it.trim() == "OK" }
        } else {
            safe.forEach { if (File(it.path).deleteRecursively()) ok++ }
        }
        val freed = if (ok == safe.size) safe.sumOf { it.size } else 0L
        ActionLog.add("STORAGE", tr("st.log_left", ok, io.github.sergmudrea.pkill.proc.fmtBytes(freed)))
        findLeftovers(ctx).join()
        _ui.update { it.copy(message = tr("st.deleted", ok, io.github.sergmudrea.pkill.proc.fmtBytes(freed))) }
        refreshSpace()
    }
}

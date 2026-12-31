package io.github.sergmudrea.pkill.auto

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import io.github.sergmudrea.pkill.ActionLog
import io.github.sergmudrea.pkill.proc.Names
import io.github.sergmudrea.pkill.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The SD Maid / Greenify trick, without root, adb or network: an accessibility service that opens
 * "App info" for each app and presses the same buttons a person would ("Force stop" → "OK", or
 * "Storage" → "Clear cache"). It reads the screen only while a job the user started is running,
 * and it presses only buttons whose text exactly matches the system's own labels.
 */
object AutoTap {
    enum class Job { STOP, CACHE }
    data class Result(val done: Int, val skipped: Int, val failed: Int, val cancelled: Boolean)

    @Volatile internal var service: AutoTapService? = null
    private val lock = Mutex()
    private val _progress = MutableStateFlow<Pair<Int, Int>?>(null)
    /** (current, total) while a job runs. */
    val progress: StateFlow<Pair<Int, Int>?> = _progress.asStateFlow()
    @Volatile internal var cancel = false

    fun component(ctx: Context) = ComponentName(ctx, AutoTapService::class.java)
    val active: Boolean get() = service != null

    /** The service exists only in the "full" edition (Play Protect blocks sideloading apps that have one). */
    val available: Boolean get() = io.github.sergmudrea.pkill.BuildConfig.FLAVOR == "full"

    /** True when the app can switch the service on by itself (WRITE_SECURE_SETTINGS was granted once over adb). */
    fun canSelfEnable(ctx: Context) = available &&
        ctx.checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    /** Adds our service to the enabled list, keeping every other one the user has. */
    fun selfEnable(ctx: Context): Boolean = runCatching {
        val cr = ctx.contentResolver
        val me = component(ctx).flattenToString()
        val cur = Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        val list = cur.split(':').filter { it.isNotBlank() }
        if (me !in list) Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, (list + me).joinToString(":"))
        Settings.Secure.putInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
        true
    }.getOrDefault(false)

    /** Ready to work: already on, or switched on now (waits up to 3 s for the system to start it). */
    suspend fun ensure(ctx: Context): Boolean {
        if (active) return true
        if (!available) return false
        if (!canSelfEnable(ctx) || !selfEnable(ctx)) return false
        repeat(30) {
            if (active) return true
            delay(100)
        }
        return active
    }

    /**
     * Runs [job] for [pkgs] one after another. Returns null when the service is off and cannot be
     * switched on (the user has to enable it in Accessibility settings once).
     */
    suspend fun run(ctx: Context, job: Job, pkgs: List<String>): Result? {
        if (!ensure(ctx)) return null
        val list = pkgs.filter { Names.safe(it) && it != ctx.packageName }.distinct()
        return lock.withLock {
            cancel = false
            ActionLog.add("AUTO", tr("auto.log_start", job.name, list.size))
            var done = 0; var skipped = 0; var failed = 0
            val s = service ?: return@withLock null
            withContext(Dispatchers.Main) { s.showOverlay() }
            try {
                for ((i, p) in list.withIndex()) {
                    if (cancel) break
                    _progress.value = i + 1 to list.size
                    withContext(Dispatchers.Main) { s.updateOverlay(i + 1, list.size) }
                    val label = runCatching {
                        ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(p, 0)).toString()
                    }.getOrNull()
                    if (label == null) { skipped++; continue }
                    val r = withContext(Dispatchers.Main) {
                        if (job == Job.STOP) s.forceStop(p, label) else s.clearCache(p, label)
                    }
                    when (r) {
                        Step.DONE -> done++
                        Step.SKIPPED -> skipped++
                        Step.FAILED -> { failed++; ActionLog.add("AUTO", tr("auto.log_fail", p)) }
                    }
                }
            } finally {
                withContext(Dispatchers.Main) {
                    s.hideOverlay()
                    s.backToApp()
                }
                _progress.value = null
            }
            Result(done, skipped, failed, cancel).also {
                ActionLog.add("AUTO", tr("auto.log_end", it.done, it.skipped, it.failed))
            }
        }
    }

    internal enum class Step { DONE, SKIPPED, FAILED }

    // ---- labels: the Settings app's own strings first (right for any language and ROM), then fallbacks
    internal fun settingsStrings(ctx: Context, names: List<String>): List<String> {
        val res = runCatching { ctx.packageManager.getResourcesForApplication("com.android.settings") }.getOrNull()
            ?: return emptyList()
        return names.mapNotNull { n ->
            val id = res.getIdentifier(n, "string", "com.android.settings")
            if (id == 0) null else runCatching { res.getString(id) }.getOrNull()
        }
    }

    internal val FORCE_STOP_FALLBACK = listOf(
        "Force stop", "Force Stop", "Остановить", "Принудительно остановить", "Принуд. остановка",
        "Forțează oprirea", "Oprire forțată", "Stopp erzwingen", "Beenden erzwingen", "Forcer l'arrêt",
    )
    internal val OK_FALLBACK = listOf("OK", "ОК", "Ok", "Остановить", "Force stop", "Forțează oprirea")
    internal val STORAGE_FALLBACK = listOf(
        "Storage", "Storage & cache", "Storage and cache", "Память", "Хранилище", "Хранилище и кеш",
        "Хранилище и кэш", "Stocare", "Stocare și memorie cache", "Speicher", "Speicher und Cache",
    )
    internal val CLEAR_CACHE_FALLBACK = listOf(
        "Clear cache", "Очистить кэш", "Очистить кеш", "Golește memoria cache", "Ștergeți memoria cache",
        "Cache leeren", "Vider le cache",
    )

    fun norm(s: CharSequence?): String =
        s?.toString()?.replace('\u00A0', ' ')?.replace("…", "")?.trim()?.lowercase().orEmpty()
}

class AutoTapService : AccessibilityService() {
    private var overlay: Button? = null
    private val forceStop by lazy {
        (AutoTap.settingsStrings(this, listOf("force_stop", "force_stop_button")) + AutoTap.FORCE_STOP_FALLBACK).map(AutoTap::norm).toSet()
    }
    private val okLabels by lazy {
        (AutoTap.settingsStrings(this, listOf("dlg_ok", "okay", "force_stop")) + AutoTap.OK_FALLBACK + listOf(getString(android.R.string.ok)))
            .map(AutoTap::norm).toSet()
    }
    private val storage by lazy {
        (AutoTap.settingsStrings(this, listOf("storage_settings_for_app", "storage_label", "storage_settings", "storage_use")) + AutoTap.STORAGE_FALLBACK)
            .map(AutoTap::norm).toSet()
    }
    private val clearCache by lazy {
        (AutoTap.settingsStrings(this, listOf("clear_cache_btn_text")) + AutoTap.CLEAR_CACHE_FALLBACK).map(AutoTap::norm).toSet()
    }

    override fun onServiceConnected() {
        AutoTap.service = this
    }

    override fun onDestroy() {
        if (AutoTap.service === this) AutoTap.service = null
        hideOverlay()
        super.onDestroy()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        if (AutoTap.service === this) AutoTap.service = null
        return super.onUnbind(intent)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit // we poll the screen only during a job
    override fun onInterrupt() = Unit

    // ---- screen reading
    private fun roots(): List<AccessibilityNodeInfo> {
        val list = ArrayList<AccessibilityNodeInfo>()
        runCatching { windows.mapNotNullTo(list) { it.root } }
        if (list.isEmpty()) rootInActiveWindow?.let { list += it }
        return list.filter { it.packageName?.toString() != packageName }
    }

    private fun find(pred: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        for (r in roots()) {
            val stack = ArrayDeque<AccessibilityNodeInfo>()
            stack.add(r)
            while (stack.isNotEmpty()) {
                val n = stack.removeLast()
                if (pred(n)) return n
                for (i in 0 until n.childCount) n.getChild(i)?.let { stack.add(it) }
            }
        }
        return null
    }

    private fun textIs(n: AccessibilityNodeInfo, set: Set<String>) =
        AutoTap.norm(n.text).let { it.isNotEmpty() && it in set } ||
            (n.text.isNullOrEmpty() && AutoTap.norm(n.contentDescription).let { it.isNotEmpty() && it in set })

    private suspend fun waitFor(ms: Long, pred: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            if (AutoTap.cancel) return null
            find(pred)?.let { return it }
            delay(150)
        }
        return null
    }

    private fun clickable(n: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var c: AccessibilityNodeInfo? = n
        var depth = 0
        while (c != null && depth < 6) {
            if (c.isClickable) return c
            c = c.parent
            depth++
        }
        return null
    }

    private fun enabled(n: AccessibilityNodeInfo) = n.isEnabled && (clickable(n)?.isEnabled ?: true)

    private suspend fun click(n: AccessibilityNodeInfo): Boolean {
        clickable(n)?.let { if (it.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true }
        // Some ROMs draw buttons that do not report themselves clickable: tap the middle of the text.
        val r = Rect().also { n.getBoundsInScreen(it) }
        if (r.isEmpty || Build.VERSION.SDK_INT < 24) return false
        val path = Path().apply { moveTo(r.exactCenterX(), r.exactCenterY()) }
        val g = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, 60)).build()
        val ok = dispatchGesture(g, null, null)
        delay(120)
        return ok
    }

    private fun openInfo(pkg: String) {
        startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg")).addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK or
                    Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS,
            ),
        )
    }

    /** App info must show this app's name, so we never press buttons on another app's screen. */
    private suspend fun onInfoOf(label: String): Boolean {
        val want = AutoTap.norm(label)
        return waitFor(5000) { AutoTap.norm(it.text) == want } != null
    }

    internal suspend fun forceStop(pkg: String, label: String): AutoTap.Step {
        openInfo(pkg)
        if (!onInfoOf(label)) return AutoTap.Step.FAILED
        val btn = waitFor(3000) { textIs(it, forceStop) } ?: return AutoTap.Step.FAILED
        if (!enabled(btn)) return AutoTap.Step.SKIPPED // already stopped: the button is greyed out
        if (!click(btn)) return AutoTap.Step.FAILED
        // Confirmation dialog: its positive button has the standard id on most ROMs.
        // Otherwise: an OK-like label in another window than the button we pressed (the dialog).
        val btnWindow = btn.windowId
        val ok = waitFor(3000) { n ->
            (n.viewIdResourceName == "android:id/button1" && n.isEnabled) ||
                (textIs(n, okLabels) && n.isEnabled && n.windowId != btnWindow)
        }
        if (ok != null) click(ok)
        delay(350)
        return AutoTap.Step.DONE
    }

    internal suspend fun clearCache(pkg: String, label: String): AutoTap.Step {
        openInfo(pkg)
        if (!onInfoOf(label)) return AutoTap.Step.FAILED
        var entry = waitFor(1500) { textIs(it, storage) }
        if (entry == null) {
            // The entry may be lower on the screen.
            repeat(3) {
                if (entry != null) return@repeat
                find { it.isScrollable }?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
                entry = waitFor(800) { textIs(it, storage) }
            }
        }
        val e = entry ?: return AutoTap.Step.FAILED
        if (!click(e)) return AutoTap.Step.FAILED
        val btn = waitFor(4000) { textIs(it, clearCache) } ?: return AutoTap.Step.FAILED
        if (!enabled(btn)) return AutoTap.Step.SKIPPED // nothing cached
        if (!click(btn)) return AutoTap.Step.FAILED
        delay(500)
        return AutoTap.Step.DONE
    }

    internal fun backToApp() {
        packageManager.getLaunchIntentForPackage(packageName)?.let {
            startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
        }
    }

    // ---- a small "Stop" button over everything while a job runs
    internal fun showOverlay() {
        if (overlay != null) return
        val b = Button(this).apply {
            text = tr("auto.stop", 0, 0)
            setOnClickListener { AutoTap.cancel = true; text = tr("auto.stopping") }
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = 120 }
        runCatching { getSystemService(WindowManager::class.java).addView(b, lp); overlay = b }
    }

    internal fun updateOverlay(i: Int, n: Int) {
        overlay?.takeIf { !AutoTap.cancel }?.text = tr("auto.stop", i, n)
    }

    internal fun hideOverlay() {
        overlay?.let { runCatching { getSystemService(WindowManager::class.java).removeView(it) } }
        overlay = null
    }
}

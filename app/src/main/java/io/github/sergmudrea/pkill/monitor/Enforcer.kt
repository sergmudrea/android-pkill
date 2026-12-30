package io.github.sergmudrea.pkill.monitor

import io.github.sergmudrea.pkill.tr
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import io.github.sergmudrea.pkill.proc.Names
import io.github.sergmudrea.pkill.shell.BackendType
import io.github.sergmudrea.pkill.shell.ShellManager
import io.github.sergmudrea.pkill.shell.ShellResult
import java.util.concurrent.ConcurrentHashMap

enum class Sig(val arg: String, val ru: String) {
    KILL("9", "SIGKILL"),
    TERM("15", "SIGTERM"),
    STOP("STOP", tr("enforcer.001")),
    CONT("CONT", tr("enforcer.002")),
}

/** All privileged actions. Every name that goes into a command is validated first. */
object Enforcer {
    private fun bad(what: String) = ShellResult(-1, "", tr("enforcer.003", what))

    suspend fun signal(pid: Int, sig: Sig): ShellResult =
        if (pid <= 1) bad("pid $pid") else ShellManager.exec("kill -${sig.arg} $pid")

    suspend fun forceStop(pkg: String): ShellResult =
        if (!Names.safe(pkg)) bad(pkg) else ShellManager.exec("am force-stop $pkg")

    /** Kill one started process; for apps also force-stop the package so its alarms/jobs die too. */
    suspend fun deny(pid: Int, process: String): ShellResult {
        val pkg = process.substringBefore(':')
        var last = ShellResult(0, "", "")
        if (ShellManager.type == BackendType.ROOT) last = signal(pid, Sig.KILL)
        if (pkg.contains('.')) last = forceStop(pkg)
        return last
    }

    @Volatile private var appCtx: Context? = null
    fun init(ctx: Context) {
        appCtx = ctx.applicationContext
    }

    /** Receivers through which the package starts itself (boot, package replaced, connectivity...). */
    fun autostartReceivers(pkg: String): List<String> {
        val pm = appCtx?.packageManager ?: return emptyList()
        val actions = listOf(
            Intent.ACTION_BOOT_COMPLETED, "android.intent.action.LOCKED_BOOT_COMPLETED",
            "android.intent.action.QUICKBOOT_POWERON", Intent.ACTION_MY_PACKAGE_REPLACED,
            "android.net.conn.CONNECTIVITY_CHANGE", Intent.ACTION_USER_PRESENT,
        )
        val flags = PackageManager.GET_DISABLED_COMPONENTS
        return actions.flatMap { a ->
            runCatching { pm.queryBroadcastReceivers(Intent(a).setPackage(pkg), flags) }.getOrDefault(emptyList())
                .map { it.activityInfo.packageName + "/" + it.activityInfo.name }
        }.distinct().filter { it.startsWith("$pkg/") }
    }

    /**
     * Stops an app from running in the background and starting itself — the same mechanisms Android
     * and Samsung's "deep sleeping apps" use:
     *  - appops RUN_ANY_IN_BACKGROUND / RUN_IN_BACKGROUND = ignore (no background services/jobs/alarms);
     *  - standby bucket "restricted" (Android 11+; "rare" before);
     *  - with root also disables its autostart receivers (boot, connectivity, ...).
     * All reversible with on = false.
     */
    suspend fun harden(pkg: String, on: Boolean): ShellResult {
        if (!Names.safe(pkg) || !pkg.contains('.')) return bad(pkg)
        val mode = if (on) "ignore" else "allow"
        val bucket = if (on) (if (Build.VERSION.SDK_INT >= 30) "restricted" else "rare") else "active"
        val sb = StringBuilder()
        sb.append("cmd appops set $pkg RUN_ANY_IN_BACKGROUND $mode\n")
        sb.append("cmd appops set $pkg RUN_IN_BACKGROUND $mode\n")
        sb.append("am set-standby-bucket $pkg $bucket 2>/dev/null\n")
        if (ShellManager.type == BackendType.ROOT) {
            for (c in autostartReceivers(pkg)) {
                // component names may contain '$' (inner classes): quote them for the shell
                if (c.any { it == '\'' || it == ';' || it == ' ' || it == '`' }) continue
                sb.append("pm ${if (on) "disable" else "enable"} '$c' >/dev/null 2>&1\n")
            }
        }
        return ShellManager.exec(sb.toString())
    }

    /**
     * Mirror DENY rules to /data/adb/pkill/deny.list for the boot-time Magisk/KernelSU module,
     * which kills listed processes from the earliest boot stage. Root only.
     */
    suspend fun syncBootDenyList(keys: Collection<String>): ShellResult {
        if (ShellManager.type != BackendType.ROOT) return ShellResult(-1, "", tr("enforcer.004"))
        val safe = keys.filter { Names.safe(it) }.sorted()
        return ShellManager.exec(
            "mkdir -p /data/adb/pkill && cat > /data/adb/pkill/deny.list <<'PKILL_EOF'\n" +
                safe.joinToString("\n") + "\nPKILL_EOF\nchmod 600 /data/adb/pkill/deny.list",
        )
    }

    /**
     * "Freeze" (Hail's suspend mode): the app cannot run, its icon turns grey, its notifications hide;
     * nothing is deleted and one tap brings it back. Works with adb, root or device owner.
     */
    suspend fun freeze(ctx: android.content.Context, pkg: String, on: Boolean): ShellResult {
        if (!Names.safe(pkg)) return bad(pkg)
        if (ShellManager.backend.value == null && io.github.sergmudrea.pkill.admin.DeviceOwner.isOwner(ctx)) {
            val ok = io.github.sergmudrea.pkill.admin.DeviceOwner.suspend(ctx, pkg, on)
            return ShellResult(if (ok) 0 else 1, "", "")
        }
        return ShellManager.exec(
            if (on) "am force-stop $pkg; pm suspend --user 0 $pkg 2>&1 || cmd package suspend $pkg"
            else "pm unsuspend --user 0 $pkg 2>&1 || cmd package unsuspend $pkg",
        )
    }

    suspend fun setAppEnabled(pkg: String, enabled: Boolean): ShellResult {
        if (!Names.safe(pkg)) return bad(pkg)
        return ShellManager.exec(if (enabled) "pm enable $pkg" else "pm disable-user --user 0 $pkg")
    }
}

/** Packages that are never touched by the default policy, ASK or DENY. */
object Protected {
    private val BASE = setOf(
        "android", "com.android.systemui", "com.android.phone", "com.android.shell",
        "system", "system_server", "com.android.settings", "com.android.providers.settings",
        "moe.shizuku.privileged.api", "com.topjohnwu.magisk", "io.github.huskydg.magisk",
        "me.weishu.kernelsu", "com.rifsxd.ksunext", "me.bmax.apatch",
    )

    fun compute(ctx: Context): Set<String> {
        val s = HashSet(BASE)
        s += ctx.packageName
        runCatching {
            val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            ctx.packageManager.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY)
                ?.activityInfo?.packageName?.let { s += it }
        }
        runCatching {
            Settings.Secure.getString(ctx.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
                ?.substringBefore('/')?.let { s += it }
        }
        return s
    }
}

/** "Allow once" without root: let the next start of a package through for a few minutes. */
object TempAllow {
    // Typed as Map: ConcurrentHashMap.keySet() returns KeySetView (API 24+) when called directly.
    private val until: MutableMap<String, Long> = ConcurrentHashMap()

    fun add(key: String, ms: Long = 5 * 60_000) {
        until[key] = System.currentTimeMillis() + ms
    }

    fun active(): Set<String> {
        val now = System.currentTimeMillis()
        val it = until.entries.iterator()
        while (it.hasNext()) if (it.next().value < now) it.remove()
        return until.keys.toSet()
    }
}

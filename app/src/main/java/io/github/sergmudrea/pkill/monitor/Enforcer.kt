package io.github.sergmudrea.pkill.monitor

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import io.github.sergmudrea.pkill.proc.Names
import io.github.sergmudrea.pkill.shell.BackendType
import io.github.sergmudrea.pkill.shell.ShellManager
import io.github.sergmudrea.pkill.shell.ShellResult
import java.util.concurrent.ConcurrentHashMap

enum class Sig(val arg: String, val ru: String) {
    KILL("9", "SIGKILL"),
    TERM("15", "SIGTERM"),
    STOP("STOP", "SIGSTOP (заморозить)"),
    CONT("CONT", "SIGCONT (разморозить)"),
}

/** All privileged actions. Every name that goes into a command is validated first. */
object Enforcer {
    private fun bad(what: String) = ShellResult(-1, "", "недопустимое имя: $what")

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

    /** Deny/allow background execution via appops. Works with root and Shizuku. */
    suspend fun harden(pkg: String, on: Boolean): ShellResult {
        if (!Names.safe(pkg) || !pkg.contains('.')) return bad(pkg)
        val mode = if (on) "ignore" else "allow"
        return ShellManager.exec(
            "cmd appops set $pkg RUN_ANY_IN_BACKGROUND $mode\ncmd appops set $pkg RUN_IN_BACKGROUND $mode",
        )
    }

    /**
     * Mirror DENY rules to /data/adb/pkill/deny.list for the boot-time Magisk/KernelSU module,
     * which kills listed processes from the earliest boot stage. Root only.
     */
    suspend fun syncBootDenyList(keys: Collection<String>): ShellResult {
        if (ShellManager.type != BackendType.ROOT) return ShellResult(-1, "", "нужен root")
        val safe = keys.filter { Names.safe(it) }.sorted()
        return ShellManager.exec(
            "mkdir -p /data/adb/pkill && cat > /data/adb/pkill/deny.list <<'PKILL_EOF'\n" +
                safe.joinToString("\n") + "\nPKILL_EOF\nchmod 600 /data/adb/pkill/deny.list",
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

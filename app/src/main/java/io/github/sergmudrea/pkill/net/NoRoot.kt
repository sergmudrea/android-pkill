package io.github.sergmudrea.pkill.net

import io.github.sergmudrea.pkill.tr
import android.app.AppOpsManager
import android.app.usage.NetworkStats
import android.app.usage.NetworkStatsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.os.Process
import io.github.sergmudrea.pkill.proc.StartEvent

data class AppUsage(
    val pkg: String,
    val label: String,
    val uid: Int,
    val lastUsed: Long,
    val foregroundMs: Long,
    val rxBytes: Long,
    val txBytes: Long,
)

/**
 * Everything that works with no root and no Shizuku, through "Usage access" (PACKAGE_USAGE_STATS,
 * granted by the user in system settings): which apps ran and when, foreground time,
 * per-app traffic, and a stream of app events (opened, foreground service started, screen on/off).
 */
object NoRoot {

    fun hasUsageAccess(ctx: Context): Boolean = runCatching {
        val ops = ctx.getSystemService(AppOpsManager::class.java)
        @Suppress("DEPRECATION")
        val mode = ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
        if (mode == AppOpsManager.MODE_DEFAULT) {
            ctx.checkCallingOrSelfPermission(android.Manifest.permission.PACKAGE_USAGE_STATS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            mode == AppOpsManager.MODE_ALLOWED
        }
    }.getOrDefault(false)

    /** Per-uid traffic since [since] (Wi-Fi + mobile). */
    fun traffic(ctx: Context, since: Long, until: Long = System.currentTimeMillis()): Map<Int, LongArray> {
        val nsm = ctx.getSystemService(NetworkStatsManager::class.java) ?: return emptyMap()
        val acc = HashMap<Int, LongArray>()
        @Suppress("DEPRECATION")
        val types = listOf(ConnectivityManager.TYPE_WIFI, ConnectivityManager.TYPE_MOBILE)
        for (type in types) {
            runCatching {
                val st = nsm.querySummary(type, null, since, until)
                val b = NetworkStats.Bucket()
                while (st.hasNextBucket()) {
                    st.getNextBucket(b)
                    val a = acc.getOrPut(b.uid) { LongArray(2) }
                    a[0] += b.rxBytes
                    a[1] += b.txBytes
                }
                st.close()
            }
        }
        return acc
    }

    fun apps(ctx: Context, since: Long): List<AppUsage> {
        val pm = ctx.packageManager
        val now = System.currentTimeMillis()
        val usm = ctx.getSystemService(UsageStatsManager::class.java)
        val usage = runCatching { usm.queryAndAggregateUsageStats(since, now) }.getOrNull().orEmpty()
        val traffic = traffic(ctx, since, now)

        val out = HashMap<String, AppUsage>()
        fun label(pkg: String) = runCatching { pm.getApplicationInfo(pkg, 0).loadLabel(pm).toString() }.getOrDefault(pkg)
        fun uidOf(pkg: String) = runCatching { pm.getApplicationInfo(pkg, 0).uid }.getOrDefault(-1)

        for ((pkg, u) in usage) {
            if (u.lastTimeUsed < since && u.totalTimeInForeground == 0L) continue
            out[pkg] = AppUsage(pkg, label(pkg), uidOf(pkg), u.lastTimeUsed, u.totalTimeInForeground, 0, 0)
        }
        for ((uid, t) in traffic) {
            if (t[0] + t[1] == 0L) continue
            val pkgs = runCatching { pm.getPackagesForUid(uid)?.toList() }.getOrNull().orEmpty()
            val key = when {
                uid == -5 -> tr("noroot2.001")
                uid == -4 -> tr("noroot2.002")
                uid == 1000 -> "android (system)"
                pkgs.size == 1 -> pkgs[0]
                pkgs.isEmpty() -> "uid $uid"
                else -> pkgs.sorted().first() + " +${pkgs.size - 1}"
            }
            val prev = out[key]
            out[key] = AppUsage(
                pkg = key,
                label = prev?.label ?: if (pkgs.size == 1) label(pkgs[0]) else key,
                uid = uid,
                lastUsed = prev?.lastUsed ?: 0,
                foregroundMs = prev?.foregroundMs ?: 0,
                rxBytes = t[0],
                txBytes = t[1],
            )
        }
        return out.values.sortedWith(
            compareByDescending<AppUsage> { it.rxBytes + it.txBytes }.thenByDescending { it.lastUsed },
        )
    }

    /** App events between [from] and [to] mapped to journal entries. */
    fun events(ctx: Context, from: Long, to: Long): List<StartEvent> {
        val usm = ctx.getSystemService(UsageStatsManager::class.java) ?: return emptyList()
        val ev = runCatching { usm.queryEvents(from, to) }.getOrNull() ?: return emptyList()
        val out = ArrayList<StartEvent>()
        val e = UsageEvents.Event()
        while (ev.hasNextEvent()) {
            ev.getNextEvent(e)
            val tag = when (e.eventType) {
                1 -> "u_open"            // ACTIVITY_RESUMED / MOVE_TO_FOREGROUND
                19 -> "u_fgs_start"      // FOREGROUND_SERVICE_START (API 29)
                20 -> "u_fgs_stop"       // FOREGROUND_SERVICE_STOP
                15 -> "u_screen_on"      // SCREEN_INTERACTIVE
                16 -> "u_screen_off"     // SCREEN_NON_INTERACTIVE
                17 -> "u_lock"           // KEYGUARD_SHOWN
                18 -> "u_unlock"         // KEYGUARD_HIDDEN
                26 -> "u_shutdown"       // DEVICE_SHUTDOWN
                27 -> "u_boot"           // DEVICE_STARTUP
                else -> null
            } ?: continue
            out += StartEvent(e.timeStamp, 0, -1, -1, e.packageName ?: "android", tag, e.className ?: "", tag)
        }
        return out
    }
}

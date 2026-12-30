package io.github.sergmudrea.pkill.admin

import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.app.admin.DnsEvent
import android.app.admin.ConnectEvent
import android.app.admin.SecurityLog
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import io.github.sergmudrea.pkill.Graph
import io.github.sergmudrea.pkill.net.DnsEntry
import io.github.sergmudrea.pkill.net.DnsLog
import io.github.sergmudrea.pkill.proc.StartEvent
import io.github.sergmudrea.pkill.rules.LoggedEvent
import io.github.sergmudrea.pkill.shell.ShellManager
import io.github.sergmudrea.pkill.shell.ShellResult

/**
 * Optional "Device Owner" mode (what corporate MDM apps use). Gives system-level journals without root:
 *  - security log: every app process start (name, uid, pid, APK hash), adb shell commands, unlocks;
 *  - network log: every DNS lookup and every connect() of every app, with the package name;
 *  - suspending an app completely (it cannot start until un-suspended).
 * Set up once over adb (`dpm set-device-owner`), which Android only allows while no accounts exist.
 */
class PkillAdmin : DeviceAdminReceiver() {

    override fun onSecurityLogsAvailable(context: Context, intent: Intent) {
        Graph.init(context)
        DeviceOwner.pullSecurityLogs(context)
    }

    override fun onNetworkLogsAvailable(context: Context, intent: Intent, batchToken: Long, networkLogsCount: Int) {
        Graph.init(context)
        DeviceOwner.pullNetworkLogs(context, batchToken)
    }
}

object DeviceOwner {
    private const val TAG = "pkill-owner"

    fun admin(ctx: Context) = ComponentName(ctx, PkillAdmin::class.java)
    private fun dpm(ctx: Context) = ctx.getSystemService(DevicePolicyManager::class.java)

    fun isOwner(ctx: Context): Boolean = runCatching { dpm(ctx).isDeviceOwnerApp(ctx.packageName) }.getOrDefault(false)

    /** Needs adb (built-in adb, Shizuku or root). Fails if any account exists on the phone. */
    suspend fun becomeOwner(ctx: Context): ShellResult {
        val comp = admin(ctx).flattenToShortString()
        return ShellManager.exec("dpm set-device-owner $comp 2>&1", 30_000)
    }

    fun release(ctx: Context): Boolean = runCatching {
        setLogging(ctx, false)
        @Suppress("DEPRECATION")
        dpm(ctx).clearDeviceOwnerApp(ctx.packageName)
        true
    }.getOrDefault(false)

    fun loggingOn(ctx: Context): Boolean = runCatching {
        val d = dpm(ctx)
        val a = admin(ctx)
        val sec = Build.VERSION.SDK_INT >= 24 && d.isSecurityLoggingEnabled(a)
        val net = Build.VERSION.SDK_INT >= 26 && d.isNetworkLoggingEnabled(a)
        sec || net
    }.getOrDefault(false)

    fun setLogging(ctx: Context, on: Boolean) {
        if (!isOwner(ctx)) return
        val d = dpm(ctx)
        val a = admin(ctx)
        if (Build.VERSION.SDK_INT >= 24) runCatching { d.setSecurityLoggingEnabled(a, on) }.onFailure { Log.w(TAG, "security log", it) }
        if (Build.VERSION.SDK_INT >= 26) runCatching { d.setNetworkLoggingEnabled(a, on) }.onFailure { Log.w(TAG, "network log", it) }
    }

    /** Suspended apps cannot be opened or started by anything until un-suspended. */
    fun suspend(ctx: Context, pkg: String, on: Boolean): Boolean = runCatching {
        if (Build.VERSION.SDK_INT < 24) return false
        dpm(ctx).setPackagesSuspended(admin(ctx), arrayOf(pkg), on).isEmpty()
    }.getOrDefault(false)

    fun isSuspended(ctx: Context, pkg: String): Boolean = runCatching {
        Build.VERSION.SDK_INT >= 24 && dpm(ctx).isPackageSuspended(admin(ctx), pkg)
    }.getOrDefault(false)

    fun pullSecurityLogs(ctx: Context) {
        if (Build.VERSION.SDK_INT < 24) return
        val logs = runCatching { dpm(ctx).retrieveSecurityLogs(admin(ctx)) }.getOrNull() ?: return
        for (e in logs) {
            val d = e.data
            val arr = d as? Array<*>
            val ev: StartEvent? = when (e.tag) {
                SecurityLog.TAG_APP_PROCESS_START -> arr?.let {
                    // [processName, startTimeMs, uid, pid, seinfo, apkHash]
                    StartEvent(
                        timeMs = (it.getOrNull(1) as? Long) ?: (e.timeNanos / 1_000_000),
                        user = 0,
                        pid = (it.getOrNull(3) as? Int) ?: -1,
                        uid = (it.getOrNull(2) as? Int) ?: -1,
                        process = it.getOrNull(0)?.toString() ?: "?",
                        type = "sec_proc_start",
                        component = "sha256 ${it.getOrNull(5)?.toString()?.take(16) ?: "?"}…",
                        tag = "sec_proc_start",
                    )
                }
                SecurityLog.TAG_ADB_SHELL_CMD -> StartEvent(
                    e.timeNanos / 1_000_000, 0, -1, 2000, "adb shell", "sec_adb", d?.toString() ?: "", "sec_adb",
                )
                SecurityLog.TAG_ADB_SHELL_INTERACTIVE -> StartEvent(
                    e.timeNanos / 1_000_000, 0, -1, 2000, "adb shell", "sec_adb", "интерактивная сессия", "sec_adb",
                )
                SecurityLog.TAG_KEYGUARD_DISMISSED -> StartEvent(
                    e.timeNanos / 1_000_000, 0, -1, -1, "android", "u_unlock", "экран разблокирован", "u_unlock",
                )
                SecurityLog.TAG_MEDIA_MOUNT -> StartEvent(
                    e.timeNanos / 1_000_000, 0, -1, -1, "storage", "sec_media", "подключён носитель: ${arr?.getOrNull(0)}", "sec_media",
                )
                else -> null
            }
            if (ev != null) Graph.events.add(LoggedEvent(ev, null, "наблюдение", "журнал безопасности Android"))
        }
    }

    fun pullNetworkLogs(ctx: Context, token: Long) {
        if (Build.VERSION.SDK_INT < 26) return
        val logs = runCatching { dpm(ctx).retrieveNetworkLogs(admin(ctx), token) }.getOrNull() ?: return
        for (e in logs) {
            when (e) {
                is DnsEvent -> DnsLog.add(
                    DnsEntry(
                        e.timestamp, -1, e.packageName ?: "?", e.hostname ?: "?", "DNS",
                        e.inetAddresses.orEmpty().mapNotNull { it.hostAddress },
                    ),
                )
                is ConnectEvent -> Graph.events.add(
                    LoggedEvent(
                        StartEvent(
                            e.timestamp, 0, -1, -1, e.packageName ?: "?", "net",
                            "TCP → ${e.inetAddress?.hostAddress}:${e.port}" +
                                (e.inetAddress?.hostAddress?.let { ip -> DnsLog.hostFor(ip)?.let { " ($it)" } } ?: ""),
                            "net",
                        ),
                        null, "наблюдение", "сетевой журнал Android",
                    ),
                )
            }
        }
    }
}

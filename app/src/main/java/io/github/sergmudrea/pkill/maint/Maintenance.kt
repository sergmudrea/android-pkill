package io.github.sergmudrea.pkill.maint

import io.github.sergmudrea.pkill.tr
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import androidx.core.content.ContextCompat
import io.github.sergmudrea.pkill.BuildConfig
import io.github.sergmudrea.pkill.Graph
import io.github.sergmudrea.pkill.admin.DeviceOwner
import io.github.sergmudrea.pkill.net.DnsVpnService
import io.github.sergmudrea.pkill.net.NoRoot
import io.github.sergmudrea.pkill.rules.Settings
import io.github.sergmudrea.pkill.shell.AdbBackend
import io.github.sergmudrea.pkill.shell.ShellManager
import io.github.sergmudrea.pkill.shell.ShizukuBackend
import org.json.JSONObject

/** One line of the "What works" screen. fix = id of the action that repairs it (null = nothing to do). */
data class Check(val title: String, val ok: Boolean, val detail: String, val fix: String? = null, val optional: Boolean = false)

object Maintenance {

    fun notificationsOk(ctx: Context) = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun batteryOk(ctx: Context) = runCatching {
        ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)
    }.getOrDefault(false)

    /** Everything the app depends on, in the order a person should fix it. */
    fun checks(ctx: Context, moduleInstalled: Boolean?): List<Check> {
        val s = Graph.settings.state.value
        val backend = ShellManager.backend.value?.type
        return listOf(
            Check(
                tr("maint.001"),
                backend != null,
                backend?.label ?: tr("maint.002"),
                if (backend == null) "access" else null,
            ),
            Check(
                tr("maint.003"),
                NoRoot.hasUsageAccess(ctx),
                tr("maint.004"),
                if (!NoRoot.hasUsageAccess(ctx)) "usage" else null,
            ),
            Check(
                tr("maint.005"),
                notificationsOk(ctx),
                tr("maint.006"),
                if (!notificationsOk(ctx)) "notifications" else null,
            ),
            Check(
                tr("maint.007"),
                batteryOk(ctx),
                tr("maint.008"),
                if (!batteryOk(ctx)) "battery" else null,
            ),
            Check(
                tr("maint.009"),
                s.monitorEnabled,
                if (!s.monitorEnabled) tr("maint.010") else if (s.passive) tr("maint.011") else tr("maint.012"),
                if (!s.monitorEnabled) "monitor" else null,
            ),
            Check(
                tr("maint.013"),
                io.github.sergmudrea.pkill.monitor.AudioWatch.hasBtPermission(ctx),
                tr("maint.014"),
                if (!io.github.sergmudrea.pkill.monitor.AudioWatch.hasBtPermission(ctx)) "bluetooth" else null,
                optional = true,
            ),
            io.github.sergmudrea.pkill.monitor.AudioWatch.wifiBand(ctx).let { band ->
                Check(
                    tr("maint.015"),
                    !io.github.sergmudrea.pkill.monitor.AudioWatch.wifiIs24(ctx),
                    if (io.github.sergmudrea.pkill.monitor.AudioWatch.wifiIs24(ctx)) tr("maint.016", band) else band,
                    optional = true,
                )
            },
            Check(
                tr("maint.017"),
                DnsVpnService.running.value,
                if (DnsVpnService.running.value) tr("maint.018") else tr("maint.019"),
                if (!DnsVpnService.running.value) "dns" else null,
                optional = true,
            ),
            Check(
                tr("maint.020"),
                AdbBackend.isPaired,
                if (AdbBackend.isPaired) tr("maint.021") else tr("maint.022"),
                if (!AdbBackend.isPaired && backend == null) "adb" else null,
                optional = backend != null,
            ),
            Check(
                tr("maint.023"),
                moduleInstalled == true,
                when (moduleInstalled) { true -> tr("maint.024"); false -> tr("maint.025"); null -> tr("maint.026") },
                optional = true,
            ),
            Check(
                tr("maint.027"),
                DeviceOwner.isOwner(ctx),
                if (DeviceOwner.isOwner(ctx)) tr("maint.028") else tr("maint.029"),
                optional = true,
            ),
        )
    }

    fun diagnostics(ctx: Context, moduleInstalled: Boolean?): String {
        val s = Graph.settings.state.value
        return buildString {
            appendLine("android-pkill ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            appendLine(tr("maint.030", Build.MANUFACTURER, Build.MODEL, Build.VERSION.RELEASE, Build.VERSION.SDK_INT))
            appendLine(tr("maint.031", Build.DISPLAY))
            appendLine("ABI: ${Build.SUPPORTED_ABIS.joinToString()}")
            appendLine()
            checks(ctx, moduleInstalled).forEach { appendLine("${if (it.ok) "✓" else "✗"} ${it.title}: ${it.detail}") }
            appendLine()
            appendLine(tr("maint.032", ShizukuBackend.binderAlive()))
            appendLine(tr("maint.033", s.backendPref))
            appendLine(tr("maint.034", Graph.rules.rules.value.size, Graph.events.items.value.size, s.journalMax))
            appendLine(tr("maint.035", s.logCats.joinToString { it.name }))
            appendLine(tr("maint.036", s.netRefreshSec, s.netLogSec, s.sweepSec))
        }
    }

    /** Settings + rules in one JSON, for backup or moving to another phone. */
    fun backup(): String = JSONObject()
        .put("app", "android-pkill")
        .put("version", BuildConfig.VERSION_NAME)
        .put("created", System.currentTimeMillis())
        .put("settings", Settings.toJson(Graph.settings.state.value))
        .put("rules", Graph.rules.toJson())
        .toString(2)

    /** Returns a short report of what was restored. */
    fun restore(json: String): String {
        val j = JSONObject(json)
        require(j.optString("app") == "android-pkill") { tr("maint.037") }
        var parts = 0
        j.optJSONObject("settings")?.let { sj ->
            val restored = Settings.fromJson(sj).copy(onboarded = true)
            Graph.settings.update { restored }
            parts++
        }
        j.optJSONArray("rules")?.let {
            Graph.rules.replaceFrom(it)
            parts++
        }
        return tr("maint.041", if (parts == 2) tr("maint.038") else if (parts == 1) tr("maint.039") else tr("maint.040"), Graph.rules.rules.value.size)
    }
}

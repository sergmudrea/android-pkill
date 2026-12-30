package io.github.sergmudrea.pkill.maint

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
                "Доступ к системе",
                backend != null,
                backend?.label ?: "нет: работает только режим без root",
                if (backend == null) "access" else null,
            ),
            Check(
                "История использования",
                NoRoot.hasUsageAccess(ctx),
                "нужна для режима без root: приложения, трафик, события",
                if (!NoRoot.hasUsageAccess(ctx)) "usage" else null,
            ),
            Check(
                "Уведомления",
                notificationsOk(ctx),
                "нужны для «Спрашивать» и статуса монитора",
                if (!notificationsOk(ctx)) "notifications" else null,
            ),
            Check(
                "Батарея без ограничений",
                batteryOk(ctx),
                "иначе Android/Samsung может усыпить монитор",
                if (!batteryOk(ctx)) "battery" else null,
            ),
            Check(
                "Монитор",
                s.monitorEnabled,
                if (!s.monitorEnabled) "выключен" else if (s.passive) "включён, пассивный (только слушает)" else "включён, активный (применяет правила)",
                if (!s.monitorEnabled) "monitor" else null,
            ),
            Check(
                "Разрешение Bluetooth",
                io.github.sergmudrea.pkill.monitor.AudioWatch.hasBtPermission(ctx),
                "чтобы журнал видел наушники и обрывы звука",
                if (!io.github.sergmudrea.pkill.monitor.AudioWatch.hasBtPermission(ctx)) "bluetooth" else null,
                optional = true,
            ),
            io.github.sergmudrea.pkill.monitor.AudioWatch.wifiBand(ctx).let { band ->
                Check(
                    "Wi-Fi и Bluetooth",
                    !band.contains("2,4"),
                    if (band.contains("2,4")) "$band. Если звук в наушниках рвётся — подключись к сети 5 ГГц" else band,
                    optional = true,
                )
            },
            Check(
                "DNS-журнал",
                DnsVpnService.running.value,
                if (DnsVpnService.running.value) "работает" else "выключен (по желанию)",
                if (!DnsVpnService.running.value) "dns" else null,
                optional = true,
            ),
            Check(
                "Встроенный adb",
                AdbBackend.isPaired,
                if (AdbBackend.isPaired) "сопряжён" else "не сопряжён (нужен, если нет root)",
                if (!AdbBackend.isPaired && backend == null) "adb" else null,
                optional = backend != null,
            ),
            Check(
                "Модуль раннего старта",
                moduleInstalled == true,
                when (moduleInstalled) { true -> "установлен"; false -> "не установлен (по желанию, root)"; null -> "только с root" },
                optional = true,
            ),
            Check(
                "Владелец устройства",
                DeviceOwner.isOwner(ctx),
                if (DeviceOwner.isOwner(ctx)) "включён" else "выключен (дополнительно)",
                optional = true,
            ),
        )
    }

    fun diagnostics(ctx: Context, moduleInstalled: Boolean?): String {
        val s = Graph.settings.state.value
        return buildString {
            appendLine("android-pkill ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            appendLine("Устройство: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
            appendLine("Сборка прошивки: ${Build.DISPLAY}")
            appendLine("ABI: ${Build.SUPPORTED_ABIS.joinToString()}")
            appendLine()
            checks(ctx, moduleInstalled).forEach { appendLine("${if (it.ok) "✓" else "✗"} ${it.title}: ${it.detail}") }
            appendLine()
            appendLine("Shizuku запущен: ${ShizukuBackend.binderAlive()}")
            appendLine("Выбор доступа: ${s.backendPref}")
            appendLine("Правил: ${Graph.rules.rules.value.size}; событий в журнале: ${Graph.events.items.value.size} из ${s.journalMax}")
            appendLine("Категории журнала: ${s.logCats.joinToString { it.name }}")
            appendLine("Интервалы: сеть ${s.netRefreshSec} с, журнал сети ${s.netLogSec} с, обход нативных ${s.sweepSec} с")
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
        require(j.optString("app") == "android-pkill") { "это не файл android-pkill" }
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
        return "Восстановлено: ${if (parts == 2) "настройки и правила" else if (parts == 1) "частично" else "ничего"} " +
            "(правил: ${Graph.rules.rules.value.size})"
    }
}

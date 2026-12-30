package io.github.sergmudrea.pkill.apps

import android.app.admin.DevicePolicyManager
import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import io.github.sergmudrea.pkill.proc.Names
import io.github.sergmudrea.pkill.proc.ProcParser
import io.github.sergmudrea.pkill.shell.ShellManager
import io.github.sergmudrea.pkill.tr

/** One installed app, as the "Apps" tab shows it. */
data class AppEntry(
    val pkg: String,
    val label: String,
    val uid: Int,
    val system: Boolean,
    val updatedSystem: Boolean,
    val enabled: Boolean,
    val launcher: Boolean,
    val persistent: Boolean,
    val versionName: String?,
    val targetSdk: Int,
    val installer: String?,
    val firstInstall: Long,
    val lastUpdate: Long,
    /** Frozen (suspended): cannot run until unfrozen. */
    val suspended: Boolean = false,
)

/** What can wake an app without the user opening it. */
data class Autostart(
    val pkg: String,
    /** Trigger label keys, e.g. "autostart.boot". */
    val triggers: List<String>,
    val receivers: List<ComponentName>,
    val disabledReceivers: Int,
)

/** Why Android brings an app back after it is closed, with the settings screen that changes it. */
data class Reason(val text: String, val settingsAction: String? = null)

object Apps {
    /** Broadcasts that start an app by themselves, grouped under one label each. */
    private val TRIGGERS: List<Pair<String, List<String>>> = listOf(
        "autostart.boot" to listOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_LOCKED_BOOT_COMPLETED,
            "android.intent.action.QUICKBOOT_POWERON",
            "com.htc.intent.action.QUICKBOOT_POWERON",
            Intent.ACTION_REBOOT,
        ),
        "autostart.unlock" to listOf(Intent.ACTION_USER_PRESENT, Intent.ACTION_USER_UNLOCKED),
        "autostart.power" to listOf(Intent.ACTION_POWER_CONNECTED, Intent.ACTION_POWER_DISCONNECTED),
        "autostart.update" to listOf(Intent.ACTION_MY_PACKAGE_REPLACED),
        "autostart.time" to listOf(Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_TIME_CHANGED, "android.intent.action.DATE_CHANGED"),
        "autostart.locale" to listOf(Intent.ACTION_LOCALE_CHANGED),
        "autostart.packages" to listOf(Intent.ACTION_PACKAGE_ADDED, Intent.ACTION_PACKAGE_REMOVED, Intent.ACTION_PACKAGE_REPLACED),
        "autostart.bluetooth" to listOf(
            "android.bluetooth.adapter.action.STATE_CHANGED",
            "android.bluetooth.device.action.ACL_CONNECTED",
        ),
        "autostart.network" to listOf("android.net.conn.CONNECTIVITY_CHANGE", "android.net.wifi.STATE_CHANGE"),
        "autostart.sms" to listOf("android.provider.Telephony.SMS_RECEIVED", "android.intent.action.PHONE_STATE"),
        "autostart.push" to listOf("com.google.android.c2dm.intent.RECEIVE"),
    )

    @Suppress("DEPRECATION")
    fun installed(ctx: Context): List<AppEntry> {
        val pm = ctx.packageManager
        val launchable = pm.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), PackageManager.MATCH_DISABLED_COMPONENTS,
        ).map { it.activityInfo.packageName }.toSet()
        val flags = PackageManager.MATCH_DISABLED_COMPONENTS or PackageManager.MATCH_UNINSTALLED_PACKAGES
        return pm.getInstalledPackages(flags).mapNotNull { pi ->
            val ai = pi.applicationInfo ?: return@mapNotNull null
            if (ai.flags and ApplicationInfo.FLAG_INSTALLED == 0) return@mapNotNull null
            val installer = runCatching {
                if (Build.VERSION.SDK_INT >= 30) pm.getInstallSourceInfo(pi.packageName).installingPackageName
                else pm.getInstallerPackageName(pi.packageName)
            }.getOrNull()
            AppEntry(
                pkg = pi.packageName,
                label = runCatching { ai.loadLabel(pm).toString() }.getOrDefault(pi.packageName),
                uid = ai.uid,
                system = ai.flags and ApplicationInfo.FLAG_SYSTEM != 0,
                updatedSystem = ai.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP != 0,
                enabled = ai.enabled,
                launcher = pi.packageName in launchable,
                persistent = ai.flags and ApplicationInfo.FLAG_PERSISTENT != 0,
                versionName = pi.versionName,
                targetSdk = ai.targetSdkVersion,
                installer = installer,
                firstInstall = pi.firstInstallTime,
                lastUpdate = pi.lastUpdateTime,
                suspended = ai.flags and ApplicationInfo.FLAG_SUSPENDED != 0,
            )
        }.sortedWith(compareBy<AppEntry> { it.system }.thenBy { it.label.lowercase() })
    }

    /** Every app that has a receiver for one of the triggers above. */
    fun autostart(ctx: Context): Map<String, Autostart> {
        val pm = ctx.packageManager
        val triggers = HashMap<String, LinkedHashSet<String>>()
        val comps = HashMap<String, LinkedHashSet<ComponentName>>()
        for ((label, actions) in TRIGGERS) {
            for (a in actions) {
                val found = runCatching {
                    pm.queryBroadcastReceivers(Intent(a), PackageManager.MATCH_DISABLED_COMPONENTS)
                }.getOrDefault(emptyList())
                for (ri in found) {
                    val ai = ri.activityInfo ?: continue
                    triggers.getOrPut(ai.packageName) { LinkedHashSet() } += label
                    comps.getOrPut(ai.packageName) { LinkedHashSet() } += ComponentName(ai.packageName, ai.name)
                }
            }
        }
        return triggers.mapValues { (pkg, t) ->
            val cs = comps[pkg].orEmpty().toList()
            val off = cs.count { c ->
                runCatching { pm.getComponentEnabledSetting(c) }.getOrDefault(0).let {
                    it == PackageManager.COMPONENT_ENABLED_STATE_DISABLED ||
                        it == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER
                }
            }
            Autostart(pkg, t.toList(), cs, off)
        }
    }

    /**
     * Whether background work is blocked for each package ("strict" / "Block autostart"):
     * appops RUN_ANY_IN_BACKGROUND=ignore or the restricted standby bucket. Needs adb or root.
     */
    suspend fun backgroundBlocked(pkgs: Collection<String>): Map<String, Boolean> {
        val safe = pkgs.filter { Names.safe(it) }
        if (safe.isEmpty() || ShellManager.backend.value == null) return emptyMap()
        val out = HashMap<String, Boolean>()
        for (chunk in safe.chunked(60)) {
            val script = buildString {
                for (p in chunk) {
                    append("echo \"@@$p\"; cmd appops get $p RUN_ANY_IN_BACKGROUND 2>/dev/null | head -1; ")
                    append("am get-standby-bucket $p 2>/dev/null\n")
                }
                append("echo @@END\n")
            }
            val s = ProcParser.sections(ShellManager.exec(script, 60_000).out)
            for (p in chunk) {
                val lines = s[p].orEmpty().joinToString(" ").lowercase()
                // bucket 45 = restricted
                out[p] = "ignore" in lines || Regex("\\b45\\b").containsMatchIn(lines) || "restricted" in lines
            }
        }
        return out
    }

    private fun secure(ctx: Context, key: String): String? =
        runCatching { Settings.Secure.getString(ctx.contentResolver, key) }.getOrNull()

    /**
     * Why Android keeps restarting [pkg]: roles it holds and other processes bound to its services.
     * A closed app that holds one of these comes straight back; the fix is to change the role.
     */
    suspend fun reasons(ctx: Context, pkg: String): List<Reason> {
        val out = ArrayList<Reason>()
        val pm = ctx.packageManager
        val ai = runCatching { pm.getApplicationInfo(pkg, 0) }.getOrNull()
        if (ai != null && ai.flags and ApplicationInfo.FLAG_PERSISTENT != 0) out += Reason(tr("why.persistent"))

        // Settings that name a component of the package. Read directly; with adb also through the shell
        // (some keys are hidden from apps on new Android).
        val keys = linkedMapOf(
            "nfc_payment_default_component" to (tr("why.nfc") to Settings.ACTION_NFC_PAYMENT_SETTINGS),
            "enabled_accessibility_services" to (tr("why.accessibility") to Settings.ACTION_ACCESSIBILITY_SETTINGS),
            "enabled_notification_listeners" to (tr("why.notifications") to "android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"),
            "default_input_method" to (tr("why.keyboard") to Settings.ACTION_INPUT_METHOD_SETTINGS),
            "always_on_vpn_app" to (tr("why.vpn") to Settings.ACTION_VPN_SETTINGS),
            "voice_interaction_service" to (tr("why.assistant") to Settings.ACTION_VOICE_INPUT_SETTINGS),
            "autofill_service" to (tr("why.autofill") to "android.settings.REQUEST_SET_AUTOFILL_SERVICE"),
            "enabled_notification_assistant" to (tr("why.notifications") to "android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"),
        )
        val values = HashMap<String, String>()
        keys.keys.forEach { k -> secure(ctx, k)?.let { values[k] = it } }
        var svc: List<String> = emptyList()
        if (ShellManager.backend.value != null && Names.safe(pkg)) {
            val script = buildString {
                keys.keys.forEach { k -> append("echo \"@@$k\"; settings get secure $k 2>/dev/null\n") }
                append("echo @@SVC\ndumpsys activity services $pkg 2>/dev/null | head -400\necho @@END\n")
            }
            val s = ProcParser.sections(ShellManager.exec(script, 20_000).out)
            keys.keys.forEach { k -> s[k]?.joinToString("")?.trim()?.takeIf { it.isNotEmpty() && it != "null" }?.let { values[k] = it } }
            svc = s["SVC"].orEmpty()
        }
        val seen = HashSet<String>()
        for ((k, v) in values) {
            if (v.split(':', ',').any { it.trim().startsWith("$pkg/") || it.trim() == pkg }) {
                val (text, action) = keys.getValue(k)
                if (seen.add(text)) out += Reason(text, action)
            }
        }
        runCatching {
            val dpm = ctx.getSystemService(DevicePolicyManager::class.java)
            if (dpm.activeAdmins?.any { it.packageName == pkg } == true) out += Reason(tr("why.admin"), Settings.ACTION_SECURITY_SETTINGS)
        }
        runCatching {
            if (WallpaperManager.getInstance(ctx).wallpaperInfo?.packageName == pkg) out += Reason(tr("why.wallpaper"))
        }
        // Who holds its services right now (system_server, com.android.nfc, another app …).
        val holders = ProcParser.boundClients(svc, -1).filter { !it.startsWith("$pkg ") && !it.startsWith("$pkg:") }
        if (holders.isNotEmpty()) out += Reason(tr("why.bound", holders.take(6).joinToString(", ")))
        if (svc.any { "isForeground=true" in it }) out += Reason(tr("why.fgs"))
        val auto = runCatching { autostart(ctx)[pkg] }.getOrNull()
        if (auto != null && "autostart.push" in auto.triggers) out += Reason(tr("why.push"))
        return out
    }
}

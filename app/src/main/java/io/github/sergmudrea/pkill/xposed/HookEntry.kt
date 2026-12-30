package io.github.sergmudrea.pkill.xposed

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Handler
import android.os.HandlerThread
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XC_MethodReplacement
import de.robv.android.xposed.XSharedPreferences
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage
import java.lang.reflect.Method

/**
 * Optional LSPosed module (needs root + LSPosed; scope: "System Framework" and android-pkill).
 *
 * In system_server it hooks the method that creates every app process
 * (ProcessList.startProcessLocked on Android 10+, ActivityManagerService.startProcessLocked before),
 * so a denied app is not started at all: no process is born and nothing has to be killed afterwards.
 * Starts the user makes by opening the app are allowed unless "also when I open it" is on.
 */
class HookEntry : IXposedHookLoadPackage {
    override fun handleLoadPackage(lp: XC_LoadPackage.LoadPackageParam) {
        when (lp.packageName) {
            SELF -> runCatching {
                XposedHelpers.findAndHookMethod(
                    XposedStatus::class.java.name, lp.classLoader, "moduleVersion",
                    XC_MethodReplacement.returnConstant(VERSION),
                )
            }
            "android" -> if (lp.processName == null || lp.processName == "android") hookSystem(lp.classLoader)
        }
    }

    private val prefs by lazy { XSharedPreferences(SELF, PREFS) }
    @Volatile private var loadedAt = 0L

    private fun reloadIfNeeded() {
        val now = System.currentTimeMillis()
        if (now - loadedAt < 2000) return
        loadedAt = now
        runCatching { if (prefs.hasFileChanged()) prefs.reload() }
    }

    private fun hookSystem(cl: ClassLoader) {
        var hooked = 0
        for (cls in listOf("com.android.server.am.ProcessList", "com.android.server.am.ActivityManagerService")) {
            val c = XposedHelpers.findClassIfExists(cls, cl) ?: continue
            runCatching {
                hooked += XposedBridge.hookAllMethods(c, "startProcessLocked", object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) = decide(param)
                }).size
            }.onFailure { XposedBridge.log(it) }
        }
        XposedBridge.log("android-pkill: hooked $hooked startProcessLocked methods")
    }

    private fun decide(param: XC_MethodHook.MethodHookParam) {
        try {
            val m = param.method as? Method ?: return
            val args = param.args ?: return
            // Only the outer overload: (String processName, ApplicationInfo info, …) → ProcessRecord.
            // Returning null there is the normal "could not start" path that callers already handle.
            if (m.returnType == java.lang.Boolean.TYPE || args.isEmpty() || args[0] !is String) return
            val info = args.firstOrNull { it is ApplicationInfo } as? ApplicationInfo ?: return
            if (info.uid % 100_000 < 10_000) return // never touch system uids
            val pkg = info.packageName ?: return
            if (pkg == SELF || pkg in NEVER) return
            reloadIfNeeded()
            if (!prefs.getBoolean("enabled", false)) return
            val deny = prefs.getStringSet("deny", emptySet()) ?: emptySet()
            val process = args[0] as String
            if (pkg !in deny && process !in deny) return
            val type = hostingType(args)
            val opened = type.contains("activity")
            if (opened && !prefs.getBoolean("blockOpen", false)) return
            param.setResult(null)
            notifyApp(pkg, process, type)
        } catch (t: Throwable) {
            XposedBridge.log(t)
        }
    }

    /** "activity", "service", "broadcast", "content provider" … from HostingRecord or the old String argument. */
    private fun hostingType(args: Array<Any?>): String {
        for (a in args) {
            if (a == null) continue
            if (a is String && a in TYPES) return a
            if (a.javaClass.name.endsWith("HostingRecord")) {
                runCatching { return (XposedHelpers.callMethod(a, "getType") as? String).orEmpty() }
                runCatching { return (XposedHelpers.getObjectField(a, "mHostingType") as? String).orEmpty() }
            }
        }
        return ""
    }

    private val handler by lazy { Handler(HandlerThread("pkill-xposed").apply { start() }.looper) }
    private val lastSent = HashMap<String, Long>()

    /** Tell the app (for its journal) outside the activity manager lock, at most once per 10 s per app. */
    private fun notifyApp(pkg: String, process: String, type: String) {
        val now = System.currentTimeMillis()
        synchronized(lastSent) {
            if (now - (lastSent[process] ?: 0) < 10_000) return
            lastSent[process] = now
        }
        handler.post {
            runCatching {
                val at = Class.forName("android.app.ActivityThread")
                val thread = at.getMethod("currentActivityThread").invoke(null)
                val ctx = at.getMethod("getSystemContext").invoke(thread) as android.content.Context
                ctx.sendBroadcast(
                    Intent(ACTION_BLOCKED).setPackage(SELF)
                        .putExtra("pkg", pkg).putExtra("process", process).putExtra("type", type)
                        .putExtra("time", now),
                )
            }
        }
    }

    companion object {
        const val SELF = "io.github.sergmudrea.pkill"
        const val PREFS = "xposed"
        const val VERSION = 1
        const val ACTION_BLOCKED = "io.github.sergmudrea.pkill.XPOSED_BLOCKED"
        private val TYPES = setOf(
            "activity", "service", "broadcast", "content provider", "backup", "restart", "added application",
            "top-activity", "next-activity", "next-top-activity", "on-hold", "link fail", "empty",
        )
        private val NEVER = setOf(
            "com.android.systemui", "com.android.phone", "com.android.settings", "com.google.android.gms",
            "com.google.android.gsf", "com.android.vending", "com.sec.android.app.launcher",
            "com.google.android.inputmethod.latin", "com.samsung.android.honeyboard",
        )
    }
}

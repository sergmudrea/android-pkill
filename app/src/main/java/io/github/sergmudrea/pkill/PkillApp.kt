package io.github.sergmudrea.pkill

import android.app.Application
import android.content.Context
import android.os.Build
import io.github.sergmudrea.pkill.monitor.Notifications
import io.github.sergmudrea.pkill.rules.EventLog
import io.github.sergmudrea.pkill.rules.RuleStore
import io.github.sergmudrea.pkill.rules.Settings
import java.io.File

object Graph {
    lateinit var settings: Settings
        private set
    lateinit var rules: RuleStore
        private set
    lateinit var events: EventLog
        private set

    @Volatile
    private var ready = false

    @Synchronized
    fun init(ctx: Context) {
        if (ready) return
        val app = ctx.applicationContext
        // Device-protected storage is readable before the first unlock (Direct Boot), so the
        // monitor can start right after LOCKED_BOOT_COMPLETED.
        val store = storeContext(app)
        // Texts first: enums and everything below already use translated text.
        I18n.init(app, Settings.savedLanguage(store))
        ActionLog.init(store.filesDir)
        settings = Settings(store)
        rules = RuleStore(File(store.filesDir, "rules.json"))
        events = EventLog(File(store.filesDir, "events.tsv")).also { log ->
            log.maxProvider = { settings.state.value.journalMax }
            log.keep = { e -> io.github.sergmudrea.pkill.proc.EventParser.category(e.ev.tag) in settings.state.value.logCats }
        }
        Notifications.createChannels(app)
        io.github.sergmudrea.pkill.shell.AdbBackend.init(app)
        io.github.sergmudrea.pkill.monitor.Enforcer.init(app)
        io.github.sergmudrea.pkill.proc.Essentials.deviceExtras = deviceEssentials(app)
        ready = true
        // Hand the deny list to the LSPosed module (does nothing when it is not active).
        runCatching { io.github.sergmudrea.pkill.xposed.XposedStatus.sync(app) }
    }

    /** Home screen, keyboard, default dialer and SMS app of this particular phone. */
    private fun deviceEssentials(app: Context): Set<String> {
        val s = HashSet<String>()
        runCatching { s += io.github.sergmudrea.pkill.monitor.Protected.compute(app) }
        runCatching {
            app.getSystemService(android.telecom.TelecomManager::class.java)?.defaultDialerPackage?.let { s += it }
        }
        runCatching { android.provider.Telephony.Sms.getDefaultSmsPackage(app)?.let { s += it } }
        // Text-to-speech engines (Google, Samsung, …): reading books aloud stops if they are closed.
        runCatching {
            app.packageManager.queryIntentServices(android.content.Intent("android.intent.action.TTS_SERVICE"), 0)
                .forEach { s += it.serviceInfo.packageName }
        }
        return s
    }

    private fun storeContext(app: Context): Context =
        if (Build.VERSION.SDK_INT >= 24) app.createDeviceProtectedStorageContext() else app

    /** App-private files readable before the first unlock (adb key lives here too). */
    fun storeDir(ctx: Context): java.io.File = storeContext(ctx.applicationContext).filesDir
}

class PkillApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Modern TLS (1.3 + keying-material export) for adb pairing, also on old system Conscrypt.
        runCatching { java.security.Security.insertProviderAt(org.conscrypt.Conscrypt.newProvider(), 1) }
        Graph.init(this)
        // Crashes go to the action log before the system handles them.
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching { ActionLog.crash(e) }
            prev?.uncaughtException(t, e)
        }
    }
}

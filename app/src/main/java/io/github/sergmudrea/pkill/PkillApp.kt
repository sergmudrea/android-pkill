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
        val store = if (Build.VERSION.SDK_INT >= 24) app.createDeviceProtectedStorageContext() else app
        settings = Settings(store)
        rules = RuleStore(File(store.filesDir, "rules.json"))
        events = EventLog(File(store.filesDir, "events.tsv"))
        Notifications.createChannels(app)
        ready = true
    }
}

class PkillApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Graph.init(this)
    }
}

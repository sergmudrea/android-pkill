package io.github.sergmudrea.pkill

import android.app.Application
import android.content.Context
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
        settings = Settings(app)
        rules = RuleStore(File(app.filesDir, "rules.json"))
        events = EventLog(File(app.filesDir, "events.tsv"))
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

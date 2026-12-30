package io.github.sergmudrea.pkill

import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Diagnostic log of what the app did: every button action, every privileged command with its result
 * (exit code, error text, duration), every crash. Meant to be copied/shared for troubleshooting.
 * Plain text file, trimmed to the last ~1500 lines.
 */
object ActionLog {
    private const val MAX_LINES = 1500
    private var file: File? = null
    private val fmt = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)

    @Synchronized
    fun init(dir: File) {
        if (file != null) return
        val f = File(dir, "actions.log")
        file = f
        runCatching {
            if (f.exists()) {
                val lines = f.readLines()
                if (lines.size > MAX_LINES) f.writeText(lines.takeLast(MAX_LINES).joinToString("\n", postfix = "\n"))
            }
        }
        add("APP", "старт: ${BuildConfig.VERSION_NAME}, ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
    }

    @Synchronized
    fun add(tag: String, text: String) {
        val line = "${fmt.format(Date())} [$tag] ${text.replace('\n', ' ').take(800)}"
        android.util.Log.i("pkill-action", line)
        runCatching { file?.appendText(line + "\n") }
    }

    fun error(tag: String, text: String, t: Throwable? = null) {
        add(tag, "ОШИБКА: $text" + (t?.let { " — ${it.javaClass.simpleName}: ${it.message}" } ?: ""))
    }

    fun crash(t: Throwable) {
        val sw = StringWriter()
        t.printStackTrace(PrintWriter(sw))
        synchronized(this) {
            runCatching { file?.appendText("${fmt.format(Date())} [CRASH] ${sw.toString().take(6000)}\n") }
        }
    }

    @Synchronized
    fun text(): String = runCatching { file?.readText() }.getOrNull().orEmpty().ifBlank { "журнал действий пуст" }

    @Synchronized
    fun clear() {
        runCatching { file?.writeText("") }
        add("APP", "журнал действий очищен")
    }

    /** One-line summary of a script for the log: first meaningful line, not the whole script. */
    fun summarize(script: String): String = script.lineSequence()
        .map { it.trim() }
        .firstOrNull { it.isNotEmpty() && !it.startsWith("#") && !it.startsWith("echo @@") && !it.startsWith("MAX=") && !it.startsWith("FD=") }
        ?.take(160)
        .orEmpty() + if (script.count { it == '\n' } > 2) " …(${script.count { it == '\n' }} строк)" else ""
}

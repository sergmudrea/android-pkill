package io.github.sergmudrea.pkill.shell

import io.github.sergmudrea.pkill.tr
import android.content.pm.PackageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import kotlin.concurrent.thread

data class ShellResult(val code: Int, val out: String, val err: String) {
    val ok: Boolean get() = code == 0
}

enum class BackendType(val label: String) {
    NONE(tr("shell.001")),
    ROOT("root"),
    SHIZUKU("Shizuku (adb)"),
    ADB(tr("shell.002")),
}

enum class BackendPref { AUTO, ROOT, SHIZUKU, ADB }

/**
 * A privileged shell. The script is written to the shell's stdin, so no quoting
 * of the script itself is needed. Callers must still sanitise any value they
 * interpolate into a script (see [io.github.sergmudrea.pkill.proc.Names.safe]).
 */
interface ShellBackend {
    val type: BackendType
    fun start(script: String): Process
}

private fun Process.feed(script: String): Process {
    outputStream.use { it.write((script + "\nexit\n").toByteArray()) }
    return this
}

object RootBackend : ShellBackend {
    override val type = BackendType.ROOT
    override fun start(script: String): Process = ProcessBuilder("su").start().feed(script)

    fun check(): Boolean = runCatching {
        Shell.run(this, "id -u", 20_000).out.trim() == "0"
    }.getOrDefault(false)
}

object ShizukuBackend : ShellBackend {
    override val type = BackendType.SHIZUKU

    // Shizuku.newProcess is private since API 13, but still the simplest way to get an
    // adb-uid shell without a bound UserService. Reflection keeps working on 13.x.
    private val newProcess by lazy {
        Shizuku::class.java.getDeclaredMethod(
            "newProcess",
            Array<String>::class.java,
            Array<String>::class.java,
            String::class.java,
        ).apply { isAccessible = true }
    }

    override fun start(script: String): Process =
        (newProcess.invoke(null, arrayOf("sh"), null, null) as Process).feed(script)

    fun binderAlive(): Boolean = runCatching { Shizuku.pingBinder() }.getOrDefault(false)

    fun permitted(): Boolean = runCatching {
        binderAlive() && !Shizuku.isPreV11() &&
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)
}

object Shell {
    fun run(backend: ShellBackend, script: String, timeoutMs: Long): ShellResult {
        val p = try {
            backend.start(script)
        } catch (e: Exception) {
            return ShellResult(-1, "", e.message ?: e.toString())
        }
        val out = StringBuffer()
        val err = StringBuffer()
        val tOut = thread(isDaemon = true, name = "sh-out") {
            runCatching { p.inputStream.bufferedReader().forEachLine { out.append(it).append('\n') } }
        }
        val tErr = thread(isDaemon = true, name = "sh-err") {
            runCatching { p.errorStream.bufferedReader().forEachLine { err.append(it).append('\n') } }
        }
        // Process.waitFor(timeout) is API 26+; stdout closing is our completion signal instead.
        tOut.join(timeoutMs)
        val finished = !tOut.isAlive && waitExit(p, 2000)
        if (!finished) runCatching { p.destroy() }
        tOut.join(1000)
        tErr.join(500)
        val code = if (finished) runCatching { p.exitValue() }.getOrDefault(-1) else -2
        return ShellResult(code, out.toString(), err.toString())
    }

    private fun waitExit(p: Process, ms: Long): Boolean {
        val end = System.currentTimeMillis() + ms
        while (true) {
            try {
                p.exitValue()
                return true
            } catch (_: IllegalThreadStateException) {
            }
            if (System.currentTimeMillis() > end) return false
            Thread.sleep(15)
        }
    }
}

object ShellManager {
    private val _backend = MutableStateFlow<ShellBackend?>(null)
    val backend: StateFlow<ShellBackend?> = _backend.asStateFlow()
    val type: BackendType get() = _backend.value?.type ?: BackendType.NONE

    suspend fun detect(pref: BackendPref): BackendType = withContext(Dispatchers.IO) {
        io.github.sergmudrea.pkill.ActionLog.add("ACCESS", tr("shell.003", pref))
        val b: ShellBackend? = when (pref) {
            BackendPref.ROOT -> RootBackend.takeIf { it.check() }
            BackendPref.SHIZUKU -> ShizukuBackend.takeIf { it.permitted() }
            BackendPref.ADB -> AdbBackend.takeIf { it.check() }
            // Root first: only root can freeze (SIGSTOP) and kill other apps' processes directly.
            // Then Shizuku if it happens to be running, then our own built-in adb client.
            BackendPref.AUTO ->
                RootBackend.takeIf { it.check() }
                    ?: ShizukuBackend.takeIf { it.permitted() }
                    ?: AdbBackend.takeIf { it.check() }
        }
        _backend.value = b
        io.github.sergmudrea.pkill.ActionLog.add("ACCESS", tr("shell.004", b?.type?.label ?: tr("shell.001")))
        b?.type ?: BackendType.NONE
    }

    /** Use a backend that just became available (e.g. right after adb pairing). */
    fun adopt(b: ShellBackend) {
        if (_backend.value == null || _backend.value?.type == b.type) _backend.value = b
    }

    /** [quiet]: frequent background reads (performance graphs) that succeed are not written to the action log. */
    suspend fun exec(script: String, timeoutMs: Long = 30_000, quiet: Boolean = false): ShellResult = withContext(Dispatchers.IO) {
        val b = _backend.value ?: return@withContext ShellResult(-1, "", tr("shell.005")).also {
            if (!quiet) io.github.sergmudrea.pkill.ActionLog.add("SHELL", tr("shell.006", io.github.sergmudrea.pkill.ActionLog.summarize(script)))
        }
        val t0 = System.currentTimeMillis()
        val r = Shell.run(b, script, timeoutMs)
        val ms = System.currentTimeMillis() - t0
        val summary = io.github.sergmudrea.pkill.ActionLog.summarize(script)
        if (r.ok) {
            if (!quiet) io.github.sergmudrea.pkill.ActionLog.add("SHELL", tr("shell.007", b.type.name, ms, summary, r.out.length))
        } else {
            io.github.sergmudrea.pkill.ActionLog.add(
                "SHELL",
                tr("shell.008", b.type.name, r.code, ms, summary, r.err.trim().take(300), r.out.trim().takeLast(300)),
            )
        }
        r
    }
}

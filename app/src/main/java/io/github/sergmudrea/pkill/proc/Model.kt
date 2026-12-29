package io.github.sergmudrea.pkill.proc

enum class ProcKind(val ru: String) {
    KERNEL("ядро"),
    NATIVE("нативный"),
    SYSTEM_APP("системное приложение"),
    APP("приложение"),
}

/** severity: 0 = info, 1 = notable, 2 = strongly suspicious. */
enum class Flag(val ru: String, val severity: Int) {
    HIDDEN_FROM_LIST("скрыт от ps/readdir (найден перебором PID)", 2),
    FILELESS("бесфайловый запуск (memfd)", 2),
    EXE_DELETED("исполняемый файл удалён с диска", 2),
    EXE_IN_WRITABLE("бинарь запущен из записываемой папки (/data/local/tmp, /sdcard, данные приложения)", 2),
    ROOT_FROM_APP("root-процесс, порождённый приложением", 1),
    ORPHAN_APP("демонизирован: uid приложения, родитель init", 1),
    NAME_MISMATCH("имя процесса не совпадает с бинарём (возможна маскировка)", 1),
    BACKGROUND("работает в фоне, без UI", 0),
}

data class ProcInfo(
    val pid: Int,
    val ppid: Int,
    val uid: Int,
    val state: String,
    val comm: String,
    val name: String,
    val args: String,
    val exe: String?,
    val kind: ProcKind,
    val flags: Set<Flag>,
    val amState: String?,
    /** Resident memory, KiB (from ps RSS or /proc/pid/status VmRSS). */
    val rssKb: Long = 0,
    /** Open network sockets (per PID with root deep scan, otherwise per UID for apps). */
    val conns: Int = 0,
) {
    val isApp: Boolean get() = kind == ProcKind.APP || kind == ProcKind.SYSTEM_APP

    /** Package name for app processes, null for native/kernel. */
    val pkg: String? get() = if (isApp) name.substringBefore(':').ifBlank { null } else null

    /** Key used for rules: package for apps, binary name for native processes. */
    val ruleKey: String get() = pkg ?: name

    val suspicious: Boolean get() = flags.any { it.severity >= 1 }
    val foreground: Boolean get() = amState?.contains("TOP") == true
}

data class StartEvent(
    val timeMs: Long,
    val user: Int,
    val pid: Int,
    val uid: Int,
    val process: String,
    /** activity / service / broadcast / content provider / native ... */
    val type: String,
    val component: String,
    /** logcat events tag (am_proc_start, am_proc_died, screen_toggled, ...) or "net"/"native". */
    val tag: String = "am_proc_start",
) {
    val pkg: String get() = process.substringBefore(':')
}

data class Explanation(
    val chain: List<Pair<Int, String>>,
    val start: StartEvent?,
    val boundBy: List<String>,
    val broadcasts: List<String>,
    val note: String? = null,
    val memory: List<String> = emptyList(),
    val conns: List<Conn> = emptyList(),
    val traffic: Traffic? = null,
)

data class Conn(
    val proto: String,
    val localIp: String,
    val localPort: Int,
    val remoteIp: String,
    val remotePort: Int,
    val state: String,
    val uid: Int,
    val inode: Long,
    val pid: Int? = null,
) {
    val remote: String get() = if (remoteIp.contains(':')) "[$remoteIp]:$remotePort" else "$remoteIp:$remotePort"
    val local: String get() = if (localIp.contains(':')) "[$localIp]:$localPort" else "$localIp:$localPort"
    val isRemote: Boolean get() = remotePort != 0 && remoteIp != "0.0.0.0" && remoteIp != "::" && remoteIp != "0:0:0:0:0:0:0:0"
    val isLoopback: Boolean get() = remoteIp.startsWith("127.") || remoteIp == "::1" || remoteIp == "0:0:0:0:0:0:0:1"
}

data class Traffic(val rxBytes: Long, val txBytes: Long)

data class NetSnapshot(
    val conns: List<Conn>,
    val traffic: Map<Int, Traffic>,
    val perPid: Boolean,
    val time: Long = System.currentTimeMillis(),
)

fun fmtBytes(b: Long): String = when {
    b >= 1L shl 30 -> "%.1f ГБ".format(b / (1L shl 30).toDouble())
    b >= 1L shl 20 -> "%.1f МБ".format(b / (1L shl 20).toDouble())
    b >= 1L shl 10 -> "%.0f КБ".format(b / 1024.0)
    else -> "$b Б"
}

object Names {
    private val SAFE = Regex("^[A-Za-z0-9._:@\\-]+$")

    /** Only plain package/process names may be put into a shell command. */
    fun safe(s: String?): Boolean = s != null && s.length in 1..255 && SAFE.matches(s)

    private val IP = Regex("^[0-9A-Fa-f:.]{2,45}$")
    fun safeIp(s: String?): Boolean = s != null && IP.matches(s)

    fun appId(uid: Int): Int = if (uid < 0) -1 else uid % 100_000
}

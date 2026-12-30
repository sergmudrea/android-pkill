package io.github.sergmudrea.pkill.shell

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import io.github.sergmudrea.pkill.Graph
import io.github.sergmudrea.pkill.R
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import io.github.muntashirakon.adb.AdbStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.Signature
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.security.spec.PKCS8EncodedKeySpec
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.concurrent.thread

/** Self-signed X.509 certificate in plain DER, so no certificate library is needed. */
object SelfSignedCert {
    private fun len(n: Int): ByteArray = when {
        n < 0x80 -> byteArrayOf(n.toByte())
        n < 0x100 -> byteArrayOf(0x81.toByte(), n.toByte())
        n < 0x10000 -> byteArrayOf(0x82.toByte(), (n shr 8).toByte(), n.toByte())
        else -> byteArrayOf(0x83.toByte(), (n shr 16).toByte(), (n shr 8).toByte(), n.toByte())
    }

    private fun tlv(tag: Int, vararg parts: ByteArray): ByteArray {
        val body = ByteArrayOutputStream().apply { parts.forEach { write(it) } }.toByteArray()
        return byteArrayOf(tag.toByte()) + len(body.size) + body
    }

    private fun seq(vararg p: ByteArray) = tlv(0x30, *p)
    private fun int(v: BigInteger) = tlv(0x02, v.toByteArray())
    private val SHA256_RSA = byteArrayOf(0x06, 0x09, 0x2a, 0x86.toByte(), 0x48, 0x86.toByte(), 0xf7.toByte(), 0x0d, 0x01, 0x01, 0x0b)
    private val NULL = byteArrayOf(0x05, 0x00)
    private val CN = byteArrayOf(0x06, 0x03, 0x55, 0x04, 0x03)

    private fun name(cn: String) = seq(tlv(0x31, seq(CN, tlv(0x0c, cn.toByteArray()))))
    private fun time(d: Date) = tlv(0x17, SimpleDateFormat("yyMMddHHmmss'Z'", Locale.US)
        .apply { timeZone = TimeZone.getTimeZone("UTC") }.format(d).toByteArray())

    fun create(publicKeySpki: ByteArray, key: PrivateKey, cn: String): ByteArray {
        val now = System.currentTimeMillis()
        val algo = seq(SHA256_RSA, NULL)
        val tbs = seq(
            tlv(0xa0, int(BigInteger.valueOf(2))),
            int(BigInteger.valueOf(now / 1000)),
            algo,
            name(cn),
            seq(time(Date(now - 86_400_000L)), time(Date(now + 20L * 365 * 86_400_000L))),
            name(cn),
            publicKeySpki,
        )
        val sig = Signature.getInstance("SHA256withRSA").run { initSign(key); update(tbs); sign() }
        return seq(tbs, algo, tlv(0x03, byteArrayOf(0) + sig))
    }
}

/** android-pkill's own ADB client identity (RSA key + certificate), stored in app-private storage. */
class PkillAdbManager private constructor(dir: File) : AbsAdbConnectionManager() {
    private val key: PrivateKey
    private val cert: Certificate

    init {
        setApi(Build.VERSION.SDK_INT)
        val kf = File(dir, "adb.key")
        val cf = File(dir, "adb.crt")
        if (kf.exists() && cf.exists()) {
            key = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(kf.readBytes()))
            cert = CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(cf.readBytes()))
        } else {
            val kp = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
            key = kp.private
            val der = SelfSignedCert.create(kp.public.encoded, kp.private, "android-pkill")
            cert = CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(der))
            kf.writeBytes(key.encoded)
            cf.writeBytes(der)
        }
    }

    override fun getPrivateKey(): PrivateKey = key
    override fun getCertificate(): Certificate = cert
    override fun getDeviceName(): String = "android-pkill"

    companion object {
        @Volatile private var instance: PkillAdbManager? = null
        fun get(ctx: Context): PkillAdbManager = instance ?: synchronized(this) {
            instance ?: PkillAdbManager(Graph.storeDir(ctx)).also { instance = it }
        }
    }
}

/**
 * java.lang.Process over an ADB "exec:sh" stream, so the rest of the app (Shell.run, the logcat
 * follower) works unchanged. The exit code is carried by a marker line the wrapper script prints.
 */
private class AdbProcess(private val stream: AdbStream) : Process() {
    private val pipeIn = PipedInputStream(64 * 1024)
    private val pipeOut = PipedOutputStream(pipeIn)
    private val out: OutputStream by lazy { stream.openOutputStream() }
    @Volatile private var code: Int? = null
    @Volatile private var done = false
    private val lock = Object()

    init {
        val src: InputStream = stream.openInputStream()
        thread(isDaemon = true, name = "adb-pump") {
            try {
                val r = src.bufferedReader()
                while (true) {
                    val line = r.readLine() ?: break
                    if (line.startsWith(RC_MARK)) {
                        // The script has finished. Don't wait for adbd to close the stream: on some
                        // Samsung firmwares that close arrives tens of seconds late.
                        code = line.removePrefix(RC_MARK).trim().toIntOrNull() ?: 0
                        break
                    }
                    pipeOut.write((line + "\n").toByteArray())
                    pipeOut.flush()
                }
            } catch (_: Exception) {
            } finally {
                runCatching { pipeOut.close() }
                synchronized(lock) {
                    done = true
                    if (code == null) code = 0
                    lock.notifyAll()
                }
                runCatching { stream.close() }
            }
        }
    }

    override fun getOutputStream(): OutputStream = out
    override fun getInputStream(): InputStream = pipeIn
    override fun getErrorStream(): InputStream = ByteArrayInputStream(ByteArray(0))

    override fun waitFor(): Int {
        synchronized(lock) { while (!done) lock.wait() }
        return code ?: 0
    }

    override fun exitValue(): Int {
        if (!done) throw IllegalThreadStateException("running")
        return code ?: 0
    }

    override fun destroy() {
        runCatching { stream.close() }
    }

    companion object {
        const val RC_MARK = "@@@PKILL_RC:"
    }
}

/**
 * Built-in replacement for Shizuku: the app is its own ADB client over Wireless debugging
 * (Android 11+; on older Android it can use `adb tcpip` set up once from a PC).
 * After the first pairing it grants itself WRITE_SECURE_SETTINGS, which lets it turn Wireless
 * debugging back on and reconnect by itself after every reboot (on Wi-Fi).
 */
object AdbBackend : ShellBackend {
    override val type = BackendType.ADB
    private const val TAG = "pkill-adb"
    private lateinit var app: Context
    @Volatile private var connected = false

    fun init(ctx: Context) {
        app = ctx.applicationContext
    }

    val isPaired: Boolean
        get() = ::app.isInitialized && Graph.storeDir(app).let { File(it, "adb.paired").exists() }

    private fun open(service: String): AdbStream {
        val m = PkillAdbManager.get(app)
        return try {
            m.openStream(service)
        } catch (e: Exception) {
            connected = false
            if (!connect()) throw e
            m.openStream(service)
        }
    }

    /** Runs a short command to completion (used to upload long scripts in pieces). */
    private fun runToEnd(service: String, timeoutMs: Long = 15_000) {
        val s = open(service)
        val t = thread(isDaemon = true) { runCatching { s.openInputStream().readBytes() } }
        t.join(timeoutMs)
        runCatching { s.close() }
    }

    /**
     * Non-interactive execution: the script is passed as one base64 command ("shell:<cmd>" runs without a
     * terminal), so the stream closes by itself when the script ends. A script fed through stdin of an
     * interactive shell (the previous approach) echoed prompts and sometimes never closed on Samsung.
     * Long scripts are uploaded to /data/local/tmp in pieces first.
     */
    override fun start(script: String): Process {
        val full = "exec 2>&1\n$script\necho \"${AdbProcess.RC_MARK}\$?\"\n"
        val b64 = android.util.Base64.encodeToString(full.toByteArray(), android.util.Base64.NO_WRAP)
        val cmd = if (b64.length <= INLINE_MAX) {
            "shell:echo $b64 | base64 -d | sh"
        } else {
            val f = "/data/local/tmp/pkill_${System.nanoTime()}.b64"
            b64.chunked(INLINE_MAX).forEachIndexed { i, chunk ->
                runToEnd("shell:echo $chunk ${if (i == 0) ">" else ">>"} $f")
            }
            "shell:base64 -d $f | sh; rm -f $f"
        }
        return AdbProcess(open(cmd))
    }

    private const val INLINE_MAX = 6000

    /** Turns Wireless debugging on (if we hold WRITE_SECURE_SETTINGS) and connects. Blocking. */
    @Synchronized
    fun connect(timeoutMs: Long = 8000): Boolean {
        if (!::app.isInitialized) return false
        if (connected) return true
        enableWirelessDebugging()
        connected = runCatching { PkillAdbManager.get(app).autoConnect(app, timeoutMs) }
            .onFailure { io.github.sergmudrea.pkill.ActionLog.error("ADB", "подключение не удалось", it) }
            .getOrDefault(false)
        io.github.sergmudrea.pkill.ActionLog.add("ADB", if (connected) "подключено" else "не подключено (включена ли «Отладка по Wi-Fi», есть ли Wi-Fi?)")
        if (connected) afterConnect()
        return connected
    }

    fun check(): Boolean = isPaired && connect()

    private fun enableWirelessDebugging() {
        runCatching {
            val cr = app.contentResolver
            if (Settings.Global.getInt(cr, "adb_wifi_enabled", 0) != 1) {
                Settings.Global.putInt(cr, "adb_wifi_enabled", 1)
                Thread.sleep(1500)
            }
        } // SecurityException until WRITE_SECURE_SETTINGS is granted: then the user enables it
    }

    /** One-time self-setup over the fresh adb connection. */
    private fun afterConnect() {
        val pkg = app.packageName
        runCatching {
            Shell.run(
                this,
                "pm grant $pkg android.permission.WRITE_SECURE_SETTINGS 2>/dev/null\n" +
                    "appops set $pkg GET_USAGE_STATS allow 2>/dev/null\n" +
                    "pm grant $pkg android.permission.POST_NOTIFICATIONS 2>/dev/null",
                10_000,
            )
        }
    }

    fun markPaired() {
        runCatching { File(Graph.storeDir(app), "adb.paired").writeText(System.currentTimeMillis().toString()) }
    }

    fun forget() {
        connected = false
        runCatching { File(Graph.storeDir(app), "adb.paired").delete() }
    }
}

/**
 * Pairing with "Wireless debugging → Pair device with pairing code", the same way Shizuku does it:
 * the pairing service is found over mDNS and the user types the 6-digit code into our notification,
 * so they never have to leave the system dialog.
 */
object AdbPairing {
    private const val CH = "adb_pair"
    private const val NOTIF = 4242
    const val KEY_CODE = "code"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow("")
    val state: StateFlow<String> = _state.asStateFlow()

    @Volatile private var port = -1
    private var listener: NsdManager.DiscoveryListener? = null

    fun start(ctx: Context) {
        val app = ctx.applicationContext
        if (Build.VERSION.SDK_INT < 30) {
            _state.value = "Сопряжение по коду есть только на Android 11+. На старых: один раз с ПК «adb tcpip 5555», затем «Подключиться»."
            return
        }
        if (Build.VERSION.SDK_INT >= 26) {
            app.getSystemService(android.app.NotificationManager::class.java)?.createNotificationChannel(
                android.app.NotificationChannel(CH, "Сопряжение adb", android.app.NotificationManager.IMPORTANCE_HIGH),
            )
        }
        port = -1
        notify(app, "Ищу службу сопряжения…", "Открой Параметры разработчика → Отладка по Wi-Fi → «Сопряжение по коду»", false)
        _state.value = "Жду: Отладка по Wi-Fi → «Сопряжение по коду»"
        discover(app)
    }

    private fun discover(app: Context) {
        val nsd = app.getSystemService(NsdManager::class.java) ?: return
        stopDiscovery(app)
        val l = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) {}
            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onServiceLost(service: NsdServiceInfo) {}
            override fun onServiceFound(service: NsdServiceInfo) {
                @Suppress("DEPRECATION")
                nsd.resolveService(service, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(s: NsdServiceInfo, errorCode: Int) {}
                    override fun onServiceResolved(s: NsdServiceInfo) {
                        port = s.port
                        io.github.sergmudrea.pkill.ActionLog.add("ADB", "найдена служба сопряжения, порт ${s.port}")
                        _state.value = "Нашёл сопряжение (порт ${s.port}). Введи код в уведомлении."
                        notify(app, "Введи код сопряжения", "6 цифр из окна «Сопряжение по коду»", true)
                    }
                })
            }
        }
        listener = l
        runCatching { nsd.discoverServices("_adb-tls-pairing._tcp", NsdManager.PROTOCOL_DNS_SD, l) }
    }

    private fun stopDiscovery(app: Context) {
        val l = listener ?: return
        runCatching { app.getSystemService(NsdManager::class.java)?.stopServiceDiscovery(l) }
        listener = null
    }

    private fun notify(app: Context, title: String, text: String, withInput: Boolean) {
        val b = NotificationCompat.Builder(app, CH)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(title)
            .setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
        if (withInput) {
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            val pi = PendingIntent.getBroadcast(app, 77, Intent(app, AdbPairReceiver::class.java), flags)
            val input = RemoteInput.Builder(KEY_CODE).setLabel("Код сопряжения").build()
            b.addAction(NotificationCompat.Action.Builder(0, "Ввести код", pi).addRemoteInput(input).build())
        }
        runCatching { NotificationManagerCompat.from(app).notify(NOTIF, b.build()) }
    }

    fun submit(ctx: Context, code: String) {
        val app = ctx.applicationContext
        val p = port
        if (p <= 0) {
            notify(app, "Служба сопряжения не найдена", "Открой «Сопряжение по коду» ещё раз", false)
            return
        }
        notify(app, "Сопрягаю…", "Код принят", false)
        scope.launch {
            val ok = runCatching {
                PkillAdbManager.get(app).pair("127.0.0.1", p, code.trim())
            }.onFailure { io.github.sergmudrea.pkill.ActionLog.error("ADB", "сопряжение не удалось", it) }.getOrDefault(false)
            io.github.sergmudrea.pkill.ActionLog.add("ADB", "сопряжение порт $p: ${if (ok) "успешно" else "не удалось"}")
            if (ok) {
                AdbBackend.markPaired()
                stopDiscovery(app)
                notify(app, "Сопряжено ✓", "Подключаюсь…", false)
                delay(1500)
                val connected = AdbBackend.connect()
                _state.value = if (connected) "Готово: встроенный adb подключён" else "Сопряжено. Нажми «Подключиться»."
                if (connected) ShellManager.adopt(AdbBackend)
                NotificationManagerCompat.from(app).cancel(NOTIF)
            } else {
                _state.value = "Код не подошёл. Открой «Сопряжение по коду» заново."
                notify(app, "Код не подошёл", "Открой «Сопряжение по коду» заново и введи новый код", true)
            }
        }
    }
}

class AdbPairReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        Graph.init(ctx)
        val code = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(AdbPairing.KEY_CODE)?.toString() ?: return
        AdbPairing.submit(ctx, code)
    }
}

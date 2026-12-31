package io.github.sergmudrea.pkill.shell

import io.github.sergmudrea.pkill.tr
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

    // ---- reconnecting without hammering: last known port first, then mDNS, with growing pauses
    @Volatile private var failures = 0
    @Volatile private var nextTry = 0L
    private val BACKOFF_S = longArrayOf(5, 15, 30, 60, 120, 300)
    private var watching = false

    private fun portFile() = File(Graph.storeDir(app), "adb.port")
    private fun lastPort(): Int = runCatching { portFile().readText().trim().toInt() }.getOrDefault(-1)

    /** Try right away on the next connect(): Wi-Fi came back, screen turned on, or the user asked. */
    fun resetBackoff() {
        nextTry = 0L
    }

    /** Wi-Fi coming back or the screen turning on are the moments a reconnect can succeed. */
    private fun watchNetwork() {
        if (watching) return
        watching = true
        runCatching {
            val cm = app.getSystemService(android.net.ConnectivityManager::class.java)
            val req = android.net.NetworkRequest.Builder()
                .addTransportType(android.net.NetworkCapabilities.TRANSPORT_WIFI).build()
            cm.registerNetworkCallback(req, object : android.net.ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: android.net.Network) = resetBackoff()
            })
        }
        runCatching {
            androidx.core.content.ContextCompat.registerReceiver(
                app,
                object : android.content.BroadcastReceiver() {
                    override fun onReceive(c: Context, i: Intent) = resetBackoff()
                },
                android.content.IntentFilter(Intent.ACTION_SCREEN_ON).apply { addAction(Intent.ACTION_USER_PRESENT) },
                androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        }
    }

    private fun tryPort(m: PkillAdbManager, port: Int): Boolean = runCatching {
        runCatching {
            m.javaClass.getMethod("setTimeout", Long::class.javaPrimitiveType, java.util.concurrent.TimeUnit::class.java)
                .invoke(m, 3L, java.util.concurrent.TimeUnit.SECONDS)
        }
        m.javaClass.getMethod("connect", String::class.java, Int::class.javaPrimitiveType)
            .invoke(m, "127.0.0.1", port) as Boolean
    }.getOrDefault(false)

    /**
     * Turns Wireless debugging on (if we hold WRITE_SECURE_SETTINGS) and connects. Blocking.
     * [force] skips the pause after failures (the user pressed "Connect").
     */
    @Synchronized
    fun connect(timeoutMs: Long = 8000, force: Boolean = false): Boolean {
        if (!::app.isInitialized) return false
        if (connected) return true
        watchNetwork()
        val now = System.currentTimeMillis()
        if (!force && now < nextTry) return false
        val m = PkillAdbManager.get(app)
        val lp = lastPort()
        var err: Throwable? = null
        // Local TCP mode first: it works without Wi-Fi (until reboot).
        val viaTcp = localTcpWanted && tryPort(m, LOCAL_PORT)
        connectedPort = if (viaTcp) LOCAL_PORT else -1
        if (!viaTcp) enableWirelessDebugging()
        connected = viaTcp || (lp > 0 && tryPort(m, lp)) ||
            runCatching { m.autoConnect(app, timeoutMs) }.onFailure { err = it }.getOrDefault(false)
        if (connected) {
            if (failures > 0) io.github.sergmudrea.pkill.ActionLog.add("ADB", tr("adb.031", failures))
            else io.github.sergmudrea.pkill.ActionLog.add("ADB", tr("audio.011"))
            failures = 0
            nextTry = 0L
            afterConnect()
            // Wanted local mode but came in over Wi-Fi (e.g. after a reboot): switch it back on.
            if (localTcpWanted && connectedPort != LOCAL_PORT && !reapplying) {
                reapplying = true
                thread(isDaemon = true) { runCatching { enableLocalTcp() }; reapplying = false }
            }
        } else {
            failures++
            nextTry = now + BACKOFF_S[(failures - 1).coerceAtMost(BACKOFF_S.size - 1)] * 1000
            // Log the first failure in full, then only a short note now and then.
            when {
                failures == 1 -> err?.let { io.github.sergmudrea.pkill.ActionLog.error("ADB", tr("adb.001"), it) }
                    ?: io.github.sergmudrea.pkill.ActionLog.add("ADB", tr("adb.002"))
                failures % 10 == 0 -> io.github.sergmudrea.pkill.ActionLog.add("ADB", tr("adb.030", failures))
            }
        }
        return connected
    }

    fun check(): Boolean = isPaired && connect()

    // ---- adb without Wi-Fi: like "adb tcpip 5555" from a PC, then we connect to ourselves on 127.0.0.1
    const val LOCAL_PORT = 5555
    @Volatile var connectedPort = -1
        private set
    @Volatile private var reapplying = false
    private fun tcpFile() = File(Graph.storeDir(app), "adb.tcp")
    val localTcpWanted: Boolean get() = ::app.isInitialized && tcpFile().exists()
    val localTcpActive: Boolean get() = connected && connectedPort == LOCAL_PORT

    /**
     * Restarts adbd listening on TCP port 5555 and reconnects over 127.0.0.1. Works until the phone
     * restarts, also with Wi-Fi off. Needs a working adb connection (Wi-Fi) to switch on.
     * USB debugging is switched on too, otherwise Android stops adbd as soon as Wi-Fi goes away.
     * Blocking; call off the main thread.
     */
    fun enableLocalTcp(): Boolean {
        if (!::app.isInitialized) return false
        if (!connect(force = true)) return false
        tcpFile().writeText(System.currentTimeMillis().toString())
        runCatching { Settings.Global.putInt(app.contentResolver, Settings.Global.ADB_ENABLED, 1) }
        if (connectedPort == LOCAL_PORT) return true
        val m = PkillAdbManager.get(app)
        runCatching { runToEnd("tcpip:$LOCAL_PORT", 5000) }
        connected = false
        runCatching { m.javaClass.getMethod("disconnect").invoke(m) }
        repeat(12) {
            Thread.sleep(1000)
            if (tryPort(m, LOCAL_PORT)) {
                synchronized(this) { connected = true; connectedPort = LOCAL_PORT }
                io.github.sergmudrea.pkill.ActionLog.add("ADB", tr("adb.tcp_on"))
                return true
            }
        }
        io.github.sergmudrea.pkill.ActionLog.add("ADB", tr("adb.tcp_fail"))
        return false
    }

    /** Back to normal Wireless debugging (adbd stops listening on 5555). */
    fun disableLocalTcp() {
        if (!::app.isInitialized) return
        runCatching { tcpFile().delete() }
        if (connected) runCatching { runToEnd("usb:", 5000) }
        connected = false
        connectedPort = -1
        runCatching { PkillAdbManager.get(app).let { it.javaClass.getMethod("disconnect").invoke(it) } }
        io.github.sergmudrea.pkill.ActionLog.add("ADB", tr("adb.tcp_off"))
    }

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
            val r = Shell.run(
                this,
                "pm grant $pkg android.permission.WRITE_SECURE_SETTINGS 2>/dev/null\n" +
                    "appops set $pkg GET_USAGE_STATS allow 2>/dev/null\n" +
                    "pm grant $pkg android.permission.POST_NOTIFICATIONS 2>/dev/null\n" +
                    "pm grant $pkg android.permission.BLUETOOTH_CONNECT 2>/dev/null\n" +
                    "appops set $pkg MANAGE_EXTERNAL_STORAGE allow 2>/dev/null\n" +
                    "echo PORT=$(getprop service.adb.tls.port)",
                10_000,
            )
            // Remember the port: next time we connect straight to it, without waiting for mDNS.
            Regex("PORT=(\\d+)").find(r.out)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }
                ?.let { portFile().writeText(it.toString()) }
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
            _state.value = tr("adb.003")
            return
        }
        if (Build.VERSION.SDK_INT >= 26) {
            app.getSystemService(android.app.NotificationManager::class.java)?.createNotificationChannel(
                android.app.NotificationChannel(CH, tr("adb.004"), android.app.NotificationManager.IMPORTANCE_HIGH),
            )
        }
        port = -1
        notify(app, tr("adb.005"), tr("adb.006"), false)
        _state.value = tr("adb.007")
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
                        io.github.sergmudrea.pkill.ActionLog.add("ADB", tr("adb.008", s.port))
                        _state.value = tr("adb.009", s.port)
                        notify(app, tr("adb.010"), tr("adb.011"), true)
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
            val input = RemoteInput.Builder(KEY_CODE).setLabel(tr("adb.012")).build()
            b.addAction(NotificationCompat.Action.Builder(0, tr("adb.013"), pi).addRemoteInput(input).build())
        }
        runCatching { NotificationManagerCompat.from(app).notify(NOTIF, b.build()) }
    }

    fun submit(ctx: Context, code: String) {
        val app = ctx.applicationContext
        val p = port
        if (p <= 0) {
            notify(app, tr("adb.014"), tr("adb.015"), false)
            return
        }
        notify(app, tr("adb.016"), tr("adb.017"), false)
        scope.launch {
            val ok = runCatching {
                PkillAdbManager.get(app).pair("127.0.0.1", p, code.trim())
            }.onFailure { io.github.sergmudrea.pkill.ActionLog.error("ADB", tr("adb.018"), it) }.getOrDefault(false)
            io.github.sergmudrea.pkill.ActionLog.add("ADB", tr("adb.021", p, if (ok) tr("adb.019") else tr("adb.020")))
            if (ok) {
                AdbBackend.markPaired()
                stopDiscovery(app)
                notify(app, tr("adb.022"), tr("adb.023"), false)
                delay(1500)
                val connected = AdbBackend.connect(force = true)
                _state.value = if (connected) tr("adb.024") else tr("adb.025")
                if (connected) ShellManager.adopt(AdbBackend)
                NotificationManagerCompat.from(app).cancel(NOTIF)
            } else {
                _state.value = tr("adb.026")
                notify(app, tr("adb.027"), tr("adb.028"), true)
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

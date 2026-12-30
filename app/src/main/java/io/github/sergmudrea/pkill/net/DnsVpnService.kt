package io.github.sergmudrea.pkill.net

import io.github.sergmudrea.pkill.tr
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.system.OsConstants
import android.util.Log
import io.github.sergmudrea.pkill.Graph
import io.github.sergmudrea.pkill.proc.NetParser
import io.github.sergmudrea.pkill.proc.StartEvent
import io.github.sergmudrea.pkill.rules.LoggedEvent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.concurrent.thread

data class DnsEntry(
    val time: Long,
    val uid: Int,
    val app: String,
    val domain: String,
    val qtype: String,
    val ips: List<String>,
)

/** In-memory DNS log (ring buffer) and IP → hostname map used to label connections. */
object DnsLog {
    private const val MAX = 300
    private val _items = MutableStateFlow<List<DnsEntry>>(emptyList())
    val items: StateFlow<List<DnsEntry>> = _items.asStateFlow()

    private val hosts = object : LinkedHashMap<String, String>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > 2000
    }
    private val lastLogged = HashMap<String, Long>()

    @Synchronized
    fun hostFor(ip: String): String? = hosts[ip]

    @Synchronized
    fun add(e: DnsEntry) {
        _items.update { (listOf(e) + it).take(MAX) }
        e.ips.forEach { hosts[it] = e.domain }
        // Journal: one line per app+domain per 10 minutes, so it is not flooded.
        val key = "${e.uid}|${e.domain}"
        val prev = lastLogged[key] ?: 0
        if (e.time - prev > 600_000) {
            lastLogged[key] = e.time
            if (lastLogged.size > 3000) lastLogged.clear()
            runCatching {
                Graph.events.add(
                    LoggedEvent(
                        StartEvent(e.time, 0, -1, e.uid, e.app, "dns",
                            "${e.domain} → ${e.ips.joinToString(", ").ifBlank { e.qtype }}", "dns"),
                        null, tr("owner.004"), tr("dns.001"),
                    ),
                )
            }
        }
    }

    @Synchronized
    fun clear() {
        _items.value = emptyList()
    }
}

/**
 * DNS-only local VPN: the VPN's DNS server is a fake address and only that address is routed
 * into the tunnel, so all other traffic keeps going directly to the network (nothing to break).
 * Each query is forwarded to the real DNS server through a protected socket; the app that sent
 * it is identified by getConnectionOwnerUid (Android 10+) or /proc/net/udp (Android 6–9).
 */
class DnsVpnService : VpnService() {
    private var tun: ParcelFileDescriptor? = null
    private var reader: Thread? = null
    private var pool: ExecutorService? = null
    @Volatile private var upstream: InetAddress = InetAddress.getByAddress(byteArrayOf(1, 1, 1, 1))

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Graph.init(this)
        if (intent?.action == ACTION_STOP) {
            stop()
            stopSelf()
            return START_NOT_STICKY
        }
        start()
        return START_STICKY
    }

    override fun onRevoke() {
        stop()
        super.onRevoke()
    }

    override fun onDestroy() {
        stop()
        super.onDestroy()
    }

    private fun start() {
        if (tun != null) return
        upstream = pickUpstream()
        val b = Builder()
            .setSession("android-pkill DNS")
            .addAddress(VPN_ADDR, 32)
            .addDnsServer(DNS_ADDR)
            .addRoute(DNS_ADDR, 32)
            .setBlocking(true)
        if (Build.VERSION.SDK_INT >= 29) b.setMetered(false)
        runCatching { b.addDisallowedApplication(packageName) }
        val fd = runCatching { b.establish() }.getOrNull()
        if (fd == null) {
            Log.w(TAG, "establish failed (not prepared or another VPN is active)")
            stopSelf()
            return
        }
        tun = fd
        pool = Executors.newFixedThreadPool(4)
        running.value = true
        reader = thread(name = "pkill-dns-vpn", isDaemon = true) { loop(fd) }
    }

    private fun stop() {
        running.value = false
        runCatching { tun?.close() }
        tun = null
        reader?.interrupt()
        reader = null
        pool?.shutdownNow()
        pool = null
    }

    private fun pickUpstream(): InetAddress {
        val cm = getSystemService(ConnectivityManager::class.java)
        val dns = runCatching { cm?.getLinkProperties(cm.activeNetwork)?.dnsServers }.getOrNull().orEmpty()
        return dns.firstOrNull { it is Inet4Address && !it.isLoopbackAddress } ?: upstream
    }

    private fun loop(fd: ParcelFileDescriptor) {
        val input = FileInputStream(fd.fileDescriptor)
        val out = FileOutputStream(fd.fileDescriptor)
        val buf = ByteArray(32767)
        while (!Thread.currentThread().isInterrupted) {
            val n = try {
                input.read(buf)
            } catch (e: Exception) {
                break
            }
            if (n < 0) break
            if (n == 0) continue
            val u = Ip4.parseUdp(buf, n) ?: continue
            if (u.dport != 53) continue
            val query = buf.copyOfRange(u.payloadOff, u.payloadOff + u.payloadLen)
            val p = pool ?: break
            runCatching { p.execute { forward(u, query, out) } }
        }
    }

    private fun forward(u: Ip4.Udp, query: ByteArray, out: FileOutputStream) {
        val q = DnsPacket.parseQuery(query, 0, query.size)
        val uid = ownerUid(u)
        try {
            DatagramSocket().use { s ->
                protect(s)
                s.soTimeout = 5000
                s.send(DatagramPacket(query, query.size, upstream, 53))
                val resp = ByteArray(4096)
                val dp = DatagramPacket(resp, resp.size)
                s.receive(dp)
                val reply = Ip4.buildUdp(u.dst, u.src, 53, u.sport, resp, dp.length)
                synchronized(out) { out.write(reply) }
                if (q != null) {
                    DnsLog.add(
                        DnsEntry(
                            System.currentTimeMillis(), uid, appName(uid), q.name,
                            DnsPacket.typeName(q.qtype), DnsPacket.parseAnswers(resp, 0, dp.length),
                        ),
                    )
                }
            }
        } catch (e: Exception) {
            Log.d(TAG, "dns forward failed: ${e.message}")
        }
    }

    private fun ownerUid(u: Ip4.Udp): Int {
        if (Build.VERSION.SDK_INT >= 29) {
            return runCatching {
                getSystemService(ConnectivityManager::class.java)!!.getConnectionOwnerUid(
                    OsConstants.IPPROTO_UDP,
                    InetSocketAddress(InetAddress.getByAddress(u.src), u.sport),
                    InetSocketAddress(InetAddress.getByAddress(u.dst), u.dport),
                )
            }.getOrDefault(-1)
        }
        // Android 6–9: /proc/net/udp is still readable by apps.
        return runCatching {
            listOf("udp", "udp6").asSequence().flatMap { f ->
                NetParser.parseProcNet(File("/proc/net/$f").readLines(), f).asSequence()
            }.firstOrNull { it.localPort == u.sport }?.uid
        }.getOrNull() ?: -1
    }

    private fun appName(uid: Int): String = appName(this, uid)

    companion object {
        const val ACTION_STOP = "io.github.sergmudrea.pkill.STOP_DNS_VPN"
        const val VPN_ADDR = "10.111.222.1"
        const val DNS_ADDR = "10.111.222.2"
        private const val TAG = "pkill-dns"
        val running = MutableStateFlow(false)

        fun appName(ctx: Context, uid: Int): String = when {
            uid < 0 -> tr("dns.002")
            uid == 0 -> "root"
            uid == 1000 -> "system"
            else -> runCatching { ctx.packageManager.getNameForUid(uid) }.getOrNull() ?: "uid $uid"
        }
    }
}

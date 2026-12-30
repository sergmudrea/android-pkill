package io.github.sergmudrea.pkill.net.capture

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.net.ConnectivityManager
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.system.OsConstants
import androidx.core.app.NotificationCompat
import io.github.sergmudrea.pkill.ActionLog
import io.github.sergmudrea.pkill.Graph
import io.github.sergmudrea.pkill.MainActivity
import io.github.sergmudrea.pkill.R
import io.github.sergmudrea.pkill.net.Ip4
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.nio.channels.DatagramChannel
import java.nio.channels.SelectionKey
import java.nio.channels.Selector
import java.nio.channels.SocketChannel
import java.util.Random
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.concurrent.thread

/**
 * Packet capture without root (own "Wireshark"): a local VPN receives the apps' IPv4 packets, records them,
 * and forwards them to the internet through ordinary protected sockets (a small user-space TCP/UDP relay).
 * Optionally only one app is routed through it. IPv6 and ICMP (ping) are not captured.
 */
class CaptureVpnService : VpnService() {

    private var tun: ParcelFileDescriptor? = null
    @Volatile private var running = false
    private var selector: Selector? = null
    private val inbox = ConcurrentLinkedQueue<ByteArray>()
    private lateinit var out: FileOutputStream
    private val rnd = Random()

    private val tcp = HashMap<String, TcpS>()
    private val udp = HashMap<String, UdpS>()

    private class TcpS(
        val key: String,
        val appIp: ByteArray, val appPort: Int,
        val srvIp: ByteArray, val srvPort: Int,
        val ch: SocketChannel,
    ) {
        var mySeq = 0L          // next sequence number we send to the app
        var ackedByApp = 0L     // highest ack received from the app
        var appNext = 0L        // next sequence number expected from the app
        var appWindow = 65535
        var mss = 1360
        var established = false
        var appFin = false
        var srvFin = false
        var outShut = false
        val toServer = ArrayDeque<ByteBuffer>()
        var last = System.currentTimeMillis()
        lateinit var sk: SelectionKey
    }

    private class UdpS(
        val key: String,
        val appIp: ByteArray, val appPort: Int,
        val srvIp: ByteArray, val srvPort: Int,
        val ch: DatagramChannel,
    ) {
        var last = System.currentTimeMillis()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Graph.init(this)
        if (intent?.action == ACTION_STOP) {
            stop()
            stopSelf()
            return START_NOT_STICKY
        }
        start(intent?.getStringExtra(EXTRA_APP))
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

    private fun upstreamDns(): InetAddress {
        val cm = getSystemService(ConnectivityManager::class.java)
        val dns = runCatching { cm?.getLinkProperties(cm.activeNetwork)?.dnsServers }.getOrNull().orEmpty()
        return dns.firstOrNull { it is Inet4Address && !it.isLoopbackAddress } ?: InetAddress.getByAddress(byteArrayOf(1, 1, 1, 1))
    }

    private fun start(app: String?) {
        if (running) return
        val b = Builder()
            .setSession("android-pkill: захват пакетов")
            .setMtu(MTU)
            .addAddress(ADDR, 32)
            .addRoute("0.0.0.0", 0)
            .addDnsServer(upstreamDns())
            .setBlocking(true)
        if (Build.VERSION.SDK_INT >= 29) b.setMetered(false)
        if (app != null) runCatching { b.addAllowedApplication(app) } else runCatching { b.addDisallowedApplication(packageName) }
        val fd = runCatching { b.establish() }.getOrNull()
        if (fd == null) {
            ActionLog.add("CAPTURE", "не удалось включить VPN (нет согласия или работает другой VPN)")
            stopSelf()
            return
        }
        tun = fd
        out = FileOutputStream(fd.fileDescriptor)
        selector = Selector.open()
        CaptureStore.begin(File(cacheDir, "capture.pcap"))
        target.value = app
        active.value = true
        running = true
        startForegroundNotice(app)
        ActionLog.add("CAPTURE", "захват запущен: ${app ?: "все приложения"}")
        thread(name = "cap-read", isDaemon = true) { readLoop(fd) }
        thread(name = "cap-net", isDaemon = true) { netLoop() }
    }

    private fun stop() {
        if (!running && tun == null) return
        running = false
        runCatching { selector?.wakeup() }
        runCatching { tun?.close() }
        tun = null
        tcp.values.toList().forEach { runCatching { it.ch.close() } }
        udp.values.toList().forEach { runCatching { it.ch.close() } }
        CaptureStore.end()
        active.value = false
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        ActionLog.add("CAPTURE", "захват остановлен: пакетов ${CaptureStore.totalPackets}")
    }

    private fun startForegroundNotice(app: String?) {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            nm?.createNotificationChannel(NotificationChannel(CH, "Захват пакетов", NotificationManager.IMPORTANCE_LOW))
        }
        val stopPi = PendingIntent.getService(
            this, 9, Intent(this, CaptureVpnService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE,
        )
        val openPi = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n: Notification = NotificationCompat.Builder(this, CH)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Идёт захват пакетов")
            .setContentText(app ?: "все приложения")
            .setOngoing(true)
            .setContentIntent(openPi)
            .addAction(0, "Остановить", stopPi)
            .build()
        runCatching {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIF, n, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIF, n)
            }
        }
    }

    // ------------------------------------------------------------------ tun → queue
    private fun readLoop(fd: ParcelFileDescriptor) {
        val input = FileInputStream(fd.fileDescriptor)
        val buf = ByteArray(MTU + 100)
        while (running) {
            val n = try { input.read(buf) } catch (_: Exception) { break }
            if (n < 0) break
            if (n == 0) continue
            inbox.add(buf.copyOf(n))
            selector?.wakeup()
        }
    }

    private fun toApp(p: ByteArray) {
        CaptureStore.record(p, p.size, up = false)
        runCatching { out.write(p) }
    }

    // ------------------------------------------------------------------ main loop
    private fun netLoop() {
        val sel = selector ?: return
        var lastSweep = System.currentTimeMillis()
        var lastFlush = lastSweep
        while (running) {
            try {
                while (true) {
                    val p = inbox.poll() ?: break
                    handleFromApp(p)
                }
                sel.select(200)
                val it = sel.selectedKeys().iterator()
                while (it.hasNext()) {
                    val k = it.next()
                    it.remove()
                    if (!k.isValid) continue
                    when (val a = k.attachment()) {
                        is TcpS -> onTcpKey(a, k)
                        is UdpS -> onUdpRead(a)
                    }
                }
                val now = System.currentTimeMillis()
                if (now - lastSweep > 10_000) { sweep(now); lastSweep = now }
                if (now - lastFlush > 2_000) { CaptureStore.flush(); lastFlush = now }
            } catch (e: Exception) {
                ActionLog.error("CAPTURE", "сбой цикла", e)
            }
        }
    }

    private fun sweep(now: Long) {
        udp.values.filter { now - it.last > 60_000 }.forEach { closeUdp(it) }
        tcp.values.filter { now - it.last > 300_000 || (it.appFin && it.srvFin && now - it.last > 5_000) }.forEach { closeTcp(it, rst = false) }
    }

    private fun owner(proto: Int, a: ByteArray, ap: Int, s: ByteArray, sp: Int): Int {
        if (Build.VERSION.SDK_INT < 29) return -1
        return runCatching {
            getSystemService(ConnectivityManager::class.java)!!.getConnectionOwnerUid(
                proto, InetSocketAddress(InetAddress.getByAddress(a), ap), InetSocketAddress(InetAddress.getByAddress(s), sp),
            )
        }.getOrDefault(-1)
    }

    private fun handleFromApp(p: ByteArray) {
        if (p.size < 20 || (p[0].toInt() shr 4) != 4) return
        val key = CaptureStore.record(p, p.size, up = true)
        when (p[9].toInt() and 0xff) {
            6 -> Tcp.parse(p, p.size)?.let { onTcpFromApp(it, p, key) }
            17 -> Ip4.parseUdp(p, p.size)?.let { onUdpFromApp(it, p, key) }
        }
    }

    // ------------------------------------------------------------------ UDP
    private fun onUdpFromApp(u: Ip4.Udp, p: ByteArray, flowKey: String?) {
        val key = "${u.src.contentToString()}:${u.sport}-${u.dst.contentToString()}:${u.dport}"
        var s = udp[key]
        if (s == null) {
            val ch = DatagramChannel.open()
            protect(ch.socket())
            ch.configureBlocking(false)
            runCatching { ch.connect(InetSocketAddress(InetAddress.getByAddress(u.dst), u.dport)) }
                .onFailure { runCatching { ch.close() }; return }
            s = UdpS(key, u.src, u.sport, u.dst, u.dport, ch)
            ch.register(selector!!, SelectionKey.OP_READ, s)
            udp[key] = s
            flowKey?.let { CaptureStore.setUid(it, owner(OsConstants.IPPROTO_UDP, u.src, u.sport, u.dst, u.dport)) }
        }
        s.last = System.currentTimeMillis()
        runCatching { s.ch.write(ByteBuffer.wrap(p, u.payloadOff, u.payloadLen)) }
    }

    private fun onUdpRead(s: UdpS) {
        val bb = ByteBuffer.allocate(MTU)
        val n = runCatching { s.ch.read(bb) }.getOrDefault(-1)
        if (n <= 0) return
        s.last = System.currentTimeMillis()
        toApp(Ip4.buildUdp(s.srvIp, s.appIp, s.srvPort, s.appPort, bb.array(), n))
    }

    private fun closeUdp(s: UdpS) {
        runCatching { s.ch.close() }
        udp.remove(s.key)
    }

    // ------------------------------------------------------------------ TCP
    private fun sendTcp(s: TcpS, flags: Int, data: ByteArray? = null, off: Int = 0, len: Int = 0, mss: Int = 0) {
        toApp(Tcp.build(s.srvIp, s.appIp, s.srvPort, s.appPort, s.mySeq, s.appNext, flags, 65535, data, off, len, mss))
    }

    private fun rstToApp(t: Tcp.Seg) {
        val seq = if (t.has(Tcp.ACK)) t.ack else 0L
        toApp(Tcp.build(t.dst, t.src, t.dport, t.sport, seq, t.seq + maxOf(1, t.payLen), Tcp.RST or Tcp.ACK, 0))
    }

    private fun onTcpFromApp(t: Tcp.Seg, p: ByteArray, flowKey: String?) {
        val key = "${t.src.contentToString()}:${t.sport}-${t.dst.contentToString()}:${t.dport}"
        val s = tcp[key]
        if (s == null) {
            if (t.has(Tcp.RST)) return
            if (!t.has(Tcp.SYN) || t.has(Tcp.ACK)) { rstToApp(t); return }
            val ch = SocketChannel.open()
            protect(ch.socket())
            ch.configureBlocking(false)
            val ns = TcpS(key, t.src, t.sport, t.dst, t.dport, ch)
            ns.mySeq = (rnd.nextInt().toLong() and 0x7fffffffL)
            ns.ackedByApp = ns.mySeq
            ns.appNext = (t.seq + 1) and 0xffffffffL
            ns.appWindow = t.window
            ns.mss = if (t.mss in 536..1460) t.mss else 1360
            try {
                ch.connect(InetSocketAddress(InetAddress.getByAddress(t.dst), t.dport))
                ns.sk = ch.register(selector!!, SelectionKey.OP_CONNECT, ns)
            } catch (e: Exception) {
                runCatching { ch.close() }
                rstToApp(t)
                return
            }
            tcp[key] = ns
            flowKey?.let { CaptureStore.setUid(it, owner(OsConstants.IPPROTO_TCP, t.src, t.sport, t.dst, t.dport)) }
            return
        }
        s.last = System.currentTimeMillis()
        if (t.has(Tcp.RST)) { closeTcp(s, rst = false); return }
        if (t.has(Tcp.SYN)) return // retransmitted SYN while connecting
        if (t.has(Tcp.ACK)) {
            s.ackedByApp = t.ack
            s.appWindow = t.window
            if (s.established && s.sk.isValid && !s.srvFin) s.sk.interestOps(s.sk.interestOps() or SelectionKey.OP_READ)
            if (s.appFin && s.srvFin && t.ack >= s.mySeq) { closeTcp(s, rst = false); return }
        }
        if (t.payLen > 0) {
            when {
                t.seq == s.appNext -> {
                    s.toServer.addLast(ByteBuffer.wrap(p.copyOfRange(t.payOff, t.payOff + t.payLen)))
                    s.appNext = (s.appNext + t.payLen) and 0xffffffffL
                    if (s.sk.isValid) s.sk.interestOps(s.sk.interestOps() or SelectionKey.OP_WRITE)
                    sendTcp(s, Tcp.ACK)
                }
                else -> sendTcp(s, Tcp.ACK) // duplicate or out of order: re-ACK what we have
            }
        }
        if (t.has(Tcp.FIN) && !s.appFin) {
            s.appFin = true
            s.appNext = (s.appNext + 1) and 0xffffffffL
            sendTcp(s, Tcp.ACK)
            if (s.toServer.isEmpty()) shutOut(s)
            if (s.srvFin) closeTcp(s, rst = false)
        }
    }

    private fun shutOut(s: TcpS) {
        if (s.outShut) return
        s.outShut = true
        runCatching { s.ch.socket().shutdownOutput() }
    }

    private fun onTcpKey(s: TcpS, k: SelectionKey) {
        try {
            if (k.isConnectable) {
                if (s.ch.finishConnect()) {
                    s.established = true
                    sendTcp(s, Tcp.SYN or Tcp.ACK, mss = 1360)
                    s.mySeq = (s.mySeq + 1) and 0xffffffffL
                    k.interestOps(SelectionKey.OP_READ or (if (s.toServer.isNotEmpty()) SelectionKey.OP_WRITE else 0))
                }
                return
            }
            if (k.isWritable) {
                while (s.toServer.isNotEmpty()) {
                    val b = s.toServer.first()
                    s.ch.write(b)
                    if (b.hasRemaining()) break
                    s.toServer.removeFirst()
                }
                if (s.toServer.isEmpty()) {
                    k.interestOps(k.interestOps() and SelectionKey.OP_WRITE.inv())
                    if (s.appFin) shutOut(s)
                }
            }
            if (k.isValid && k.isReadable) {
                val inFlight = (s.mySeq - s.ackedByApp + 0x100000000L) % 0x100000000L
                val room = minOf(s.appWindow.toLong(), 65535L) - inFlight
                if (room < s.mss) {
                    // app's window is full: stop reading until it ACKs
                    k.interestOps(k.interestOps() and SelectionKey.OP_READ.inv())
                    return
                }
                val bb = ByteBuffer.allocate(minOf(room, 16_384L).toInt())
                val n = s.ch.read(bb)
                if (n < 0) {
                    s.srvFin = true
                    sendTcp(s, Tcp.FIN or Tcp.ACK)
                    s.mySeq = (s.mySeq + 1) and 0xffffffffL
                    k.interestOps(k.interestOps() and SelectionKey.OP_READ.inv())
                    if (s.appFin) closeTcp(s, rst = false)
                    return
                }
                var off = 0
                val arr = bb.array()
                while (off < n) {
                    val len = minOf(s.mss, n - off)
                    sendTcp(s, Tcp.PSH or Tcp.ACK, arr, off, len)
                    s.mySeq = (s.mySeq + len) and 0xffffffffL
                    off += len
                }
                s.last = System.currentTimeMillis()
            }
        } catch (e: Exception) {
            closeTcp(s, rst = true)
        }
    }

    private fun closeTcp(s: TcpS, rst: Boolean) {
        if (rst) runCatching { sendTcp(s, Tcp.RST or Tcp.ACK) }
        runCatching { s.ch.close() }
        tcp.remove(s.key)
    }

    companion object {
        const val ACTION_STOP = "io.github.sergmudrea.pkill.STOP_CAPTURE"
        const val EXTRA_APP = "app"
        private const val ADDR = "10.120.0.1"
        private const val MTU = 1500
        private const val CH = "capture"
        private const val NOTIF = 5151
        val active = MutableStateFlow(false)
        val target = MutableStateFlow<String?>(null)
    }
}

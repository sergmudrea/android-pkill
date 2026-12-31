package io.github.sergmudrea.pkill.net.capture

import io.github.sergmudrea.pkill.tr
import io.github.sergmudrea.pkill.net.DnsLog
import io.github.sergmudrea.pkill.net.DnsPacket
import io.github.sergmudrea.pkill.net.Ip4
import io.github.sergmudrea.pkill.proc.NetParser
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** One connection: app ↔ remote host:port. */
class Flow(
    val key: String,
    val proto: String,
    val remoteIp: String,
    val remotePort: Int,
    val start: Long,
) {
    @Volatile var uid: Int = -1
    @Volatile var host: String? = null
    @Volatile var up: Long = 0
    @Volatile var down: Long = 0
    @Volatile var packets: Int = 0
    @Volatile var last: Long = start
    @Volatile var note: String? = null
}

class CapPacket(
    val time: Long,
    val flowKey: String,
    val up: Boolean,
    val len: Int,
    val info: String,
    /** Payload (application data), first bytes only. */
    val payload: ByteArray,
)

/**
 * In-memory view of the capture (bounded: 600 flows, 2000 packets with up to 512 payload bytes each,
 * about 1.5 MB) plus the full capture as a .pcap file (raw IP, opens in Wireshark), capped at 100 MB.
 */
object CaptureStore {
    private const val MAX_FLOWS = 600
    private const val MAX_PACKETS = 2000
    private const val SNAP = 512
    private const val PCAP_LIMIT = 100L * 1024 * 1024

    private val flows = LinkedHashMap<String, Flow>()
    private val packets = ArrayDeque<CapPacket>()
    private val names = HashMap<String, String>() // ip -> domain seen in DNS answers

    private val _version = MutableStateFlow(0L)
    /** Changes (throttled) whenever new data is recorded; the UI re-reads snapshots on change. */
    val version: StateFlow<Long> = _version.asStateFlow()

    @Volatile var totalPackets = 0L; private set
    @Volatile var totalBytes = 0L; private set
    private var lastEmit = 0L

    private var pcap: BufferedOutputStream? = null
    private var pcapBytes = 0L
    var pcapFile: File? = null
        private set

    @Synchronized
    fun begin(file: File) {
        flows.clear(); packets.clear(); names.clear()
        totalPackets = 0; totalBytes = 0
        runCatching { pcap?.close() }
        pcapFile = file
        pcap = BufferedOutputStream(FileOutputStream(file), 64 * 1024)
        // pcap global header, little endian, LINKTYPE_RAW (101): packets start with the IP header
        val h = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
        h.putInt(0xa1b2c3d4.toInt()); h.putShort(2); h.putShort(4); h.putInt(0); h.putInt(0); h.putInt(65535); h.putInt(101)
        pcap?.write(h.array())
        pcapBytes = 24
        bump(force = true)
    }

    @Synchronized
    fun end() {
        runCatching { pcap?.flush(); pcap?.close() }
        pcap = null
        bump(force = true)
    }

    @Synchronized
    fun flush() {
        runCatching { pcap?.flush() }
    }

    @Synchronized
    fun setUid(key: String, uid: Int) {
        flows[key]?.uid = uid
    }

    @Synchronized
    /** Domain seen for [ip] in DNS answers during the capture, if any. */
    fun nameOf(ip: String): String? = synchronized(this) { names[ip] }

    fun flowsSnapshot(): List<Flow> = flows.values.sortedByDescending { it.last }

    @Synchronized
    fun packetsOf(key: String): List<CapPacket> = packets.filter { it.flowKey == key }

    @Synchronized
    fun clear() {
        flows.clear(); packets.clear(); totalPackets = 0; totalBytes = 0
        bump(force = true)
    }

    private fun bump(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (force || now - lastEmit > 400) {
            lastEmit = now
            _version.value = now
        }
    }

    private fun writePcap(p: ByteArray, len: Int, now: Long) {
        val out = pcap ?: return
        if (pcapBytes > PCAP_LIMIT) return
        val h = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
        h.putInt((now / 1000).toInt()); h.putInt(((now % 1000) * 1000).toInt()); h.putInt(len); h.putInt(len)
        runCatching {
            out.write(h.array()); out.write(p, 0, len)
            pcapBytes += 16 + len
        }
    }

    /**
     * Records one IPv4 packet. [up] = from the app to the network. Returns the flow key.
     */
    @Synchronized
    fun record(p: ByteArray, len: Int, up: Boolean): String? {
        val now = System.currentTimeMillis()
        writePcap(p, len, now)
        totalPackets++
        totalBytes += len
        if (len < 20) return null
        val proto = p[9].toInt() and 0xff
        var info: String
        val key: String
        val remoteIp: String
        val remotePort: Int
        var payOff = 0
        var payLen = 0
        var host: String? = null
        when (proto) {
            6 -> {
                val t = Tcp.parse(p, len) ?: return null
                val app = if (up) t.src to t.sport else t.dst to t.dport
                val rem = if (up) t.dst to t.dport else t.src to t.sport
                remoteIp = NetParser.ipString(rem.first); remotePort = rem.second
                key = "TCP ${NetParser.ipString(app.first)}:${app.second} $remoteIp:$remotePort"
                payOff = t.payOff; payLen = t.payLen
                info = Tcp.flagsText(t.flags) + if (payLen > 0) tr("capstore.001", payLen) else ""
                if (up && payLen > 0) {
                    Sniff.tlsSni(p, payOff, payLen)?.let { host = it; info = "TLS ClientHello → $it" }
                        ?: Sniff.httpHost(p, payOff, payLen)?.let { host = it; info = "HTTP " + (Sniff.httpLine(p, payOff, payLen) ?: "") }
                } else if (!up && payLen > 0) {
                    Sniff.httpLine(p, payOff, payLen)?.let { info = "HTTP $it" }
                }
            }
            17 -> {
                val u = Ip4.parseUdp(p, len) ?: return null
                val app = if (up) u.src to u.sport else u.dst to u.dport
                val rem = if (up) u.dst to u.dport else u.src to u.sport
                remoteIp = NetParser.ipString(rem.first); remotePort = rem.second
                key = "UDP ${NetParser.ipString(app.first)}:${app.second} $remoteIp:$remotePort"
                payOff = u.payloadOff; payLen = u.payloadLen
                info = tr("capstore.002", payLen)
                if (remotePort == 53) {
                    if (up) {
                        DnsPacket.parseQuery(p, payOff, payLen)?.let { q -> info = tr("capstore.003", q.name, DnsPacket.typeName(q.qtype)); host = q.name }
                    } else {
                        val q = DnsPacket.parseQuery(p, payOff, payLen)
                        val ips = DnsPacket.parseAnswers(p, payOff, payLen)
                        if (q != null) ips.forEach { names[it] = q.name }
                        info = tr("capstore.004", q?.name ?: "?", ips.joinToString().ifBlank { "—" })
                    }
                } else if (remotePort == 443) {
                    info = tr("capstore.005", payLen)
                }
            }
            else -> return null
        }

        val f = flows.getOrPut(key) {
            if (flows.size >= MAX_FLOWS) flows.remove(flows.keys.first())
            Flow(key, if (proto == 6) "TCP" else "UDP", remoteIp, remotePort, now)
        }
        f.packets++
        f.last = now
        if (up) f.up += len else f.down += len
        if (host != null && f.host == null) f.host = host
        if (f.host == null) f.host = names[remoteIp] ?: DnsLog.hostFor(remoteIp)

        val snap = if (payLen > 0) p.copyOfRange(payOff, payOff + minOf(payLen, SNAP)) else ByteArray(0)
        if (packets.size >= MAX_PACKETS) packets.removeFirst()
        packets.addLast(CapPacket(now, key, up, len, info, snap))
        bump()
        return key
    }
}

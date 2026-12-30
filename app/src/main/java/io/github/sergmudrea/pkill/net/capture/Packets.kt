package io.github.sergmudrea.pkill.net.capture

import io.github.sergmudrea.pkill.tr
import io.github.sergmudrea.pkill.net.Ip4

/** IPv4 + TCP parsing/building for the capture VPN. Pure Kotlin, unit-tested. */
object Tcp {
    const val FIN = 0x01
    const val SYN = 0x02
    const val RST = 0x04
    const val PSH = 0x08
    const val ACK = 0x10

    class Seg(
        val src: ByteArray,
        val dst: ByteArray,
        val sport: Int,
        val dport: Int,
        val seq: Long,
        val ack: Long,
        val flags: Int,
        val window: Int,
        val mss: Int,
        val payOff: Int,
        val payLen: Int,
    ) {
        fun has(f: Int) = flags and f != 0
    }

    private fun u8(b: ByteArray, i: Int) = b[i].toInt() and 0xff
    private fun u16(b: ByteArray, i: Int) = (u8(b, i) shl 8) or u8(b, i + 1)
    private fun u32(b: ByteArray, i: Int): Long =
        (u8(b, i).toLong() shl 24) or (u8(b, i + 1).toLong() shl 16) or (u8(b, i + 2).toLong() shl 8) or u8(b, i + 3).toLong()

    fun parse(p: ByteArray, len: Int): Seg? {
        if (len < 40 || (u8(p, 0) shr 4) != 4 || u8(p, 9) != 6) return null
        val ihl = (u8(p, 0) and 0x0f) * 4
        val total = minOf(u16(p, 2), len)
        if (total < ihl + 20) return null
        val doff = (u8(p, ihl + 12) shr 4) * 4
        if (doff < 20 || ihl + doff > total) return null
        var mss = 0
        var o = ihl + 20
        while (o < ihl + doff) {
            val kind = u8(p, o)
            if (kind == 0) break
            if (kind == 1) { o++; continue }
            if (o + 1 >= ihl + doff) break
            val l = u8(p, o + 1)
            if (l < 2) break
            if (kind == 2 && l == 4 && o + 3 < ihl + doff) mss = u16(p, o + 2)
            o += l
        }
        return Seg(
            src = p.copyOfRange(12, 16), dst = p.copyOfRange(16, 20),
            sport = u16(p, ihl), dport = u16(p, ihl + 2),
            seq = u32(p, ihl + 4), ack = u32(p, ihl + 8),
            flags = u8(p, ihl + 13), window = u16(p, ihl + 14), mss = mss,
            payOff = ihl + doff, payLen = total - ihl - doff,
        )
    }

    private fun put32(b: ByteArray, i: Int, v: Long) {
        b[i] = (v shr 24).toByte(); b[i + 1] = (v shr 16).toByte(); b[i + 2] = (v shr 8).toByte(); b[i + 3] = v.toByte()
    }

    fun build(
        src: ByteArray, dst: ByteArray, sport: Int, dport: Int,
        seq: Long, ack: Long, flags: Int, window: Int,
        payload: ByteArray? = null, off: Int = 0, plen: Int = 0, mss: Int = 0,
    ): ByteArray {
        val opt = if (mss > 0) 4 else 0
        val tcpLen = 20 + opt + plen
        val total = 20 + tcpLen
        val p = ByteArray(total)
        p[0] = 0x45
        p[2] = (total shr 8).toByte(); p[3] = total.toByte()
        p[6] = 0x40
        p[8] = 64
        p[9] = 6
        System.arraycopy(src, 0, p, 12, 4)
        System.arraycopy(dst, 0, p, 16, 4)
        val ic = Ip4.checksum(p, 0, 20)
        p[10] = (ic shr 8).toByte(); p[11] = ic.toByte()
        val t = 20
        p[t] = (sport shr 8).toByte(); p[t + 1] = sport.toByte()
        p[t + 2] = (dport shr 8).toByte(); p[t + 3] = dport.toByte()
        put32(p, t + 4, seq and 0xffffffffL)
        put32(p, t + 8, ack and 0xffffffffL)
        p[t + 12] = (((20 + opt) / 4) shl 4).toByte()
        p[t + 13] = flags.toByte()
        p[t + 14] = (window shr 8).toByte(); p[t + 15] = window.toByte()
        if (mss > 0) {
            p[t + 20] = 2; p[t + 21] = 4; p[t + 22] = (mss shr 8).toByte(); p[t + 23] = mss.toByte()
        }
        if (plen > 0 && payload != null) System.arraycopy(payload, off, p, t + 20 + opt, plen)
        // pseudo header checksum
        val ps = ByteArray(12 + tcpLen)
        System.arraycopy(src, 0, ps, 0, 4)
        System.arraycopy(dst, 0, ps, 4, 4)
        ps[9] = 6
        ps[10] = (tcpLen shr 8).toByte(); ps[11] = tcpLen.toByte()
        System.arraycopy(p, t, ps, 12, tcpLen)
        val c = Ip4.checksum(ps, 0, ps.size)
        p[t + 16] = (c shr 8).toByte(); p[t + 17] = c.toByte()
        return p
    }

    fun flagsText(f: Int) = buildString {
        if (f and SYN != 0) append("SYN ")
        if (f and FIN != 0) append("FIN ")
        if (f and RST != 0) append("RST ")
        if (f and PSH != 0) append("PSH ")
        if (f and ACK != 0) append("ACK")
    }.trim()
}

/** What a payload tells about where the traffic goes. */
object Sniff {
    private fun u8(b: ByteArray, i: Int) = b[i].toInt() and 0xff
    private fun u16(b: ByteArray, i: Int) = (u8(b, i) shl 8) or u8(b, i + 1)

    /** Server name from a TLS ClientHello (the site of an HTTPS connection), or null. */
    fun tlsSni(b: ByteArray, off: Int, len: Int): String? {
        val end = off + len
        try {
            if (len < 43 || u8(b, off) != 0x16 || u8(b, off + 5) != 0x01) return null
            var p = off + 5 + 4 + 2 + 32 // record hdr, handshake hdr, version, random
            if (p >= end) return null
            p += 1 + u8(b, p) // session id
            if (p + 2 > end) return null
            p += 2 + u16(b, p) // cipher suites
            if (p + 1 > end) return null
            p += 1 + u8(b, p) // compression
            if (p + 2 > end) return null
            val extEnd = minOf(end, p + 2 + u16(b, p))
            p += 2
            while (p + 4 <= extEnd) {
                val type = u16(b, p)
                val l = u16(b, p + 2)
                p += 4
                if (type == 0 && p + 5 <= extEnd) {
                    val nameLen = u16(b, p + 3)
                    if (u8(b, p + 2) == 0 && p + 5 + nameLen <= extEnd) return String(b, p + 5, nameLen, Charsets.US_ASCII)
                    return null
                }
                p += l
            }
        } catch (_: IndexOutOfBoundsException) {
        }
        return null
    }

    private val METHODS = listOf("GET ", "POST ", "PUT ", "HEAD ", "DELETE ", "OPTIONS ", "PATCH ", "CONNECT ")

    /** "Host" of a plain-HTTP request, or null. */
    fun httpHost(b: ByteArray, off: Int, len: Int): String? {
        if (len < 16) return null
        val head = String(b, off, minOf(len, 2048), Charsets.ISO_8859_1)
        if (METHODS.none { head.startsWith(it) }) return null
        val i = head.indexOf("\r\nHost:", ignoreCase = true)
        if (i < 0) return null
        return head.substring(i + 7).substringBefore("\r\n").trim().substringBefore(':').ifBlank { null }
    }

    fun httpLine(b: ByteArray, off: Int, len: Int): String? {
        val head = String(b, off, minOf(len, 512), Charsets.ISO_8859_1)
        if (METHODS.none { head.startsWith(it) } && !head.startsWith("HTTP/")) return null
        return head.substringBefore("\r\n").take(120)
    }

    /** Classic hex dump: offset, 16 hex bytes, printable ASCII. */
    fun hexDump(b: ByteArray, max: Int = 1024): String = buildString {
        val n = minOf(b.size, max)
        var i = 0
        while (i < n) {
            append(String.format("%04x  ", i))
            val sb = StringBuilder()
            for (j in 0 until 16) {
                if (i + j < n) {
                    val v = b[i + j].toInt() and 0xff
                    append(String.format("%02x ", v))
                    sb.append(if (v in 0x20..0x7e) v.toChar() else '.')
                } else append("   ")
            }
            append(' ').append(sb).append('\n')
            i += 16
        }
        if (b.size > max) append(tr("packets.001", b.size - max))
    }
}

package io.github.sergmudrea.pkill.net

import io.github.sergmudrea.pkill.proc.NetParser

/** Minimal IPv4/UDP packet handling for the DNS VPN. Pure Kotlin, unit-tested. */
object Ip4 {
    class Udp(
        val src: ByteArray,
        val dst: ByteArray,
        val sport: Int,
        val dport: Int,
        val payloadOff: Int,
        val payloadLen: Int,
    )

    private fun u8(b: ByteArray, i: Int) = b[i].toInt() and 0xff
    private fun u16(b: ByteArray, i: Int) = (u8(b, i) shl 8) or u8(b, i + 1)

    fun parseUdp(p: ByteArray, len: Int): Udp? {
        if (len < 28 || (u8(p, 0) shr 4) != 4) return null
        val ihl = (u8(p, 0) and 0x0f) * 4
        if (ihl < 20 || u8(p, 9) != 17) return null
        val total = minOf(u16(p, 2), len)
        if (total < ihl + 8) return null
        val udpLen = u16(p, ihl + 4)
        val payloadLen = minOf(udpLen - 8, total - ihl - 8)
        if (payloadLen <= 0) return null
        return Udp(
            src = p.copyOfRange(12, 16), dst = p.copyOfRange(16, 20),
            sport = u16(p, ihl), dport = u16(p, ihl + 2),
            payloadOff = ihl + 8, payloadLen = payloadLen,
        )
    }

    fun checksum(b: ByteArray, off: Int, len: Int): Int {
        var sum = 0L
        var i = off
        while (i + 1 < off + len) {
            sum += u16(b, i)
            i += 2
        }
        if (i < off + len) sum += u8(b, i) shl 8
        while (sum shr 16 != 0L) sum = (sum and 0xffff) + (sum shr 16)
        return (sum.inv() and 0xffff).toInt()
    }

    /** IPv4 + UDP packet. UDP checksum 0 is valid ("not computed") over IPv4. */
    fun buildUdp(src: ByteArray, dst: ByteArray, sport: Int, dport: Int, payload: ByteArray, plen: Int): ByteArray {
        val total = 28 + plen
        val p = ByteArray(total)
        p[0] = 0x45
        p[2] = (total shr 8).toByte(); p[3] = total.toByte()
        p[6] = 0x40 // don't fragment
        p[8] = 64 // ttl
        p[9] = 17 // udp
        System.arraycopy(src, 0, p, 12, 4)
        System.arraycopy(dst, 0, p, 16, 4)
        val c = checksum(p, 0, 20)
        p[10] = (c shr 8).toByte(); p[11] = c.toByte()
        p[20] = (sport shr 8).toByte(); p[21] = sport.toByte()
        p[22] = (dport shr 8).toByte(); p[23] = dport.toByte()
        val ul = 8 + plen
        p[24] = (ul shr 8).toByte(); p[25] = ul.toByte()
        System.arraycopy(payload, 0, p, 28, plen)
        return p
    }
}

object DnsPacket {
    data class Query(val id: Int, val name: String, val qtype: Int)

    private fun u8(b: ByteArray, i: Int) = b[i].toInt() and 0xff
    private fun u16(b: ByteArray, i: Int) = (u8(b, i) shl 8) or u8(b, i + 1)

    /** Reads a (possibly compressed) name. Returns the name and the offset right after it. */
    fun readName(b: ByteArray, start: Int, end: Int): Pair<String, Int>? {
        val sb = StringBuilder()
        var pos = start
        var after = -1
        var jumps = 0
        while (pos < end) {
            val len = u8(b, pos)
            when {
                len == 0 -> {
                    if (after < 0) after = pos + 1
                    return sb.toString() to after
                }
                len and 0xc0 == 0xc0 -> {
                    if (pos + 1 >= end || ++jumps > 16) return null
                    if (after < 0) after = pos + 2
                    pos = ((len and 0x3f) shl 8) or u8(b, pos + 1)
                }
                else -> {
                    if (pos + 1 + len > end) return null
                    if (sb.isNotEmpty()) sb.append('.')
                    for (i in 1..len) {
                        val c = u8(b, pos + i)
                        sb.append(if (c in 0x21..0x7e) c.toChar() else '?')
                    }
                    pos += len + 1
                }
            }
        }
        return null
    }

    fun parseQuery(b: ByteArray, off: Int, len: Int): Query? {
        val end = off + len
        if (len < 17 || u16(b, off + 4) < 1) return null
        val (name, after) = readName(b, off + 12, end) ?: return null
        if (after + 2 > end) return null
        return Query(u16(b, off), name, u16(b, after))
    }

    /** A and AAAA addresses from a response. */
    fun parseAnswers(b: ByteArray, off: Int, len: Int): List<String> {
        val end = off + len
        if (len < 12) return emptyList()
        val qd = u16(b, off + 4)
        val an = u16(b, off + 6)
        var pos = off + 12
        repeat(qd) {
            val (_, after) = readName(b, pos, end) ?: return emptyList()
            pos = after + 4
        }
        val out = ArrayList<String>()
        repeat(an) {
            val (_, after) = readName(b, pos, end) ?: return out
            if (after + 10 > end) return out
            val type = u16(b, after)
            val rdlen = u16(b, after + 8)
            val rd = after + 10
            if (rd + rdlen > end) return out
            if ((type == 1 && rdlen == 4) || (type == 28 && rdlen == 16)) {
                out += NetParser.ipString(b.copyOfRange(rd, rd + rdlen))
            }
            pos = rd + rdlen
        }
        return out
    }

    fun typeName(t: Int) = when (t) {
        1 -> "A"; 28 -> "AAAA"; 5 -> "CNAME"; 65 -> "HTTPS"; 33 -> "SRV"; 16 -> "TXT"; 12 -> "PTR"; 15 -> "MX"
        else -> "type$t"
    }
}

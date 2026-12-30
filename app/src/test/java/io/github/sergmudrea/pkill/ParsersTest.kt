package io.github.sergmudrea.pkill

import io.github.sergmudrea.pkill.net.DnsPacket
import io.github.sergmudrea.pkill.net.capture.Sniff
import io.github.sergmudrea.pkill.net.capture.Tcp
import io.github.sergmudrea.pkill.net.Ip4
import io.github.sergmudrea.pkill.proc.EventParser
import io.github.sergmudrea.pkill.proc.Flag
import io.github.sergmudrea.pkill.proc.Names
import io.github.sergmudrea.pkill.proc.NetParser
import io.github.sergmudrea.pkill.proc.ProcKind
import io.github.sergmudrea.pkill.proc.ProcParser
import io.github.sergmudrea.pkill.rules.Decider
import io.github.sergmudrea.pkill.rules.Policy
import io.github.sergmudrea.pkill.rules.Rule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ParsersTest {

    private val i18nDir = java.io.File("src/main/assets/i18n")

    @org.junit.Before
    fun texts() {
        I18n.initFromFiles(java.io.File(i18nDir, "en.json"))
    }

    @Test
    fun translationsHaveSameKeysAndPlaceholders() {
        val en = I18n.parse(java.io.File(i18nDir, "en.json").readText())
        val ph = Regex("(?<!\\{)\\{(\\d+)}")
        i18nDir.listFiles { f -> f.name.endsWith(".json") }!!.forEach { f ->
            val other = I18n.parse(f.readText())
            assertEquals("keys of ${f.name}", en.keys.filter { !it.startsWith("_") }.toSet(), other.keys.filter { !it.startsWith("_") }.toSet())
            en.forEach { (k, v) ->
                if (k.startsWith("_")) return@forEach
                assertEquals("placeholders of $k in ${f.name}", ph.findAll(v).map { it.value }.toSortedSet(), ph.findAll(other[k]!!).map { it.value }.toSortedSet())
            }
        }
    }

    @Test
    fun formatsPlaceholders() {
        assertEquals("a 1 b x", I18n.format("a {0} b {1}", arrayOf(1, "x")))
        assertEquals("{literal} 5", I18n.format("{{literal}} {0}", arrayOf(5)))
        assertEquals("no args", I18n.format("no args", arrayOf()))
        assertEquals("screen off", tr("events.001"))
        assertEquals("missing.key", tr("missing.key"))
    }

    @Test
    fun russianFallsBackToEnglish() {
        I18n.initFromFiles(java.io.File(i18nDir, "en.json"), java.io.File(i18nDir, "ru.json"))
        assertEquals("экран выключен", tr("events.001"))
        assertEquals("ru", I18n.code)
        I18n.initFromFiles(java.io.File(i18nDir, "en.json"))
    }

    private val scanOutput = """
        @@PS
          PID  PPID   UID S    RSS COMM
            1     0     0 S   9000 init
            2     0     0 S      0 kthreadd
           45     2     0 I      0 kworker/0:1H
          600     1     0 S 120000 main
          610     1     0 S  90000 main
         1500   600  1000 S 300000 system_server
         4321   600 10123 S 210000 com.example.app
         4400   600 10123 S  60000 ample.app:push
         5000     1 10200 S 512000 xmrig
         5100  4321     0 S   2000 sh
         6000     1     0 S   3000 hidden_d
        @@ARGS
          PID ARGS
            1 /system/bin/init second_stage
            2 [kthreadd]
           45 [kworker/0:1H]
          600 zygote64
          610 zygote
         1500 system_server
         4321 com.example.app
         4400 com.example.app:push
         5000 /data/local/tmp/xmrig -o pool
         5100 sh
         6000 /system/bin/logd
        @@LRU
          #0: fg     TOP  LCMN 4321:com.example.app/u0a123 act:activities|recents
          #1: svc    SVC  ---- 4400:com.example.app:push/u0a123
        @@EV
        1735512345.123  1000  1500  1520 I am_proc_start: [0,4400,10123,com.example.app:push,service,{com.example.app/.PushService}]
        @@END
    """.trimIndent()

    @Test
    fun sectionsAndPs() {
        val s = ProcParser.sections(scanOutput)
        val rows = ProcParser.parsePs(s["PS"]!!)
        assertEquals(11, rows.size)
        assertEquals(10123, rows.first { it.pid == 4321 }.uid)
        assertEquals("kworker/0:1H", rows.first { it.pid == 45 }.comm)
        assertEquals(512000L, rows.first { it.pid == 5000 }.rssKb)
        // 5-column form (no RSS) is still accepted
        assertEquals("a b", ProcParser.parsePs(listOf("7 1 0 S a b")).single().comm)
        val args = ProcParser.parseArgs(s["ARGS"]!!)
        assertEquals("/data/local/tmp/xmrig -o pool", args[5000])
    }

    @Test
    fun classification() {
        val s = ProcParser.sections(scanOutput)
        val procs = ProcParser.build(
            ProcParser.parsePs(s["PS"]!!),
            ProcParser.parseArgs(s["ARGS"]!!),
            ProcParser.parseLru(s["LRU"]!!),
            exe = mapOf(5000 to "/data/local/tmp/xmrig", 6000 to "/memfd:x (deleted)"),
            hidden = setOf(6000),
        ).associateBy { it.pid }

        assertEquals(ProcKind.KERNEL, procs[2]!!.kind)
        assertEquals(ProcKind.KERNEL, procs[45]!!.kind)
        assertEquals(ProcKind.NATIVE, procs[1]!!.kind)
        assertEquals(ProcKind.SYSTEM_APP, procs[1500]!!.kind)

        val app = procs[4321]!!
        assertEquals(ProcKind.APP, app.kind)
        assertEquals("com.example.app", app.pkg)
        assertTrue(app.foreground)
        assertFalse(Flag.BACKGROUND in app.flags)

        val push = procs[4400]!!
        assertEquals("com.example.app:push", push.name)
        assertEquals("com.example.app", push.ruleKey)
        assertTrue(Flag.BACKGROUND in push.flags)

        val miner = procs[5000]!!
        assertTrue(Flag.EXE_IN_WRITABLE in miner.flags)
        assertTrue(Flag.ORPHAN_APP in miner.flags)
        assertTrue(miner.suspicious)

        assertTrue(Flag.ROOT_FROM_APP in procs[5100]!!.flags)

        val hidden = procs[6000]!!
        assertTrue(Flag.HIDDEN_FROM_LIST in hidden.flags)
        assertTrue(Flag.FILELESS in hidden.flags)
        assertTrue(Flag.EXE_DELETED in hidden.flags)
        assertTrue(Flag.NAME_MISMATCH in hidden.flags)
    }

    @Test
    fun chain() {
        val s = ProcParser.sections(scanOutput)
        val procs = ProcParser.build(
            ProcParser.parsePs(s["PS"]!!), ProcParser.parseArgs(s["ARGS"]!!), emptyMap(), emptyMap(), emptySet(),
        ).associateBy { it.pid }
        val c = ProcParser.chain(5100, procs).map { it.first }
        assertEquals(listOf(1, 600, 4321, 5100), c)
    }

    @Test
    fun eventParser() {
        val e = EventParser.parse(
            "1735512345.123  1000  1500  1520 I am_proc_start: [0,4400,10123,com.example.app:push,service,{com.example.app/.PushService}]",
        )
        assertNotNull(e)
        e!!
        assertEquals(1735512345123L, e.timeMs)
        assertEquals(4400, e.pid)
        assertEquals(10123, e.uid)
        assertEquals("com.example.app:push", e.process)
        assertEquals("service", e.type)
        assertEquals("com.example.app/.PushService", e.component)
        assertEquals("com.example.app", e.pkg)

        val withSpaces = EventParser.parse(
            "1735512345.9 1000 1500 1520 I am_proc_start: [0,77,10050,com.a,content provider,{com.a/com.a.Prov}]",
        )
        assertEquals("content provider", withSpaces!!.type)
        assertEquals(900, withSpaces.timeMs % 1000)
        assertNull(EventParser.parse("--------- beginning of events"))
    }

    @Test
    fun statusAndStatusRows() {
        val row = ProcParser.parseStatus(
            777,
            listOf("Name:\tevil", "State:\tS (sleeping)", "Tgid:\t777", "PPid:\t1", "Uid:\t0\t0\t0\t0"),
        )!!
        assertEquals("evil", row.comm)
        assertEquals(1, row.ppid)
        assertEquals(0, row.uid)
        assertEquals("S", row.state)
    }

    @Test
    fun boundClientsAndBroadcasts() {
        val svc = listOf(
            "  * ServiceRecord{a1 u0 com.example.app/.PushService}",
            "    app=ProcessRecord{b2 4400:com.example.app:push/u0a123}",
            "    * Client AppBindRecord{c3 ProcessRecord{d4 3000:com.google.android.gms.persistent/u0a50}}",
        )
        assertEquals(listOf("com.google.android.gms.persistent (pid 3000)"), ProcParser.boundClients(svc, 4400))

        val bc = listOf(
            "  Historical Broadcast background #0:",
            "    BroadcastRecord{e5 u0 android.intent.action.BOOT_COMPLETED} to user 0",
            "    caller=android null pid=1500 uid=1000",
            "    Receiver #0: ResolveInfo{f6 com.example.app/.BootReceiver}",
            "    BroadcastRecord{g7 u0 android.intent.action.SCREEN_ON} to user 0",
            "    caller=android null pid=1500 uid=1000",
            "    Receiver #0: ResolveInfo{h8 com.other/.R}",
        )
        assertEquals(
            listOf("android.intent.action.BOOT_COMPLETED ← android"),
            ProcParser.broadcastsFor(bc, "com.example.app"),
        )
    }

    @Test
    fun safeNamesBlockInjection() {
        assertTrue(Names.safe("com.example.app:push"))
        assertTrue(Names.safe("xmrig"))
        assertFalse(Names.safe("com.foo; reboot"))
        assertFalse(Names.safe("\$(id)"))
        assertFalse(Names.safe("a b"))
        assertFalse(Names.safe(""))
    }

    @Test
    fun decider() {
        val rules = mapOf(
            "com.bad" to Rule("com.bad", Policy.DENY),
            "com.mixed:push" to Rule("com.mixed:push", Policy.ASK),
            "com.mixed" to Rule("com.mixed", Policy.ALLOW),
        )
        fun d(p: String, uid: Int = 10100, def: Policy = Policy.ALLOW, prot: Set<String> = emptySet(), tmp: Set<String> = emptySet()) =
            Decider.decide(p, uid, rules, def, true, prot, tmp).policy

        assertEquals(Policy.DENY, d("com.bad"))
        assertEquals(Policy.DENY, d("com.bad:sync"))
        assertEquals(Policy.ASK, d("com.mixed:push"))
        assertEquals(Policy.ALLOW, d("com.mixed:other"))
        assertEquals(Policy.ASK, d("com.unknown", def = Policy.ASK))
        assertEquals(Policy.ALLOW, d("com.android.something", uid = 1000, def = Policy.DENY))
        assertEquals(Policy.ALLOW, d("com.bad", prot = setOf("com.bad")))
        assertEquals(Policy.ALLOW, d("com.bad", tmp = setOf("com.bad")))
    }

    @Test
    fun procNet() {
        val tcp = listOf(
            "  sl  local_address rem_address   st tx_queue rx_queue tr tm->when retrnsmt   uid  timeout inode",
            "   0: 0100007F:13AD 00000000:0000 0A 00000000:00000000 00:00000000 00000000  2000        0 12345 1 0",
            "   1: 0F02000A:C350 2EFB1A8E:01BB 01 00000000:00000000 00:00000000 00000000 10123        0 777 1 0",
        )
        val c = NetParser.parseProcNet(tcp, "tcp")
        assertEquals(2, c.size)
        assertEquals("127.0.0.1", c[0].localIp)
        assertEquals(5037, c[0].localPort)
        assertEquals("LISTEN", c[0].state)
        assertFalse(c[0].isRemote)
        assertEquals("10.0.2.15", c[1].localIp)
        assertEquals("142.26.251.46", c[1].remoteIp)
        assertEquals(443, c[1].remotePort)
        assertEquals("ESTABLISHED", c[1].state)
        assertEquals(10123, c[1].uid)
        assertTrue(c[1].isRemote)

        val v6 = NetParser.parseProcNet(
            listOf(
                "   0: 00000000000000000000000001000000:1F90 0000000000000000FFFF00002EFB1A8E:01BB 01 0:0 0:0 0 10050 0 99 1",
                "   1: 00000000000000000000000000000000:0035 B80D0120000000000000000001000000:0050 06 0:0 0:0 0 1000 0 98 1",
            ),
            "tcp6",
        )
        assertEquals("::1", v6[0].localIp)
        assertEquals("142.26.251.46", v6[0].remoteIp)   // v4-mapped
        assertEquals("2001:db8::1", v6[1].remoteIp)
        assertEquals("TIME_WAIT", v6[1].state)
    }

    @Test
    fun ipv6Format() {
        val b = ByteArray(16).also { it[0] = 0x20; it[1] = 0x01; it[2] = 0x0d; it[3] = 0xb8.toByte(); it[15] = 1 }
        assertEquals("2001:db8::1", NetParser.ipString(b))
        assertEquals("::", NetParser.ipString(ByteArray(16)))
    }

    @Test
    fun fdMapAndTraffic() {
        val fd = NetParser.parseFdMap(
            listOf(
                "/proc/4321/fd/:",
                "lrwx------ 1 u0_a123 u0_a123 64 2026-12-30 01:00 45 -> socket:[777]",
                "/proc/5000/fd/:",
                "lrwx------ 1 u0_a200 u0_a200 64 2026-12-30 01:00 3 -> socket:[888]",
            ),
        )
        assertEquals(mapOf(777L to 4321, 888L to 5000), fd)

        val q = NetParser.parseQtaguid(
            listOf(
                "idx iface acct_tag_hex uid_tag_int cnt_set rx_bytes rx_packets tx_bytes tx_packets",
                "2 wlan0 0x0 10123 0 1000 10 500 5",
                "3 wlan0 0x0 10123 1 2000 20 700 7",
                "4 wlan0 0x2a00000000 10123 0 99999 1 99999 1",
            ),
        )
        assertEquals(3000L, q[10123]!!.rxBytes)
        assertEquals(1200L, q[10123]!!.txBytes)

        val ns = NetParser.parseNetstats(
            listOf(
                "Dev stats:",
                "  ident=[] uid=-1 set=ALL tag=0x0",
                "      st=1 rb=999 rp=1 tb=999 tp=1 op=0",
                "UID stats:",
                "  ident=[{type=WIFI}] uid=10123 set=DEFAULT tag=0x0",
                "      st=1735500000 rb=100 rp=1 tb=50 tp=1 op=0",
                "      st=1735507200 rb=200 rp=2 tb=25 tp=1 op=0",
                "  ident=[{type=WIFI}] uid=10999 set=DEFAULT tag=0x0",
                "      st=1735500000 rb=5000 rp=1 tb=5000 tp=1 op=0",
                "UID tag stats:",
                "  ident=[{type=WIFI}] uid=10123 set=DEFAULT tag=0x1",
                "      st=1735500000 rb=77777 rp=1 tb=1 tp=1 op=0",
            ),
            10123,
        )!!
        assertEquals(300L, ns.rxBytes)
        assertEquals(75L, ns.txBytes)
    }

    @Test
    fun genericEvents() {
        val died = EventParser.parseAny("1735512345.100 1000 1500 1600 I am_proc_died: [0,4400,com.example.app:push,900,19]")!!
        assertEquals("am_proc_died", died.tag)
        assertEquals(4400, died.pid)
        assertEquals("com.example.app:push", died.process)

        val resume = EventParser.parseAny("1735512345.100 1000 1500 1600 I wm_on_resume_called: [123456,com.example.app.MainActivity,RESUME_ACTIVITY]")!!
        assertEquals("wm_on_resume_called", resume.tag)

        val screen = EventParser.parseAny("1735512345.100 1000 1500 1600 I screen_toggled: 0")!!
        assertEquals("screen", screen.process)
        assertEquals("screen off", screen.component)

        // Android 6 `-v time` format
        val old = EventParser.parseAny("12-30 01:02:03.456 I/am_proc_start( 1500): [0,4400,10123,com.example.app,service,{com.example.app/.S}]")!!
        assertEquals("am_proc_start", old.tag)
        assertEquals(4400, old.pid)
        assertEquals("service", old.type)
        assertNotNull(EventParser.parse("12-30 01:02:03.456 I/am_proc_start( 1500): [0,4400,10123,com.example.app,service,{com.example.app/.S}]"))
        assertNull(EventParser.parse("1735512345.100 1000 1500 1600 I screen_toggled: 1"))
    }

    private fun hex(s: String) = s.replace(" ", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test
    fun dnsQueryAndAnswer() {
        // query id=0x1234, 1 question: example.com A IN
        val q = hex("1234 0100 0001 0000 0000 0000 07 6578616d706c65 03 636f6d 00 0001 0001")
        val parsed = DnsPacket.parseQuery(q, 0, q.size)!!
        assertEquals(0x1234, parsed.id)
        assertEquals("example.com", parsed.name)
        assertEquals("A", DnsPacket.typeName(parsed.qtype))

        // response: same question + 1 answer with a compression pointer to offset 12
        val r = hex(
            "1234 8180 0001 0001 0000 0000 07 6578616d706c65 03 636f6d 00 0001 0001" +
                "c00c 0001 0001 00000e10 0004 5db8d822",
        )
        assertEquals(listOf("93.184.216.34"), DnsPacket.parseAnswers(r, 0, r.size))
    }

    @Test
    fun ipv4UdpRoundTrip() {
        val payload = byteArrayOf(1, 2, 3, 4, 5)
        val p = Ip4.buildUdp(byteArrayOf(10, 0, 0, 2), byteArrayOf(10, 111, 222.toByte(), 2), 40000, 53, payload, payload.size)
        assertEquals(0, Ip4.checksum(p, 0, 20)) // valid header checksum sums to zero
        val u = Ip4.parseUdp(p, p.size)!!
        assertEquals(40000, u.sport)
        assertEquals(53, u.dport)
        assertEquals(5, u.payloadLen)
        assertEquals(3, p[u.payloadOff + 2].toInt())
    }

    @Test
    fun tcpRoundTrip() {
        val data = "hello".toByteArray()
        val p = Tcp.build(
            byteArrayOf(10, 0, 0, 2), byteArrayOf(93.toByte(), 184.toByte(), 216.toByte(), 34),
            40000, 443, 0xfffffff0L, 12345L, Tcp.PSH or Tcp.ACK, 65535, data, 0, data.size, mss = 1360,
        )
        assertEquals(0, Ip4.checksum(p, 0, 20))
        // TCP checksum over pseudo header must verify to zero
        val tcpLen = p.size - 20
        val ps = ByteArray(12 + tcpLen)
        System.arraycopy(p, 12, ps, 0, 8); ps[9] = 6; ps[10] = (tcpLen shr 8).toByte(); ps[11] = tcpLen.toByte()
        System.arraycopy(p, 20, ps, 12, tcpLen)
        assertEquals(0, Ip4.checksum(ps, 0, ps.size))
        val t = Tcp.parse(p, p.size)!!
        assertEquals(40000, t.sport)
        assertEquals(443, t.dport)
        assertEquals(0xfffffff0L, t.seq)
        assertEquals(12345L, t.ack)
        assertEquals(1360, t.mss)
        assertTrue(t.has(Tcp.PSH) && t.has(Tcp.ACK))
        assertEquals("hello", String(p, t.payOff, t.payLen))
    }

    @Test
    fun tlsSniAndHttpHost() {
        // minimal ClientHello with only the server_name extension for "example.com"
        val name = "example.com".toByteArray()
        val sniExt = byteArrayOf(0, 0) + be16(name.size + 5) + be16(name.size + 3) + byteArrayOf(0) + be16(name.size) + name
        val body = byteArrayOf(3, 3) + ByteArray(32) + byteArrayOf(0) + be16(2) + byteArrayOf(0x13, 0x01) +
            byteArrayOf(1, 0) + be16(sniExt.size) + sniExt
        val hs = byteArrayOf(1) + byteArrayOf(0) + be16(body.size) + body
        val rec = byteArrayOf(0x16, 3, 1) + be16(hs.size) + hs
        assertEquals("example.com", Sniff.tlsSni(rec, 0, rec.size))
        assertNull(Sniff.tlsSni(ByteArray(60), 0, 60))

        val http = "GET /a HTTP/1.1\r\nHost: api.test.org:8080\r\nUser-Agent: x\r\n\r\n".toByteArray()
        assertEquals("api.test.org", Sniff.httpHost(http, 0, http.size))
        assertTrue(Sniff.hexDump(byteArrayOf(0x41, 0x42)).contains("41 42"))
    }

    private fun be16(v: Int) = byteArrayOf((v shr 8).toByte(), v.toByte())

    @Test
    fun taskManagerParsers() {
        val users = io.github.sergmudrea.pkill.perf.TaskData.parseUsers(
            listOf("Users:", "\tUserInfo{0:Owner:c13} running", "\tUserInfo{150:Secure Folder:10001030}"),
        )
        assertEquals(2, users.size)
        assertEquals("Owner", users[0].name)
        assertTrue(users[0].running)
        assertEquals(150, users[1].id)

        val svc = io.github.sergmudrea.pkill.perf.TaskData.parseServices(
            listOf(
                "  * ServiceRecord{a1b2 u0 ru.nspk.mirpay/.nfc.HceService}",
                "    app=ProcessRecord{c3d4 12345:ru.nspk.mirpay/u0a321}",
                "    isForeground=false foregroundId=0",
                "  * ServiceRecord{e5f6 u0 com.spotify.music/com.spotify.music.Player}",
                "    app=ProcessRecord{a7b8 2222:com.spotify.music/u0a100}",
                "    isForeground=true foregroundId=5",
                "    startRequested=true delayedStop=false",
            ),
            listOf("[init.svc.adbd]: [running]", "[init.svc.bootanim]: [stopped]"),
        )
        val nfc = svc.first { it.pkg == "ru.nspk.mirpay" }
        assertEquals(12345, nfc.pid)
        assertEquals("ru.nspk.mirpay/.nfc.HceService", nfc.name)
        val music = svc.first { it.pkg == "com.spotify.music" }
        assertTrue(music.foreground)
        assertTrue(music.started)
        assertEquals("com.spotify.music/.Player", music.name)
        assertEquals("running", svc.first { it.name == "adbd" }.state)
        assertTrue(svc.first { it.name == "bootanim" }.native)

        val mem = io.github.sergmudrea.pkill.perf.PerfSampler.parseMeminfo("MemTotal:  7654321 kB\nMemAvailable: 1234 kB\n")
        assertEquals(7654321L, mem["MemTotal"])
        assertEquals(1234L, mem["MemAvailable"])
        assertEquals("u0_a123", io.github.sergmudrea.pkill.ui.userName(10123))
        assertEquals("system", io.github.sergmudrea.pkill.ui.userName(1000))
    }

    @Test
    fun cpuPerProcess() {
        val prev = ProcParser.parseCpu(listOf("100 500", "200 1000", "bad line"))
        val now = ProcParser.parseCpu(listOf("100 700", "200 1000", "300 50"))
        // 2 s, 4 cores: 200 ticks = 2 s of one core = 25 % of the whole CPU
        val pct = ProcParser.cpuPercent(prev, now, 2.0, 4)
        assertEquals(25f, pct[100]!!, 0.01f)
        assertEquals(0f, pct[200]!!, 0.01f)
        assertNull(pct[300])
        assertEquals(1234.5, ProcParser.parseUptime(listOf("1234.5 999.0"))!!, 0.001)
    }
}

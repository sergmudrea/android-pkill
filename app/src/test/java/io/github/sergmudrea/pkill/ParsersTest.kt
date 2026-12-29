package io.github.sergmudrea.pkill

import io.github.sergmudrea.pkill.proc.EventParser
import io.github.sergmudrea.pkill.proc.Flag
import io.github.sergmudrea.pkill.proc.Names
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

    private val scanOutput = """
        @@PS
          PID  PPID   UID S COMM
            1     0     0 S init
            2     0     0 S kthreadd
           45     2     0 I kworker/0:1H
          600     1     0 S main
          610     1     0 S main
         1500   600  1000 S system_server
         4321   600 10123 S com.example.app
         4400   600 10123 S ample.app:push
         5000     1 10200 S xmrig
         5100  4321     0 S sh
         6000     1     0 S hidden_d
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
}

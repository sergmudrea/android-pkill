package io.github.sergmudrea.pkill.net

import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.ParcelFileDescriptor
import io.github.sergmudrea.pkill.ActionLog
import io.github.sergmudrea.pkill.Graph
import io.github.sergmudrea.pkill.tr
import java.io.FileInputStream
import kotlin.concurrent.thread

/**
 * "No internet" for chosen apps, without root (the NetGuard / PCAPdroid firewall idea):
 * a local VPN that only the blocked apps are routed into, and whose packets are simply dropped.
 * Other apps do not pass through it at all, so their speed and battery are untouched.
 * Android allows one VPN at a time: the DNS log and the packet capture stop it, and the other way round.
 */
class FirewallVpnService : VpnService() {
    @Volatile private var tun: ParcelFileDescriptor? = null
    @Volatile private var running = false

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopTun()
            stopSelf()
            return START_NOT_STICKY
        }
        restart()
        return START_STICKY
    }

    private fun restart() {
        stopTun()
        val blocked = Graph.settings.state.value.netBlocked.filter { it != packageName }
        if (blocked.isEmpty()) {
            stopSelf()
            return
        }
        val b = Builder().setSession(tr("fw.session"))
            .addAddress("10.111.222.9", 32)
            .addRoute("0.0.0.0", 0)
            .setBlocking(true)
        runCatching { b.addAddress("fd00:1:fd00:1:fd00:1:fd00:9", 128).addRoute("::", 0) }
        var added = 0
        for (p in blocked) if (runCatching { b.addAllowedApplication(p) }.isSuccess) added++
        if (added == 0) {
            stopSelf()
            return
        }
        val fd = runCatching { b.establish() }.getOrNull()
        if (fd == null) {
            ActionLog.add("FW", tr("fw.fail"))
            stopSelf()
            return
        }
        tun = fd
        running = true
        _active.value = true
        ActionLog.add("FW", tr("fw.on", added))
        thread(name = "pkill-fw", isDaemon = true) {
            // Read and drop everything: the blocked apps see a network that never answers.
            val buf = ByteArray(32767)
            val input = FileInputStream(fd.fileDescriptor)
            try {
                while (running) if (input.read(buf) < 0) break
            } catch (_: Exception) {
            }
        }
    }

    private fun stopTun() {
        running = false
        runCatching { tun?.close() }
        tun = null
        _active.value = false
    }

    override fun onRevoke() {
        ActionLog.add("FW", tr("fw.revoked"))
        stopTun()
        stopSelf()
    }

    override fun onDestroy() {
        stopTun()
        super.onDestroy()
    }

    companion object {
        const val ACTION_STOP = "io.github.sergmudrea.pkill.FW_STOP"
        private val _active = kotlinx.coroutines.flow.MutableStateFlow(false)
        val active: kotlinx.coroutines.flow.StateFlow<Boolean> = _active

        /** Re-reads the blocked list; stops when it is empty. Needs the VPN consent given once. */
        fun apply(ctx: Context) {
            val any = Graph.settings.state.value.netBlocked.isNotEmpty()
            runCatching {
                if (any) ctx.startService(Intent(ctx, FirewallVpnService::class.java))
                else ctx.startService(Intent(ctx, FirewallVpnService::class.java).setAction(ACTION_STOP))
            }
        }
    }
}

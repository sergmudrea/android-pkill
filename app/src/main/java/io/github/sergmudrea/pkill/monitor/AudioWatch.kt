package io.github.sergmudrea.pkill.monitor

import io.github.sergmudrea.pkill.tr
import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import io.github.sergmudrea.pkill.ActionLog
import io.github.sergmudrea.pkill.Graph
import io.github.sergmudrea.pkill.proc.StartEvent
import io.github.sergmudrea.pkill.rules.LoggedEvent

/**
 * Logs Bluetooth and audio events to the journal with exact times, so a sound dropout can be matched
 * with what happened at that moment: headphones connected/disconnected, the Bluetooth audio stream
 * starting/stopping (A2DP playing state), audio route changes, players starting/stopping, and whether
 * Wi-Fi is on 2.4 GHz (shares the radio with Bluetooth and is the most common cause of dropouts).
 */
object AudioWatch {
    private const val A2DP_CONN = "android.bluetooth.a2dp.profile.action.CONNECTION_STATE_CHANGED"
    private const val A2DP_PLAY = "android.bluetooth.a2dp.profile.action.PLAYING_STATE_CHANGED"
    private const val CODEC = "android.bluetooth.a2dp.profile.action.CODEC_CONFIG_CHANGED"
    private const val HEADSET_CONN = "android.bluetooth.headset.profile.action.CONNECTION_STATE_CHANGED"
    private const val EXTRA_STATE = "android.bluetooth.profile.extra.STATE"

    private var receiver: BroadcastReceiver? = null
    private var deviceCb: AudioDeviceCallback? = null
    private var playCb: AudioManager.AudioPlaybackCallback? = null
    private var lastPlayers = -1
    private lateinit var app: Context

    fun hasBtPermission(ctx: Context) = Build.VERSION.SDK_INT < 31 ||
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    private fun log(what: String, detail: String) {
        val ev = StartEvent(System.currentTimeMillis(), 0, -1, -1, tr("audio.001"), "bt", "$what · $detail", "bt")
        runCatching { Graph.events.add(LoggedEvent(ev, null, tr("owner.004"), tr("audio.002"))) }
        ActionLog.add("AUDIO", "$what · $detail")
    }

    /** "Wi-Fi 2,4 ГГц (канал 6)" / "Wi-Fi 5 ГГц" / "Wi-Fi выкл". */
    fun wifiBand(ctx: Context): String = runCatching {
        val wm = ctx.applicationContext.getSystemService(WifiManager::class.java)
        if (wm == null || !wm.isWifiEnabled) return tr("audio.003")
        @Suppress("DEPRECATION")
        val f = wm.connectionInfo?.frequency ?: -1
        when {
            f <= 0 -> tr("audio.004")
            f < 3000 -> tr("audio.005", (f - 2407) / 5)
            f < 6000 -> tr("audio.006")
            else -> tr("audio.007")
        }
    }.getOrDefault("Wi-Fi ?")

    /** True when connected to Wi-Fi on 2.4 GHz (shares the radio with Bluetooth). */
    fun wifiIs24(ctx: Context): Boolean = runCatching {
        val wm = ctx.applicationContext.getSystemService(WifiManager::class.java)
        @Suppress("DEPRECATION")
        val f = if (wm != null && wm.isWifiEnabled) wm.connectionInfo?.frequency ?: -1 else -1
        f in 1..2999
    }.getOrDefault(false)

    @Suppress("MissingPermission")
    private fun deviceName(i: Intent): String = runCatching {
        val d: BluetoothDevice? = if (Build.VERSION.SDK_INT >= 33) {
            i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        } else {
            @Suppress("DEPRECATION") i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        }
        d?.name ?: d?.address ?: tr("audio.008")
    }.getOrDefault(tr("audio.008"))

    private fun stateRu(s: Int) = when (s) {
        0 -> tr("audio.009"); 1 -> tr("audio.010"); 2 -> tr("audio.011"); 3 -> tr("audio.012")
        10 -> tr("audio.013"); 11 -> tr("audio.014")
        else -> tr("audio.015", s)
    }

    @Synchronized
    fun start(ctx: Context) {
        if (receiver != null) return
        app = ctx.applicationContext
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                when (i.action) {
                    BluetoothDevice.ACTION_ACL_CONNECTED -> log(tr("audio.016"), "${deviceName(i)} · ${wifiBand(c)}")
                    BluetoothDevice.ACTION_ACL_DISCONNECTED -> log(tr("audio.017"), "${deviceName(i)} · ${wifiBand(c)}")
                    A2DP_CONN -> log(tr("audio.018"), "${deviceName(i)}: ${stateRu(i.getIntExtra(EXTRA_STATE, -1))}")
                    A2DP_PLAY -> {
                        val st = i.getIntExtra(EXTRA_STATE, -1)
                        log(if (st == 11) tr("audio.019") else tr("audio.020"), "${deviceName(i)} · ${wifiBand(c)}")
                    }
                    CODEC -> log(tr("audio.021"), deviceName(i))
                    HEADSET_CONN -> log(tr("audio.022"), "${deviceName(i)}: ${stateRu(i.getIntExtra(EXTRA_STATE, -1))}")
                    BluetoothAdapter.ACTION_STATE_CHANGED -> log(
                        "Bluetooth",
                        when (i.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1)) {
                            BluetoothAdapter.STATE_ON -> tr("maint.028"); BluetoothAdapter.STATE_OFF -> tr("maint.010"); else -> tr("audio.023")
                        },
                    )
                    AudioManager.ACTION_AUDIO_BECOMING_NOISY -> log(tr("audio.024"), tr("audio.025"))
                }
            }
        }
        val f = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            addAction(A2DP_CONN)
            addAction(A2DP_PLAY)
            addAction(CODEC)
            addAction(HEADSET_CONN)
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        }
        runCatching { ContextCompat.registerReceiver(app, r, f, ContextCompat.RECEIVER_EXPORTED) }
        receiver = r

        val am = app.getSystemService(AudioManager::class.java) ?: return
        val main = Handler(Looper.getMainLooper())
        val dc = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) {
                added.filter { it.isSink }.forEach { log(tr("audio.026"), describe(it)) }
            }
            override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) {
                removed.filter { it.isSink }.forEach { log(tr("audio.027"), describe(it)) }
            }
        }
        runCatching { am.registerAudioDeviceCallback(dc, main) }
        deviceCb = dc
        if (Build.VERSION.SDK_INT >= 26) {
            val pc = object : AudioManager.AudioPlaybackCallback() {
                override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>) {
                    val n = configs.size
                    if (n != lastPlayers) {
                        if (lastPlayers >= 0) log(tr("audio.028"), if (n == 0) tr("audio.029") else tr("audio.030", n))
                        lastPlayers = n
                    }
                }
            }
            runCatching { am.registerAudioPlaybackCallback(pc, main) }
            playCb = pc
        }
        ActionLog.add("AUDIO", tr("audio.031", hasBtPermission(app)))
    }

    private fun describe(d: AudioDeviceInfo): String {
        val type = when (d.type) {
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> tr("audio.032")
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> tr("audio.033")
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> tr("audio.034")
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> tr("audio.035")
            AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE -> "USB"
            26, 27 -> "Bluetooth LE Audio"
            else -> tr("audio.036", d.type)
        }
        return "$type ${d.productName}".trim()
    }

    @Synchronized
    fun stop() {
        if (!::app.isInitialized) return
        receiver?.let { runCatching { app.unregisterReceiver(it) } }
        receiver = null
        val am = app.getSystemService(AudioManager::class.java)
        deviceCb?.let { runCatching { am?.unregisterAudioDeviceCallback(it) } }
        deviceCb = null
        if (Build.VERSION.SDK_INT >= 26) playCb?.let { runCatching { am?.unregisterAudioPlaybackCallback(it) } }
        playCb = null
    }
}

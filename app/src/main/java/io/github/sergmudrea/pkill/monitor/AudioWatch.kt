package io.github.sergmudrea.pkill.monitor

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
        val ev = StartEvent(System.currentTimeMillis(), 0, -1, -1, "bluetooth/звук", "bt", "$what · $detail", "bt")
        runCatching { Graph.events.add(LoggedEvent(ev, null, "наблюдение", "Bluetooth и звук")) }
        ActionLog.add("AUDIO", "$what · $detail")
    }

    /** "Wi-Fi 2,4 ГГц (канал 6)" / "Wi-Fi 5 ГГц" / "Wi-Fi выкл". */
    fun wifiBand(ctx: Context): String = runCatching {
        val wm = ctx.applicationContext.getSystemService(WifiManager::class.java)
        if (wm == null || !wm.isWifiEnabled) return "Wi-Fi выкл"
        @Suppress("DEPRECATION")
        val f = wm.connectionInfo?.frequency ?: -1
        when {
            f <= 0 -> "Wi-Fi вкл, не подключён"
            f < 3000 -> "Wi-Fi 2,4 ГГц (канал ${(f - 2407) / 5}) — делит радио с Bluetooth"
            f < 6000 -> "Wi-Fi 5 ГГц"
            else -> "Wi-Fi 6 ГГц"
        }
    }.getOrDefault("Wi-Fi ?")

    @Suppress("MissingPermission")
    private fun deviceName(i: Intent): String = runCatching {
        val d: BluetoothDevice? = if (Build.VERSION.SDK_INT >= 33) {
            i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        } else {
            @Suppress("DEPRECATION") i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        }
        d?.name ?: d?.address ?: "устройство"
    }.getOrDefault("устройство")

    private fun stateRu(s: Int) = when (s) {
        0 -> "отключено"; 1 -> "подключается"; 2 -> "подключено"; 3 -> "отключается"
        10 -> "звук идёт"; 11 -> "звук остановлен"
        else -> "состояние $s"
    }

    @Synchronized
    fun start(ctx: Context) {
        if (receiver != null) return
        app = ctx.applicationContext
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                when (i.action) {
                    BluetoothDevice.ACTION_ACL_CONNECTED -> log("Bluetooth: связь установлена", "${deviceName(i)} · ${wifiBand(c)}")
                    BluetoothDevice.ACTION_ACL_DISCONNECTED -> log("Bluetooth: СВЯЗЬ ПОТЕРЯНА", "${deviceName(i)} · ${wifiBand(c)}")
                    A2DP_CONN -> log("Аудио-профиль", "${deviceName(i)}: ${stateRu(i.getIntExtra(EXTRA_STATE, -1))}")
                    A2DP_PLAY -> {
                        val st = i.getIntExtra(EXTRA_STATE, -1)
                        log(if (st == 11) "Bluetooth-звук ПРЕРВАН" else "Bluetooth-звук пошёл", "${deviceName(i)} · ${wifiBand(c)}")
                    }
                    CODEC -> log("Смена кодека Bluetooth", deviceName(i))
                    HEADSET_CONN -> log("Гарнитура (звонки)", "${deviceName(i)}: ${stateRu(i.getIntExtra(EXTRA_STATE, -1))}")
                    BluetoothAdapter.ACTION_STATE_CHANGED -> log(
                        "Bluetooth",
                        when (i.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1)) {
                            BluetoothAdapter.STATE_ON -> "включён"; BluetoothAdapter.STATE_OFF -> "выключен"; else -> "переключается"
                        },
                    )
                    AudioManager.ACTION_AUDIO_BECOMING_NOISY -> log("Звук ушёл с наушников на динамик", "система поставит плееры на паузу")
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
                added.filter { it.isSink }.forEach { log("Вывод звука добавлен", describe(it)) }
            }
            override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) {
                removed.filter { it.isSink }.forEach { log("Вывод звука пропал", describe(it)) }
            }
        }
        runCatching { am.registerAudioDeviceCallback(dc, main) }
        deviceCb = dc
        if (Build.VERSION.SDK_INT >= 26) {
            val pc = object : AudioManager.AudioPlaybackCallback() {
                override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>) {
                    val n = configs.size
                    if (n != lastPlayers) {
                        if (lastPlayers >= 0) log("Воспроизведение", if (n == 0) "все плееры остановились" else "активных плееров: $n")
                        lastPlayers = n
                    }
                }
            }
            runCatching { am.registerAudioPlaybackCallback(pc, main) }
            playCb = pc
        }
        ActionLog.add("AUDIO", "наблюдение за Bluetooth и звуком включено (разрешение Bluetooth: ${hasBtPermission(app)})")
    }

    private fun describe(d: AudioDeviceInfo): String {
        val type = when (d.type) {
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "Bluetooth (музыка)"
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "Bluetooth (звонки)"
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "динамик"
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> "проводные наушники"
            AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE -> "USB"
            26, 27 -> "Bluetooth LE Audio"
            else -> "тип ${d.type}"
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

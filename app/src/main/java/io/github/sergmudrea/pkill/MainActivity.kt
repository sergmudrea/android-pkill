package io.github.sergmudrea.pkill

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import io.github.sergmudrea.pkill.net.DnsVpnService
import io.github.sergmudrea.pkill.shell.ShizukuBackend
import io.github.sergmudrea.pkill.ui.AppRoot
import io.github.sergmudrea.pkill.ui.MainViewModel
import io.github.sergmudrea.pkill.ui.PkillTheme
import io.github.sergmudrea.pkill.ui.UiActions
import rikka.shizuku.Shizuku

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()

    private val shizukuResult = Shizuku.OnRequestPermissionResultListener { _, result ->
        if (result == PackageManager.PERMISSION_GRANTED) vm.detect() else vm.toast("Shizuku: доступ не выдан")
    }

    private val notifPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    private val btPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) {
            // re-register the receiver so it starts getting Bluetooth broadcasts
            io.github.sergmudrea.pkill.monitor.AudioWatch.stop()
            io.github.sergmudrea.pkill.monitor.AudioWatch.start(this)
            vm.toast("Bluetooth и звук теперь пишутся в журнал (когда монитор включён)")
        } else {
            vm.toast("Без разрешения журнал не увидит события наушников")
        }
        vm.refreshChecks()
    }

    private val vpnConsent = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == RESULT_OK) launchDnsVpn() else vm.toast("VPN не разрешён — DNS-журнал не запущен")
    }


    private val saveBackup = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) writeText(uri, io.github.sergmudrea.pkill.maint.Maintenance.backup(), "Копия сохранена")
    }

    private val openBackup = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        runCatching {
            val text = contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() }
            vm.toast(io.github.sergmudrea.pkill.maint.Maintenance.restore(text))
            vm.detect()
        }.onFailure { vm.toast("Не удалось восстановить: ${it.message}") }
    }

    private val saveJournal = registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) writeText(uri, Graph.events.asText { io.github.sergmudrea.pkill.ui.fmtTime(it) }, "Журнал сохранён")
    }

    private fun writeText(uri: Uri, text: String, ok: String) {
        runCatching { contentResolver.openOutputStream(uri)!!.bufferedWriter().use { it.write(text) } }
            .onSuccess { vm.toast(ok) }
            .onFailure { vm.toast("Не удалось сохранить: ${it.message}") }
    }

    private fun requestNotifications() {
        val granted = Build.VERSION.SDK_INT < 33 ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            notifAsk.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            openNotificationSettings()
        }
    }

    // After a permanent refusal Android does not show the dialog again: open the app's notification settings.
    private val notifAsk = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (!ok) openNotificationSettings()
        vm.refreshChecks()
    }

    private fun openNotificationSettings() {
        val i = if (Build.VERSION.SDK_INT >= 26) {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
        }
        runCatching { startActivity(i) }
    }

    @android.annotation.SuppressLint("BatteryLife")
    private fun openBatterySettings() {
        val direct = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
        runCatching { startActivity(direct) }.onFailure {
            runCatching { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
        }
    }

    private fun copyText(text: String) {
        val cm = getSystemService(android.content.ClipboardManager::class.java)
        cm?.setPrimaryClip(android.content.ClipData.newPlainText("android-pkill", text))
        vm.toast("Скопировано")
    }

    private val actions by lazy {
        UiActions(
            requestShizuku = ::requestShizuku,
            openUsageAccess = ::openUsageAccess,
            startDnsVpn = ::startDnsVpn,
            stopDnsVpn = ::stopDnsVpn,
            pcapdroid = ::startCapture,
            stopCapture = ::stopCapture,
            saveCapture = { savePcap.launch("android-pkill-${System.currentTimeMillis() / 1000}.pcap") },
            openAppSettings = ::openAppSettings,
            startAdbPairing = ::startAdbPairing,
            requestNotifications = ::requestNotifications,
            openBatterySettings = ::openBatterySettings,
            exportBackup = { saveBackup.launch("android-pkill-backup.json") },
            importBackup = { openBackup.launch(arrayOf("application/json", "text/plain", "*/*")) },
            exportJournal = { saveJournal.launch("android-pkill-journal.txt") },
            copyText = ::copyText,
            openUrl = { url -> runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } },
            requestBluetooth = {
                if (Build.VERSION.SDK_INT >= 31) btPermission.launch(Manifest.permission.BLUETOOTH_CONNECT)
            },
            shareText = { subject, text ->
                val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_SUBJECT, subject)
                    .putExtra(Intent.EXTRA_TEXT, text.takeLast(90_000))
                runCatching { startActivity(Intent.createChooser(send, subject)) }
            },
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        Shizuku.addRequestPermissionResultListener(shizukuResult)
        if (Build.VERSION.SDK_INT >= 33) notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        setContent { PkillTheme { AppRoot(vm, actions) } }
    }

    override fun onResume() {
        super.onResume()
        vm.onResume() // re-check usage access after returning from system settings
    }

    private fun requestShizuku() {
        if (!ShizukuBackend.binderAlive()) {
            vm.toast("Shizuku не запущен: установи Shizuku и запусти его (отладка по Wi-Fi или root)")
            return
        }
        if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) vm.detect()
        else Shizuku.requestPermission(REQ_SHIZUKU)
    }

    private fun openUsageAccess() {
        val direct = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).setData(Uri.parse("package:$packageName"))
        try {
            startActivity(direct)
        } catch (_: Exception) {
            startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
        }
    }

    private fun startDnsVpn() {
        val consent = VpnService.prepare(this)
        if (consent != null) vpnConsent.launch(consent) else launchDnsVpn()
    }

    private fun launchDnsVpn() {
        Graph.settings.update { it.copy(dnsVpn = true) }
        startService(Intent(this, DnsVpnService::class.java))
    }

    private fun stopDnsVpn() {
        Graph.settings.update { it.copy(dnsVpn = false) }
        startService(Intent(this, DnsVpnService::class.java).setAction(DnsVpnService.ACTION_STOP))
    }

    private var pendingCapture: String? = null

    private val captureConsent = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == RESULT_OK) launchCapture(pendingCapture) else vm.toast("VPN не разрешён — захват не начат")
    }

    /** Own sniffer: local VPN capture; [pkg] = only this app, null = all apps. */
    private fun startCapture(pkg: String?) {
        if (DnsVpnService.running.value) {
            startService(Intent(this, DnsVpnService::class.java).setAction(DnsVpnService.ACTION_STOP))
            vm.toast("DNS-журнал выключен на время захвата (одновременно работает только один VPN)")
        }
        pendingCapture = pkg
        val consent = VpnService.prepare(this)
        if (consent != null) captureConsent.launch(consent) else launchCapture(pkg)
    }

    private fun launchCapture(pkg: String?) {
        io.github.sergmudrea.pkill.ActionLog.add("UI", "старт захвата: ${pkg ?: "все приложения"}")
        val i = Intent(this, io.github.sergmudrea.pkill.net.capture.CaptureVpnService::class.java)
        if (pkg != null) i.putExtra(io.github.sergmudrea.pkill.net.capture.CaptureVpnService.EXTRA_APP, pkg)
        startService(i)
        vm.toast("Захват идёт: Сеть → пакеты. Остановить — там же или в уведомлении")
    }

    private fun stopCapture() {
        startService(
            Intent(this, io.github.sergmudrea.pkill.net.capture.CaptureVpnService::class.java)
                .setAction(io.github.sergmudrea.pkill.net.capture.CaptureVpnService.ACTION_STOP),
        )
    }

    private val savePcap = registerForActivityResult(ActivityResultContracts.CreateDocument("application/vnd.tcpdump.pcap")) { uri ->
        val src = io.github.sergmudrea.pkill.net.capture.CaptureStore.pcapFile
        if (uri == null || src == null) return@registerForActivityResult
        io.github.sergmudrea.pkill.net.capture.CaptureStore.flush()
        runCatching {
            contentResolver.openOutputStream(uri)!!.use { o -> src.inputStream().use { it.copyTo(o) } }
        }.onSuccess { vm.toast("pcap сохранён — открой в Wireshark") }.onFailure { vm.toast("Не удалось сохранить: ${it.message}") }
    }

    private fun startAdbPairing() {
        io.github.sergmudrea.pkill.ActionLog.add("UI", "кнопка «Сопряжение» adb")
        io.github.sergmudrea.pkill.shell.AdbPairing.start(this)
        runCatching { startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) }
            .onFailure { vm.toast("Включи Параметры разработчика: 7 раз нажми «Номер сборки»") }
    }

    private fun openAppSettings(pkg: String) {
        runCatching {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg")))
        }
    }

    override fun onDestroy() {
        Shizuku.removeRequestPermissionResultListener(shizukuResult)
        super.onDestroy()
    }

    private companion object {
        const val REQ_SHIZUKU = 1001
    }
}

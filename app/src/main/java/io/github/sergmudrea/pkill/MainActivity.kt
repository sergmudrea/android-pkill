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

    private val vpnConsent = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == RESULT_OK) launchDnsVpn() else vm.toast("VPN не разрешён — DNS-журнал не запущен")
    }

    private val pcapdroidResult = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        vm.toast(if (it.resultCode == RESULT_OK) "PCAPdroid: захват запущен — смотри соединения в PCAPdroid" else "PCAPdroid: захват не запущен")
    }

    private val actions by lazy {
        UiActions(
            requestShizuku = ::requestShizuku,
            openUsageAccess = ::openUsageAccess,
            startDnsVpn = ::startDnsVpn,
            stopDnsVpn = ::stopDnsVpn,
            pcapdroid = ::pcapdroid,
            openAppSettings = ::openAppSettings,
            startAdbPairing = ::startAdbPairing,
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

    /** PCAPdroid's control API: the user confirms in PCAPdroid that android-pkill may start a capture. */
    private fun pcapdroid(pkg: String?) {
        if (DnsVpnService.running.value) {
            vm.toast("Сначала выключи DNS-журнал: одновременно может работать только один VPN")
            return
        }
        val i = Intent(Intent.ACTION_VIEW)
            .setClassName(PCAPDROID, "$PCAPDROID.activities.CaptureCtrl")
            .putExtra("action", "start")
        if (pkg != null) i.putExtra("app_filter", pkg)
        try {
            pcapdroidResult.launch(i)
        } catch (_: ActivityNotFoundException) {
            vm.toast("Установи PCAPdroid (бесплатно, Google Play / F-Droid)")
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$PCAPDROID"))) }
                .onFailure {
                    runCatching {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$PCAPDROID")))
                    }
                }
        }
    }

    private fun startAdbPairing() {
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
        const val PCAPDROID = "com.emanuelef.remote_capture"
    }
}

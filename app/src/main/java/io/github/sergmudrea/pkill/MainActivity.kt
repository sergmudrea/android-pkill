package io.github.sergmudrea.pkill

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import io.github.sergmudrea.pkill.shell.ShizukuBackend
import io.github.sergmudrea.pkill.ui.AppRoot
import io.github.sergmudrea.pkill.ui.MainViewModel
import io.github.sergmudrea.pkill.ui.PkillTheme
import rikka.shizuku.Shizuku

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()

    private val shizukuResult = Shizuku.OnRequestPermissionResultListener { _, result ->
        if (result == PackageManager.PERMISSION_GRANTED) vm.detect() else vm.toast("Shizuku: доступ не выдан")
    }

    private val notifPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        Shizuku.addRequestPermissionResultListener(shizukuResult)
        if (Build.VERSION.SDK_INT >= 33) notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        setContent { PkillTheme { AppRoot(vm, ::requestShizuku) } }
    }

    private fun requestShizuku() {
        if (!ShizukuBackend.binderAlive()) {
            vm.toast("Shizuku не запущен: установи Shizuku и запусти его (беспроводная отладка или root)")
            return
        }
        if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) vm.detect()
        else Shizuku.requestPermission(REQ_SHIZUKU)
    }

    override fun onDestroy() {
        Shizuku.removeRequestPermissionResultListener(shizukuResult)
        super.onDestroy()
    }

    private companion object {
        const val REQ_SHIZUKU = 1001
    }
}

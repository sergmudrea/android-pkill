package io.github.sergmudrea.pkill.monitor

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import io.github.sergmudrea.pkill.MainActivity
import io.github.sergmudrea.pkill.R
import io.github.sergmudrea.pkill.proc.StartEvent

object Notifications {
    const val CH_MONITOR = "monitor"
    const val CH_ASK = "ask"
    const val ID_MONITOR = 1
    private const val ID_ASK_BASE = 100_000

    fun createChannels(ctx: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(CH_MONITOR, "Мониторинг", NotificationManager.IMPORTANCE_LOW),
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_ASK, "Запросы на запуск", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Разрешить или запретить запуск процесса"
            },
        )
    }

    private fun canPost(ctx: Context) = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) ==
        PackageManager.PERMISSION_GRANTED

    private fun openApp(ctx: Context) = PendingIntent.getActivity(
        ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE,
    )

    fun monitor(ctx: Context, text: String): Notification {
        val stop = PendingIntent.getService(
            ctx, 1, Intent(ctx, MonitorService::class.java).setAction(MonitorService.ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(ctx, CH_MONITOR)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("android-pkill следит за запусками")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(openApp(ctx))
            .addAction(0, "Остановить", stop)
            .build()
    }

    fun updateMonitor(ctx: Context, text: String) {
        if (canPost(ctx)) NotificationManagerCompat.from(ctx).notify(ID_MONITOR, monitor(ctx, text))
    }

    fun ask(ctx: Context, ev: StartEvent, paused: Boolean, timeoutSec: Int) {
        if (!canPost(ctx)) return
        fun pi(choice: Choice, slot: Int) = PendingIntent.getBroadcast(
            ctx, ev.pid * 4 + slot,
            Intent(ctx, DecisionReceiver::class.java)
                .putExtra(DecisionReceiver.EXTRA_PID, ev.pid)
                .putExtra(DecisionReceiver.EXTRA_CHOICE, choice.name),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val how = if (paused) "Процесс заморожен (SIGSTOP) до решения." else "Приложение остановлено до решения."
        val text = "${ev.type}: ${ev.component.ifBlank { "—" }}\n$how Нет ответа ${timeoutSec}с — сработает политика по таймауту. Смахнуть = запретить сейчас."
        val n = NotificationCompat.Builder(ctx, CH_ASK)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Запуск: ${ev.process}")
            .setContentText("${ev.type}: ${ev.component}")
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setTimeoutAfter(timeoutSec * 1000L)
            .setContentIntent(openApp(ctx))
            .addAction(0, "Разрешить раз", pi(Choice.ALLOW_ONCE, 0))
            .addAction(0, "Всегда", pi(Choice.ALWAYS_ALLOW, 1))
            .addAction(0, "Запретить навсегда", pi(Choice.ALWAYS_DENY, 2))
            .setDeleteIntent(pi(Choice.DENY_ONCE, 3))
            .build()
        NotificationManagerCompat.from(ctx).notify(ID_ASK_BASE + ev.pid, n)
    }

    fun cancelAsk(ctx: Context, pid: Int) = NotificationManagerCompat.from(ctx).cancel(ID_ASK_BASE + pid)
}

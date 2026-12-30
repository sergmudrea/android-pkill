package io.github.sergmudrea.pkill.monitor

import io.github.sergmudrea.pkill.tr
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
            NotificationChannel(CH_MONITOR, tr("notif.001"), NotificationManager.IMPORTANCE_LOW),
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_ASK, tr("notif.002"), NotificationManager.IMPORTANCE_HIGH).apply {
                description = tr("notif.003")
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
            .setContentTitle(tr("notif.004"))
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(openApp(ctx))
            .addAction(0, tr("notif.005"), stop)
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
        val how = if (paused) tr("notif.006") else tr("notif.007")
        val text = tr("notif.008", ev.type, ev.component.ifBlank { "—" }, how, timeoutSec)
        val n = NotificationCompat.Builder(ctx, CH_ASK)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(tr("notif.009", ev.process))
            .setContentText("${ev.type}: ${ev.component}")
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setTimeoutAfter(timeoutSec * 1000L)
            .setContentIntent(openApp(ctx))
            .addAction(0, tr("notif.010"), pi(Choice.ALLOW_ONCE, 0))
            .addAction(0, tr("notif.011"), pi(Choice.ALWAYS_ALLOW, 1))
            .addAction(0, tr("notif.012"), pi(Choice.ALWAYS_DENY, 2))
            .setDeleteIntent(pi(Choice.DENY_ONCE, 3))
            .build()
        NotificationManagerCompat.from(ctx).notify(ID_ASK_BASE + ev.pid, n)
    }

    fun cancelAsk(ctx: Context, pid: Int) = NotificationManagerCompat.from(ctx).cancel(ID_ASK_BASE + pid)
}

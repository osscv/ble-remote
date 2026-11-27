package com.example.bleremote.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import com.example.bleremote.R
import com.example.bleremote.core.SessionPhase
import com.example.bleremote.core.StatusFormatter
import com.example.bleremote.ui.MainActivity

object RunNotifications {

    const val CHANNEL_ID = "run_status"
    const val ID = 1

    fun createChannel(context: Context) {
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = context.getString(R.string.channel_description)
            setShowBadge(false)
        }
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    fun build(context: Context, phase: SessionPhase): Notification {
        val openApp = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getForegroundService(
            context,
            1,
            Intent(context, RunService::class.java).setAction(RunService.ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_remote)
            .setContentTitle(StatusFormatter.headline(phase))
            .setContentText(detail(context, phase))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openApp)

        if (phase !is SessionPhase.Stopping) {
            builder.addAction(R.drawable.ic_stop, context.getString(R.string.action_stop), stop)
        }

        // The system chronometer keeps the countdown live without re-posting every second.
        val now = SystemClock.elapsedRealtime()
        val wall = System.currentTimeMillis()
        when (phase) {
            is SessionPhase.Active -> {
                val endsAt = phase.endsAtMs
                if (endsAt != null) {
                    builder.countdownTo(wall + (endsAt - now))
                } else {
                    builder.setUsesChronometer(true).setShowWhen(true).setWhen(wall - (now - phase.startedAtMs))
                }
            }
            is SessionPhase.Paused -> builder.countdownTo(wall + (phase.resumesAtMs - now))
            is SessionPhase.Stopping -> builder.countdownTo(wall + (phase.endsAtMs - now))
            SessionPhase.Idle -> builder.setShowWhen(false)
        }
        return builder.build()
    }

    private fun NotificationCompat.Builder.countdownTo(wallTime: Long) =
        setUsesChronometer(true).setChronometerCountDown(true).setShowWhen(true).setWhen(wallTime)

    private fun detail(context: Context, phase: SessionPhase): String = when (phase) {
        is SessionPhase.Active -> StatusFormatter.planSummary(phase.plan)
        is SessionPhase.Paused -> context.getString(R.string.notif_paused, phase.command.label)
        is SessionPhase.Stopping -> context.getString(R.string.notif_stopping)
        SessionPhase.Idle -> ""
    }
}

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
import com.example.bleremote.data.Prefs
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
        val prefs = Prefs(context)
        val discreet = prefs.discreetNotifications
        val names = prefs.modeNames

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

        val title = if (phase is SessionPhase.Idle) {
            context.getString(R.string.notif_starting)
        } else {
            StatusFormatter.headline(phase, names, discreet)
        }
        val text = if (discreet) discreetDetail(context, phase) else detail(context, phase)

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_remote)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openApp)

        if (discreet) {
            // Not shown on the lock screen at all.
            builder.setVisibility(NotificationCompat.VISIBILITY_SECRET)
        } else {
            builder.setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(
                    NotificationCompat.Builder(context, CHANNEL_ID)
                        .setSmallIcon(R.drawable.ic_stat_remote)
                        .setContentTitle(StatusFormatter.headline(phase, names, discreet = true))
                        .build(),
                )
        }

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

    private fun discreetDetail(context: Context, phase: SessionPhase): String = when (phase) {
        is SessionPhase.Active ->
            context.getString(if (phase.endsAtMs != null) R.string.notif_time_left else R.string.notif_no_limit)
        is SessionPhase.Paused -> context.getString(R.string.notif_resumes)
        is SessionPhase.Stopping -> context.getString(R.string.notif_stopping)
        SessionPhase.Idle -> ""
    }

    private fun detail(context: Context, phase: SessionPhase): String = when (phase) {
        is SessionPhase.Active -> listOfNotNull(
            context.getString(if (phase.endsAtMs != null) R.string.notif_time_left else R.string.notif_no_limit),
            phase.progress,
        ).joinToString(" · ")
        is SessionPhase.Paused ->
            listOfNotNull(context.getString(R.string.notif_resumes), phase.progress).joinToString(" · ")
        is SessionPhase.Stopping -> context.getString(R.string.notif_stopping)
        SessionPhase.Idle -> ""
    }
}

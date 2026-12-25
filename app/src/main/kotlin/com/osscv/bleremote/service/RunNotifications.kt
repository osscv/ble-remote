package com.osscv.bleremote.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.widget.RemoteViews
import androidx.core.app.NotificationCompat
import com.osscv.bleremote.R
import com.osscv.bleremote.control.RemoteCommands
import com.osscv.bleremote.control.Tune
import com.osscv.bleremote.core.Alarm
import com.osscv.bleremote.core.NowPlaying
import com.osscv.bleremote.core.PartyQuestion
import com.osscv.bleremote.core.SessionPhase
import com.osscv.bleremote.core.SessionState
import com.osscv.bleremote.core.StatusFormatter
import com.osscv.bleremote.core.Tuned
import com.osscv.bleremote.data.Prefs
import com.osscv.bleremote.surfaces.ActionActivity
import com.osscv.bleremote.surfaces.Disguise
import com.osscv.bleremote.ui.MainActivity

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

    /** A plan the person made for now: one tap starts it. Without the permission it waits as a note in the app. */
    fun remind(context: Context, alarm: Alarm, name: String) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(REMINDERS, context.getString(R.string.reminder_channel), NotificationManager.IMPORTANCE_DEFAULT))
        val discreet = Prefs(context).discreetNotifications
        val open = PendingIntent.getActivity(
            context, 2, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val start = PendingIntent.getActivity(
            context, 1_000 + alarm.id, ActionActivity.intent(context, ActionActivity.ACTION_PLAN).putExtra(ActionActivity.EXTRA_ID, alarm.id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val note = NotificationCompat.Builder(context, REMINDERS)
            .setSmallIcon(R.drawable.ic_stat_remote)
            .setContentTitle(if (discreet) Disguise.name(context) else name)
            .setContentText(context.getString(R.string.reminder_text))
            .setVisibility(if (discreet) NotificationCompat.VISIBILITY_SECRET else NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(open)
            .setAutoCancel(true)
            .addAction(R.drawable.ic_play, context.getString(R.string.reminder_start), start)
            .build()
        runCatching { manager.notify(1_000 + alarm.id, note) }
    }

    private const val REMINDERS = "reminders"
    private const val QUESTIONS = "questions"
    private const val QUESTION_ID = 900

    /** Another AI or a guest wants to know something; the first answers can be tapped right here. */
    fun ask(context: Context, question: PartyQuestion) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(QUESTIONS, context.getString(R.string.question_channel), NotificationManager.IMPORTANCE_HIGH))
        val discreet = Prefs(context).discreetNotifications
        val open = PendingIntent.getActivity(
            context, 3, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val note = NotificationCompat.Builder(context, QUESTIONS)
            .setSmallIcon(R.drawable.ic_stat_remote)
            .setContentTitle(if (discreet) Disguise.name(context) else question.from.ifEmpty { context.getString(R.string.question_title) })
            .setContentText(if (discreet) context.getString(R.string.question_waiting) else question.text)
            .setVisibility(if (discreet) NotificationCompat.VISIBILITY_SECRET else NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setTimeoutAfter(10 * 60_000L)
        if (!discreet) question.options.take(3).forEachIndexed { i, option ->
            val intent = Intent(context, RunService::class.java).setAction(RunService.ACTION_ANSWER)
                .putExtra(RunService.EXTRA_QUESTION, question.id).putExtra(RunService.EXTRA_TEXT, option)
            note.addAction(0, option, PendingIntent.getService(context, 40 + i, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        }
        runCatching { manager.notify(QUESTION_ID, note.build()) }
    }

    fun dropQuestion(context: Context) = context.getSystemService(NotificationManager::class.java).cancel(QUESTION_ID)

    /**
     * [programEndsAtMs]: when the whole program ends, if known; the clock then counts down
     * to it. [waiting]: what to say while no session runs (guests, waiting for noise…).
     */
    fun build(context: Context, phase: SessionPhase, programEndsAtMs: Long? = null, waiting: String? = null, tuned: Tuned? = null, session: Long = 0): Notification {
        val prefs = Prefs(context)
        val discreet = prefs.discreetNotifications
        val now = SystemClock.elapsedRealtime()
        val np = NowPlaying.from(SessionState(phase, programEndsAtMs = programEndsAtMs, tuned = tuned), now, prefs.modeNames)

        val title = when {
            phase is SessionPhase.Idle -> if (discreet || waiting == null) context.getString(R.string.notif_starting) else waiting
            discreet -> StatusFormatter.headline(phase, discreet = true)
            else -> np.title
        }
        val detail = if (discreet || phase is SessionPhase.Idle) null else np.detail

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
            .setContentTitle(title)
            .setContentText(listOfNotNull(np.clock?.let { "$it ${np.clockLabel}" }, detail).joinToString(" · "))
            .setCustomContentView(content(context, phase, title, detail, programEndsAtMs))
            .setStyle(NotificationCompat.DecoratedCustomViewStyle())
            .setShowWhen(false)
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
                        .setContentTitle(StatusFormatter.headline(phase, discreet = true))
                        .build(),
                )
        }

        if (phase !is SessionPhase.Stopping) {
            builder.addAction(R.drawable.ic_stop, context.getString(R.string.action_stop), stop)
            if (tuned != null) {
                fun action(code: Int, icon: Int, label: Int, what: Tune) = builder.addAction(
                    icon, context.getString(label),
                    PendingIntent.getService(context, code, RemoteCommands.tuneIntent(context, what, session), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT),
                )
                if (tuned.paused) action(5, R.drawable.ic_play, R.string.tune_resume, Tune.RESUME) else action(6, R.drawable.ic_pause, R.string.tune_pause, Tune.PAUSE)
                if (tuned.canSoften) action(7, R.drawable.ic_remove, R.string.tune_softer, Tune.SOFTER)
            }
        }
        return builder.build()
    }

    /** Title plus a live chronometer, so the time is readable in the notification itself. */
    private fun content(context: Context, phase: SessionPhase, title: String, detail: String?, programEndsAtMs: Long?): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.notification_status)
        views.setTextViewText(R.id.n_title, title)
        if (detail == null) {
            views.setViewVisibility(R.id.n_detail, View.GONE)
        } else {
            views.setViewVisibility(R.id.n_detail, View.VISIBLE)
            views.setTextViewText(R.id.n_detail, detail)
        }
        val clock = when (phase) {
            is SessionPhase.Active -> (programEndsAtMs ?: phase.endsAtMs)?.let { Triple(it, true, R.string.clock_left) }
                ?: Triple(phase.startedAtMs, false, R.string.clock_running)
            is SessionPhase.Paused -> programEndsAtMs?.let { Triple(it, true, R.string.clock_left) }
                ?: phase.resumesAtMs?.let { Triple(it, true, R.string.clock_until_resume) }
            is SessionPhase.Stopping -> Triple(phase.endsAtMs, true, R.string.clock_left)
            SessionPhase.Idle -> null
        }
        if (clock == null) {
            views.setViewVisibility(R.id.n_clock, View.GONE)
        } else {
            val (base, countDown, format) = clock
            views.setViewVisibility(R.id.n_clock, View.VISIBLE)
            views.setChronometer(R.id.n_clock, base, context.getString(format), true)
            views.setChronometerCountDown(R.id.n_clock, countDown)
        }
        return views
    }
}

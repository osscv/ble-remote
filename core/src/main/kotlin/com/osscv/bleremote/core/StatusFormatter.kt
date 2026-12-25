package com.osscv.bleremote.core

import java.util.Locale

object Durations {
    /** Countdown text; rounds up so the display reaches 00:00 exactly at the end. */
    fun countdown(remainingMs: Long): String = clock((remainingMs.coerceAtLeast(0) + 999) / 1000)

    /** Elapsed-time text; rounds down. */
    fun elapsed(elapsedMs: Long): String = clock(elapsedMs.coerceAtLeast(0) / 1000)

    /** Compact length for descriptions: "30 s", "2 min", "1:30 min", "1 h 5 min". */
    fun short(seconds: Int): String = when {
        seconds < 60 -> tr("{0} s", seconds)
        seconds % 60 != 0 && seconds < 3600 ->
            if (Lang.chinese) "${seconds / 60} 分 ${seconds % 60} 秒" else String.format(Locale.ROOT, "%d:%02d min", seconds / 60, seconds % 60)
        seconds < 3600 -> tr("{0} min", seconds / 60)
        else -> {
            val h = seconds / 3600
            val m = (seconds % 3600) / 60
            if (m == 0) tr("{0} h", h) else tr("{0} h {1} min", h, m)
        }
    }

    private fun clock(totalSeconds: Long): String {
        val h = totalSeconds / 3600
        val m = (totalSeconds % 3600) / 60
        val s = totalSeconds % 60
        return if (h > 0) {
            String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s)
        } else {
            String.format(Locale.ROOT, "%02d:%02d", m, s)
        }
    }
}

/** Human-readable text for the status line, notification, widget and tile. */
object StatusFormatter {

    /** One-line status with live countdown, evaluated at [nowMs]. */
    fun status(phase: SessionPhase, nowMs: Long, names: ModeNames = ModeNames.DEFAULT): String = when (phase) {
        SessionPhase.Idle -> tr("Idle")
        is SessionPhase.Active -> listOfNotNull(
            phase.title,
            names.label(phase.command).let { if (phase.title == null) tr("{0} active", it) else it },
            if (phase.endsAtMs == null) tr("no time limit") else null,
            phase.endsAtMs?.let { tr("{0} left", Durations.countdown(it - nowMs)) } ?: Durations.elapsed(nowMs - phase.startedAtMs),
            phase.progress,
        ).joinToString(" · ")
        is SessionPhase.Paused -> listOfNotNull(
            phase.title,
            tr("Paused"),
            phase.resumesAtMs?.let { tr("resumes in {0}", Durations.countdown(it - nowMs)) },
            phase.progress,
        ).joinToString(" · ")
        is SessionPhase.Stopping ->
            tr("Sending STOP · {0}s", (phase.endsAtMs - nowMs).coerceAtLeast(0).plus(999) / 1000)
    }

    /**
     * Short title without a countdown (the notification shows a chronometer instead).
     * [discreet] hides mode and program names.
     */
    fun headline(phase: SessionPhase, names: ModeNames = ModeNames.DEFAULT, discreet: Boolean = false): String =
        when (phase) {
            SessionPhase.Idle -> tr("Idle")
            is SessionPhase.Active -> when {
                discreet -> tr("Running")
                phase.title != null -> "${phase.title} · ${names.label(phase.command)}"
                else -> tr("{0} active", names.label(phase.command))
            }
            is SessionPhase.Paused -> if (discreet || phase.title == null) tr("Paused") else tr("{0} · paused", phase.title)
            is SessionPhase.Stopping -> if (discreet) tr("Stopping") else tr("Sending STOP")
        }

    /** "Auto-stop in 52:10" for the session limit. */
    fun limit(limitAtMs: Long, nowMs: Long): String = tr("Auto-stop in {0}", Durations.countdown(limitAtMs - nowMs))

    fun planSummary(plan: RunPlan): String = when {
        plan.isUnlimited -> tr("Runs until you tap STOP.")
        !plan.repeats -> tr("Runs {0}, then sends STOP and stays off.", minutes(plan.runMinutes))
        else -> tr("Runs {0}, pauses {1}, repeats until STOP.", minutes(plan.runMinutes), minutes(plan.pauseMinutes))
    }

    /** Compact timer label for buttons: "No limit", "10 min, then stop", "10 min on, 5 min off". */
    fun timerSummary(plan: RunPlan): String = when {
        plan.isUnlimited -> tr("No limit")
        !plan.repeats -> tr("{0}, then stop", Durations.short(plan.runMinutes * 60))
        else -> tr("{0} on, {1} off", Durations.short(plan.runMinutes * 60), Durations.short(plan.pauseMinutes * 60))
    }

    private fun minutes(n: Int) = if (n == 1) tr("1 minute") else tr("{0} minutes", n)
}

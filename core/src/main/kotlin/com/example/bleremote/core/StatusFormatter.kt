package com.example.bleremote.core

import java.util.Locale

object Durations {
    /** Countdown text; rounds up so the display reaches 00:00 exactly at the end. */
    fun countdown(remainingMs: Long): String = clock((remainingMs.coerceAtLeast(0) + 999) / 1000)

    /** Elapsed-time text; rounds down. */
    fun elapsed(elapsedMs: Long): String = clock(elapsedMs.coerceAtLeast(0) / 1000)

    /** Compact length for descriptions: "30 s", "2 min", "1:30 min", "1 h 5 min". */
    fun short(seconds: Int): String = when {
        seconds < 60 -> "$seconds s"
        seconds % 60 != 0 && seconds < 3600 ->
            String.format(Locale.ROOT, "%d:%02d min", seconds / 60, seconds % 60)
        seconds < 3600 -> "${seconds / 60} min"
        else -> {
            val h = seconds / 3600
            val m = (seconds % 3600) / 60
            if (m == 0) "$h h" else "$h h $m min"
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
        SessionPhase.Idle -> "Idle"
        is SessionPhase.Active -> buildString {
            phase.title?.let { append(it).append(" · ") }
            append(names.label(phase.command))
            if (phase.title == null) append(" active")
            append(" · ")
            if (phase.endsAtMs == null) {
                append("no time limit · ").append(Durations.elapsed(nowMs - phase.startedAtMs))
            } else {
                append(Durations.countdown(phase.endsAtMs - nowMs)).append(" left")
            }
            phase.progress?.let { append(" · ").append(it) }
        }
        is SessionPhase.Paused -> buildString {
            phase.title?.let { append(it).append(" · ") }
            append("Paused")
            phase.resumesAtMs?.let { append(" · resumes in ").append(Durations.countdown(it - nowMs)) }
            phase.progress?.let { append(" · ").append(it) }
        }
        is SessionPhase.Stopping ->
            "Sending STOP · ${(phase.endsAtMs - nowMs).coerceAtLeast(0).plus(999) / 1000}s"
    }

    /**
     * Short title without a countdown (the notification shows a chronometer instead).
     * [discreet] hides mode and program names.
     */
    fun headline(phase: SessionPhase, names: ModeNames = ModeNames.DEFAULT, discreet: Boolean = false): String =
        when (phase) {
            SessionPhase.Idle -> "Idle"
            is SessionPhase.Active -> when {
                discreet -> "Running"
                phase.title != null -> "${phase.title} · ${names.label(phase.command)}"
                else -> "${names.label(phase.command)} active"
            }
            is SessionPhase.Paused -> if (discreet || phase.title == null) "Paused" else "${phase.title} · paused"
            is SessionPhase.Stopping -> if (discreet) "Stopping" else "Sending STOP"
        }

    /** "Auto-stop in 52:10" for the session limit. */
    fun limit(limitAtMs: Long, nowMs: Long): String = "Auto-stop in ${Durations.countdown(limitAtMs - nowMs)}"

    fun planSummary(plan: RunPlan): String = when {
        plan.isUnlimited -> "Runs until you tap STOP."
        !plan.repeats -> "Runs ${minutes(plan.runMinutes)}, then sends STOP and stays off."
        else -> "Runs ${minutes(plan.runMinutes)}, pauses ${minutes(plan.pauseMinutes)}, repeats until STOP."
    }

    /** Compact timer label for buttons: "No limit", "10 min, then stop", "10 min on, 5 min off". */
    fun timerSummary(plan: RunPlan): String = when {
        plan.isUnlimited -> "No limit"
        !plan.repeats -> "${Durations.short(plan.runMinutes * 60)}, then stop"
        else -> "${Durations.short(plan.runMinutes * 60)} on, ${Durations.short(plan.pauseMinutes * 60)} off"
    }

    private fun minutes(n: Int) = if (n == 1) "1 minute" else "$n minutes"
}

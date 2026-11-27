package com.example.bleremote.core

import java.util.Locale

object Durations {
    /** Countdown text; rounds up so the display reaches 00:00 exactly at the end. */
    fun countdown(remainingMs: Long): String = clock((remainingMs.coerceAtLeast(0) + 999) / 1000)

    /** Elapsed-time text; rounds down. */
    fun elapsed(elapsedMs: Long): String = clock(elapsedMs.coerceAtLeast(0) / 1000)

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

/** Human-readable text for the status line and the notification. */
object StatusFormatter {

    /** One-line status with live countdown, evaluated at [nowMs]. */
    fun status(phase: SessionPhase, nowMs: Long): String = when (phase) {
        SessionPhase.Idle -> "Idle"
        is SessionPhase.Active -> buildString {
            append(phase.command.label).append(" active · ")
            if (phase.endsAtMs == null) {
                append("no time limit · ").append(Durations.elapsed(nowMs - phase.startedAtMs))
            } else {
                append(Durations.countdown(phase.endsAtMs - nowMs)).append(" left")
                if (phase.plan.repeats) append(" · cycle ").append(phase.cycle)
            }
        }
        is SessionPhase.Paused ->
            "Paused · ${phase.command.label} resumes in ${Durations.countdown(phase.resumesAtMs - nowMs)}"
        is SessionPhase.Stopping ->
            "Sending STOP · ${(phase.endsAtMs - nowMs).coerceAtLeast(0).plus(999) / 1000}s"
    }

    /** Short title without a countdown (the notification shows a chronometer instead). */
    fun headline(phase: SessionPhase): String = when (phase) {
        SessionPhase.Idle -> "Idle"
        is SessionPhase.Active -> "${phase.command.label} active"
        is SessionPhase.Paused -> "Paused · ${phase.command.label} next"
        is SessionPhase.Stopping -> "Sending STOP"
    }

    fun planSummary(plan: RunPlan): String = when {
        plan.isUnlimited -> "Runs until you tap STOP."
        !plan.repeats -> "Runs ${minutes(plan.runMinutes)}, then sends STOP and stays off."
        else -> "Runs ${minutes(plan.runMinutes)}, pauses ${minutes(plan.pauseMinutes)}, repeats until STOP."
    }

    private fun minutes(n: Int) = if (n == 1) "1 minute" else "$n minutes"
}

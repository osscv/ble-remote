package com.example.bleremote.core

/** Everything the "now playing" card, notification and widget show, ready to display. */
data class NowPlaying(
    val kind: Kind,
    /** Mode or program name, or a state word. */
    val title: String,
    /** Big clock text (countdown, or elapsed time when there is no limit). */
    val clock: String?,
    /** What [clock] means: "left", "running", "until resume". */
    val clockLabel: String?,
    /** Secondary line, e.g. "Mode 3 · step 2 of 5". */
    val detail: String?,
    /** Progress through the current step, 0..1, or null when it has no end. */
    val progress: Float?,
    /** "Auto-stop in 52:10" while a session limit applies. */
    val limit: String?,
    /** The command being advertised, if any. */
    val command: Command?,
) {
    enum class Kind { IDLE, RUNNING, PAUSED, STOPPING }

    companion object {

        fun from(state: SessionState, nowMs: Long, names: ModeNames = ModeNames.DEFAULT): NowPlaying {
            val phase = state.phase
            val limit = state.limitAtMs
                ?.takeIf { phase !is SessionPhase.Idle }
                ?.let { StatusFormatter.limit(it, nowMs) }
            return when (phase) {
                SessionPhase.Idle -> NowPlaying(
                    kind = Kind.IDLE,
                    title = "Nothing running",
                    clock = null,
                    clockLabel = null,
                    detail = state.notice ?: "Tap a mode or program to start.",
                    progress = null,
                    limit = null,
                    command = null,
                )
                is SessionPhase.Active -> {
                    val label = names.label(phase.command)
                    val endsAt = phase.endsAtMs
                    NowPlaying(
                        kind = Kind.RUNNING,
                        title = phase.title ?: label,
                        clock = if (endsAt != null) {
                            Durations.countdown(endsAt - nowMs)
                        } else {
                            Durations.elapsed(nowMs - phase.startedAtMs)
                        },
                        clockLabel = if (endsAt != null) "left" else "running",
                        detail = if (phase.title != null) {
                            listOfNotNull(label, phase.progress).joinToString(" · ")
                        } else {
                            phase.progress ?: if (endsAt == null) "No time limit" else null
                        },
                        progress = endsAt?.let { fraction(phase.startedAtMs, it, nowMs) },
                        limit = limit,
                        command = phase.command,
                    )
                }
                is SessionPhase.Paused -> NowPlaying(
                    kind = Kind.PAUSED,
                    title = phase.title ?: "Paused",
                    clock = phase.resumesAtMs?.let { Durations.countdown(it - nowMs) },
                    clockLabel = phase.resumesAtMs?.let { "until resume" },
                    detail = listOfNotNull(if (phase.title != null) "Paused" else null, phase.progress)
                        .joinToString(" · ")
                        .ifEmpty { null },
                    progress = phase.resumesAtMs?.let { end -> phase.startedAtMs?.let { fraction(it, end, nowMs) } },
                    limit = limit,
                    command = null,
                )
                is SessionPhase.Stopping -> NowPlaying(
                    kind = Kind.STOPPING,
                    title = "Sending STOP",
                    clock = Durations.countdown(phase.endsAtMs - nowMs),
                    clockLabel = "left",
                    detail = "Then advertising turns off",
                    progress = phase.startedAtMs?.let { fraction(it, phase.endsAtMs, nowMs) },
                    limit = null,
                    command = Command.STOP_ALL,
                )
            }
        }

        private fun fraction(start: Long, end: Long, now: Long): Float =
            if (end <= start) 1f else ((now - start).toFloat() / (end - start)).coerceIn(0f, 1f)
    }
}

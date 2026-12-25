package com.osscv.bleremote.core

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
                    title = tr("Nothing running"),
                    clock = null,
                    clockLabel = null,
                    detail = state.notice ?: tr("Tap a mode or program to start."),
                    progress = null,
                    limit = null,
                    command = null,
                )
                is SessionPhase.Active -> {
                    val label = names.label(phase.command)
                    // A program with a known end counts down to it; otherwise the step does.
                    val programEnd = state.programEndsAtMs
                    val endsAt = programEnd ?: phase.endsAtMs
                    val startedAt = if (programEnd != null) state.programStartedAtMs ?: phase.startedAtMs else phase.startedAtMs
                    NowPlaying(
                        kind = Kind.RUNNING,
                        title = phase.title ?: label,
                        clock = if (endsAt != null) {
                            Durations.countdown(endsAt - nowMs)
                        } else {
                            Durations.elapsed(nowMs - phase.startedAtMs)
                        },
                        clockLabel = if (endsAt != null) tr("left") else tr("running"),
                        detail = if (phase.title != null) {
                            listOfNotNull(label, phase.progress).joinToString(" · ")
                        } else {
                            phase.progress ?: if (endsAt == null) tr("No time limit") else null
                        },
                        progress = endsAt?.let { fraction(startedAt, it, nowMs) },
                        limit = limit,
                        command = phase.command,
                    )
                }
                is SessionPhase.Paused -> if (state.tuned?.paused == true) {
                    // By the person: time stands still until they go on.
                    NowPlaying(
                        kind = Kind.PAUSED,
                        title = phase.title ?: tr("Paused"),
                        clock = state.tuned.leftMs?.let(Durations::countdown),
                        clockLabel = state.tuned.leftMs?.let { tr("left") },
                        detail = if (phase.title != null) tr("Paused") else null,
                        progress = null,
                        limit = limit,
                        command = null,
                    )
                } else {
                    val programEnd = state.programEndsAtMs
                    val resume = phase.resumesAtMs
                    if (programEnd != null) {
                        NowPlaying(
                            kind = Kind.PAUSED,
                            title = phase.title ?: tr("Paused"),
                            clock = Durations.countdown(programEnd - nowMs),
                            clockLabel = tr("left"),
                            detail = listOfNotNull(
                                if (resume != null) tr("Paused, back in {0}", Durations.countdown(resume - nowMs)) else tr("Paused"),
                                phase.progress,
                            ).joinToString(" · "),
                            progress = fraction(state.programStartedAtMs ?: phase.startedAtMs ?: nowMs, programEnd, nowMs),
                            limit = limit,
                            command = null,
                        )
                    } else {
                        NowPlaying(
                            kind = Kind.PAUSED,
                            title = phase.title ?: tr("Paused"),
                            clock = resume?.let { Durations.countdown(it - nowMs) },
                            clockLabel = resume?.let { tr("until resume") },
                            detail = listOfNotNull(if (phase.title != null) tr("Paused") else null, phase.progress)
                                .joinToString(" · ")
                                .ifEmpty { null },
                            progress = resume?.let { end -> phase.startedAtMs?.let { fraction(it, end, nowMs) } },
                            limit = limit,
                            command = null,
                        )
                    }
                }
                is SessionPhase.Stopping -> NowPlaying(
                    kind = Kind.STOPPING,
                    title = tr("Sending STOP"),
                    clock = Durations.countdown(phase.endsAtMs - nowMs),
                    clockLabel = tr("left"),
                    detail = tr("Then advertising turns off"),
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

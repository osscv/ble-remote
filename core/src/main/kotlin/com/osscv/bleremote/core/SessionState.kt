package com.osscv.bleremote.core

/**
 * What the run engine is doing. Timestamps are on a monotonic millisecond clock
 * (on Android: SystemClock.elapsedRealtime()).
 */
sealed interface SessionPhase {

    data object Idle : SessionPhase

    /** Advertising [command]. [endsAtMs] is null when the step has no time limit. */
    data class Active(
        val command: Command,
        val startedAtMs: Long,
        val endsAtMs: Long?,
        /** Program name, or null for a plain mode. */
        val title: String? = null,
        val progress: String? = null,
    ) : SessionPhase

    /** STOP was sent; nothing is advertised until [resumesAtMs] (null: until the next command). */
    data class Paused(
        val resumesAtMs: Long?,
        val title: String? = null,
        val progress: String? = null,
        val startedAtMs: Long? = null,
    ) : SessionPhase

    /** Advertising the STOP packet until [endsAtMs]. */
    data class Stopping(val endsAtMs: Long, val startedAtMs: Long? = null) : SessionPhase
}

data class SessionState(
    val phase: SessionPhase = SessionPhase.Idle,
    /** Last advertising problem, or null when everything is fine. */
    val error: String? = null,
    /** Informational message, e.g. why the last session ended. */
    val notice: String? = null,
    /** When the session limit will force a stop, or null if there is no limit. */
    val limitAtMs: Long? = null,
    /** When the current program started and will end, or null if it plays until stopped. */
    val programStartedAtMs: Long? = null,
    val programEndsAtMs: Long? = null,
    /** Recent and upcoming levels for the animated wave, or null when idle. */
    val wave: LiveWave? = null,
    /** What every point is doing, when there is more than one. */
    val points: List<PointLevel> = emptyList(),
    /** What the person changed about the program, or null when it cannot be changed from the player. */
    val tuned: Tuned? = null,
)

package com.example.bleremote.core

/**
 * What the run controller is doing. Timestamps are on a monotonic millisecond clock
 * (on Android: SystemClock.elapsedRealtime()).
 */
sealed interface SessionPhase {

    data object Idle : SessionPhase

    /** Advertising [command]. [endsAtMs] is null when there is no time limit. */
    data class Active(
        val command: Command,
        val plan: RunPlan,
        val cycle: Int,
        val startedAtMs: Long,
        val endsAtMs: Long?,
    ) : SessionPhase

    /** Between runs of a repeating plan; nothing is advertised. */
    data class Paused(
        val command: Command,
        val plan: RunPlan,
        val cycle: Int,
        val resumesAtMs: Long,
    ) : SessionPhase

    /** Advertising the STOP packet until [endsAtMs]. */
    data class Stopping(val endsAtMs: Long) : SessionPhase
}

data class SessionState(
    val phase: SessionPhase = SessionPhase.Idle,
    /** Last advertising problem, or null when everything is fine. */
    val error: String? = null,
)

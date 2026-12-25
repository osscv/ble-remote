package com.osscv.bleremote.control

import com.osscv.bleremote.core.LiveWave
import com.osscv.bleremote.core.PointLevel
import com.osscv.bleremote.core.SessionGate
import com.osscv.bleremote.core.SessionPhase
import com.osscv.bleremote.core.SessionState
import com.osscv.bleremote.core.Tuned
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Single source of truth for the current session, observed by the UI, tile and widget. */
object SessionStore {
    private val mutableState = MutableStateFlow(SessionState())
    val state: StateFlow<SessionState> = mutableState.asStateFlow()

    val phase: SessionPhase get() = mutableState.value.phase

    val isActive: Boolean get() = phase !is SessionPhase.Idle

    /** Decides who may keep playing; makes STOP final. Main thread only. */
    val gate = SessionGate()

    /** Tasks done and given in the current guided session, for its record. */
    var tasks: Pair<Int, Int> = 0 to 0

    /** Sets the phase and, when given, the wave; going idle clears both with the program times. */
    fun setPhase(phase: SessionPhase, wave: LiveWave? = null) = mutableState.update {
        if (phase is SessionPhase.Idle) {
            it.copy(phase = phase, wave = null, programStartedAtMs = null, programEndsAtMs = null, points = emptyList(), tuned = null)
        } else {
            it.copy(phase = phase, wave = wave ?: it.wave)
        }
    }

    fun setProgramTimes(startedAtMs: Long?, endsAtMs: Long?) =
        mutableState.update { it.copy(programStartedAtMs = startedAtMs, programEndsAtMs = endsAtMs) }

    fun setPoints(points: List<PointLevel>) = mutableState.update { if (it.points == points) it else it.copy(points = points) }

    fun setTuned(tuned: Tuned?) = mutableState.update { if (it.tuned == tuned) it else it.copy(tuned = tuned) }

    fun setError(message: String?) = mutableState.update { it.copy(error = message) }

    fun setNotice(message: String?) = mutableState.update { it.copy(notice = message) }

    fun setLimit(limitAtMs: Long?) = mutableState.update { it.copy(limitAtMs = limitAtMs) }
}

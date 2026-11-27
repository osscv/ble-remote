package com.example.bleremote.control

import com.example.bleremote.core.SessionPhase
import com.example.bleremote.core.SessionState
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

    fun setPhase(phase: SessionPhase) = mutableState.update { it.copy(phase = phase) }

    fun setError(message: String?) = mutableState.update { it.copy(error = message) }

    fun setNotice(message: String?) = mutableState.update { it.copy(notice = message) }

    fun setLimit(limitAtMs: Long?) = mutableState.update { it.copy(limitAtMs = limitAtMs) }
}

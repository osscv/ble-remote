package com.example.bleremote.control

import com.example.bleremote.core.SessionPhase
import com.example.bleremote.core.SessionState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Single source of truth for the current session, observed by the UI. */
object SessionStore {
    private val mutableState = MutableStateFlow(SessionState())
    val state: StateFlow<SessionState> = mutableState.asStateFlow()

    val phase: SessionPhase get() = mutableState.value.phase

    fun setPhase(phase: SessionPhase) = mutableState.update { it.copy(phase = phase) }

    fun setError(message: String?) = mutableState.update { it.copy(error = message) }
}

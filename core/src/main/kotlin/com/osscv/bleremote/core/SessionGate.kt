package com.osscv.bleremote.core

/**
 * Makes STOP final. A person starting something opens a session and gets its id; sources
 * that keep sending on their own (tilt, sound, the guide, a slider on another phone) may
 * only continue the session they belong to. Once that session is stopped, ended by
 * auto-stop or replaced, their updates are refused, so nothing can start again by itself.
 *
 * Used from one thread.
 */
class SessionGate {

    enum class State { IDLE, OPEN, STOPPING }

    var state: State = State.IDLE
        private set

    /** Id of the current session, or 0 when none is open. */
    var current: Long = 0
        private set

    private var lastId = 0L

    /** The id the next [open] gives, so that a start can carry it. */
    val next: Long get() = lastId + 1

    /** Counts STOPs. Whoever has to wait before starting something looks whether it is still the same. */
    var stops: Long = 0
        private set

    /** Opens a session on a person's request, replacing any other. Returns its id. */
    fun open(): Long {
        lastId++
        current = lastId
        state = State.OPEN
        return current
    }

    /** True while session [id] is still the open one. */
    fun mayContinue(id: Long): Boolean = state == State.OPEN && id != 0L && id == current

    /** STOP was requested: no more updates from anyone. */
    fun stopping() {
        stops++
        state = State.STOPPING
        current = 0
    }

    /** Session [id] came to its end. One that was opened a moment ago goes on. */
    fun ended(id: Long) {
        if (state == State.OPEN && current != id) return
        state = State.STOPPING
        current = 0
    }

    /** The STOP sequence is over. Does nothing if a new session was opened meanwhile. */
    fun closed() {
        if (state == State.OPEN) return
        state = State.IDLE
        current = 0
    }
}

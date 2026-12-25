package com.osscv.bleremote.core

import kotlinx.serialization.Serializable

/** What people who joined can do. */
enum class ShareMode(val labelEn: String, val aboutEn: String) {
    CONTROL("One-way control", "They control your device. Theirs stays off."),
    SYNC("Two-way sync", "Everyone who turns it on plays along on their own device, and anyone can change it."),
    WATCH("Only watch", "They see what plays and can chat, but change nothing.");

    val label: String get() = tr(labelEn)
    val about: String get() = tr(aboutEn)
}

/** One message in the chat between everyone who is connected. Kept only while sharing is on. */
@Serializable
data class PartyMessage(val id: Int, val from: Int, val name: String, val text: String)

/** The chat of a shared session. Nothing is stored; it is gone when sharing ends. Thread-safe. */
class PartyChat {
    private val messages = ArrayDeque<PartyMessage>()
    private var nextId = 1

    val last: Int @Synchronized get() = nextId - 1

    /** False when there was nothing to say. */
    @Synchronized
    fun say(from: Int, name: String, text: String): Boolean {
        val clean = text.filter { !it.isISOControl() || it == '\n' }.trim().take(MAX_TEXT)
        if (clean.isEmpty()) return false
        messages.addLast(PartyMessage(nextId++, from, name, clean))
        if (messages.size > MAX) messages.removeFirst()
        return true
    }

    @Synchronized
    fun after(id: Int): List<PartyMessage> = messages.filter { it.id > id }

    @Synchronized
    fun clear() = messages.clear()

    companion object {
        const val HOST = 0
        const val MAX_TEXT = 500
        private const val MAX = 200
    }
}

/**
 * Passes the few notes two sides exchange to set up a video call, each kept until it is
 * picked up. The call itself goes directly from device to device, not through here.
 */
class CallNotes {
    private val toHost = ArrayDeque<Pair<Int, String>>()
    private val toGuest = mutableMapOf<Int, ArrayDeque<String>>()

    @Synchronized
    fun fromGuest(id: Int, note: String) {
        if (toHost.size < MAX) toHost.addLast(id to note)
    }

    @Synchronized
    fun fromHost(id: Int, note: String) {
        toGuest.getOrPut(id) { ArrayDeque() }.let { if (it.size < MAX) it.addLast(note) }
    }

    @Synchronized
    fun forHost(): List<Pair<Int, String>> = toHost.toList().also { toHost.clear() }

    @Synchronized
    fun forGuest(id: Int): List<String> = toGuest.remove(id)?.toList().orEmpty()

    @Synchronized
    fun clear() {
        toHost.clear()
        toGuest.clear()
    }

    private companion object {
        const val MAX = 50
    }
}

/** Something a shared session waits for the person at the phone to answer. */
data class PartyQuestion(val id: Int, val from: String, val text: String, val options: List<String>, val answer: String? = null)

/** Questions from another AI to the person, answered on the phone. Thread-safe. */
class PartyQuestions {
    private val all = ArrayDeque<PartyQuestion>()
    private var nextId = 1

    @Synchronized
    fun ask(from: String, text: String, options: List<String>): Int {
        val q = PartyQuestion(nextId++, from.take(24), text.trim().take(300), options.map { it.trim().take(60) }.filter { it.isNotEmpty() }.distinct().take(6))
        all.addLast(q)
        if (all.size > 20) all.removeFirst()
        return q.id
    }

    /** The oldest one still open. */
    val open: PartyQuestion? @Synchronized get() = all.firstOrNull { it.answer == null }

    @Synchronized
    fun answer(id: Int, text: String) {
        val i = all.indexOfFirst { it.id == id }
        if (i >= 0 && all[i].answer == null) all[i] = all[i].copy(answer = text.trim().take(300))
    }

    @Synchronized
    fun get(id: Int): PartyQuestion? = all.firstOrNull { it.id == id }

    /** Nobody needs an answer to it any more. */
    @Synchronized
    fun drop(id: Int) {
        all.removeAll { it.id == id }
    }

    @Synchronized
    fun clear() = all.clear()
}

/**
 * Two-way sync on the side that joined: turns what the other phone plays into what this
 * one plays along, never above its own limit. It goes quiet by itself when the connection
 * is gone, and after STOP here it stays off until it is turned on again.
 */
class SyncFollower(var maxLevel: Int = Command.MODE_COUNT) {

    sealed interface Do {
        /** Play [level]; 0 is a pause. */
        data class Play(val level: Int) : Do
        data object Stop : Do
    }

    private var playing: Int? = null
    private var heardMs = 0L
    var on = false
        private set

    fun turnOn(nowMs: Long) {
        on = true
        playing = null
        heardMs = nowMs
    }

    /** STOP here, or switched off. */
    fun turnOff() {
        on = false
        playing = null
    }

    /** What to do after hearing [state], or null when nothing changes. */
    fun heard(state: LanState, nowMs: Long): Do? {
        heardMs = nowMs
        if (!on) return null
        val level = when {
            state.mode != ShareMode.SYNC -> null
            state.kind == "running" || state.kind == "paused" -> (state.level ?: 0).coerceIn(0, maxLevel.coerceIn(1, Command.MODE_COUNT))
            else -> null
        }
        if (level == playing) return null
        val was = playing
        playing = level
        return when {
            level != null -> Do.Play(level)
            was != null -> Do.Stop
            else -> null
        }
    }

    /** Call now and then: without a word from the other side for a while, this side stops. */
    fun tick(nowMs: Long): Do? {
        if (!on || playing == null || nowMs - heardMs < SILENCE_MS) return null
        playing = null
        return Do.Stop
    }

    companion object {
        const val SILENCE_MS = 8_000L
    }
}

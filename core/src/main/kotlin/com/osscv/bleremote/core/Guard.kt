package com.osscv.bleremote.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** A situation in which nothing should be playing. */
enum class Interruption(val labelEn: String, val reasonEn: String) {
    RINGING("The phone rings", "because the phone rang"),
    CALL("On a call or in an online meeting", "because you are on a call"),
    MEETING("A calendar event is on", "because an event in your calendar started"),
    HEADPHONES("Headphones are unplugged", "because the headphones came off"),
    FACE_DOWN("The phone is turned face down", "because the phone was turned face down"),
    KEYS("Volume down is pressed twice", "with the volume key"),
    ;

    val label: String get() = tr(labelEn)
    val reason: String get() = tr(reasonEn)

    /** It goes on for a while, so starting is prevented too; the others are a single moment. */
    val lasts: Boolean get() = this == RINGING || this == CALL || this == MEETING
}

/** Which interruptions stop what plays. Calls are on from the start, the rest is for the person to choose. */
@Serializable
data class GuardSettings(val on: Set<String> = setOf(Interruption.RINGING.name, Interruption.CALL.name)) {
    fun has(i: Interruption) = i.name in on
    fun with(i: Interruption, enabled: Boolean) = copy(on = if (enabled) on + i.name else on - i.name)

    companion object {
        private val json = Json { ignoreUnknownKeys = true }
        fun encode(s: GuardSettings): String = json.encodeToString(s)

        /** Damaged settings fall back to the safe ones, never to "nothing stops". */
        fun decode(text: String?): GuardSettings = text?.let { runCatching { json.decodeFromString<GuardSettings>(it) }.getOrNull() } ?: GuardSettings()
    }
}

/** Who wants to start something. */
enum class Starter { PERSON, AUTOMATIC, GUEST }

/** Decides when to stop and what may start. It never starts anything again by itself. */
class Guard(private val settings: GuardSettings) {
    private var active = emptySet<Interruption>()

    /** Tells what is going on now; returns why to stop, if something just began that should stop it. */
    fun update(now: Set<Interruption>): Interruption? {
        val begun = now.filter { it !in active && settings.has(it) }
        active = now.filter { it.lasts }.toSet()
        return begun.minByOrNull { it.ordinal }
    }

    companion object {
        /** Why [starter] may not start now, or null. A person may, after being asked (see [question]). */
        fun blocks(settings: GuardSettings, now: Set<Interruption>, starter: Starter): Interruption? =
            if (starter == Starter.PERSON) null else question(settings, now)

        fun question(settings: GuardSettings, now: Set<Interruption>): Interruption? =
            now.filter { it.lasts && settings.has(it) }.minByOrNull { it.ordinal }
    }
}

/** Two presses of the same key shortly after each other. */
class DoublePress(private val withinMs: Long = 600) {
    private var last = Long.MIN_VALUE / 2

    fun press(nowMs: Long): Boolean {
        val twice = nowMs - last <= withinMs
        last = if (twice) Long.MIN_VALUE / 2 else nowMs
        return twice
    }
}

/** Notices the phone being turned from any other position to lie on its screen, and staying there for a moment. */
class FaceDown(private val holdMs: Long = 500) {
    private var wasUp = false
    private var since: Long? = null
    private var told = false

    /** [z] is the acceleration out of the screen: about +9.8 lying on its back, -9.8 on its screen. */
    fun feed(z: Float, nowMs: Long): Boolean {
        if (z > -5f) {
            // It has to have been another way up first: starting something on a phone that lies face down is fine.
            wasUp = true
            since = null
            told = false
            return false
        }
        if (z > -8f || !wasUp || told) return false
        val start = since ?: nowMs.also { since = it }
        if (nowMs - start < holdMs) return false
        told = true
        return true
    }
}

/** A calendar event, as far as the app looks at it. */
data class BusyTime(val startMs: Long, val endMs: Long, val allDay: Boolean, val busy: Boolean, val declined: Boolean) {
    /** All-day entries (holidays, birthdays) and events shown as free are not meetings. */
    fun isMeeting(nowMs: Long) = busy && !declined && !allDay && nowMs in startMs until endMs
}

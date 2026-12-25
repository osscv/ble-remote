package com.osscv.bleremote.core

import kotlin.random.Random

/** What the guide can notice, each switched on by the person. */
enum class Sense { VOICE, CAMERA, MOTION }

/** One look at the person: everything is optional and measured on the phone. */
data class Glimpse(
    /** A face is in view; null when the camera is off. */
    val face: Boolean? = null,
    /** 0 (still) to 1 (moving a lot); from the camera, or the phone itself when it is held. */
    val movement: Float? = null,
    /** 0..1. */
    val smile: Float? = null,
    val eyesClosed: Boolean? = null,
    /** 0..100 loudness. */
    val loudness: Int? = null,
) {
    /** For the model, e.g. "in view, still, smiling, quiet". */
    fun describe(): String? = listOfNotNull(
        face?.let { if (it) tr("in view") else tr("not in view") },
        movement?.let { if (it < STILL) tr("still") else if (it > MOVING) tr("moving a lot") else tr("moving a little") },
        smile?.takeIf { it > SMILE }?.let { tr("smiling") },
        eyesClosed?.takeIf { it }?.let { tr("eyes closed") },
        loudness?.let { if (it < QUIET) tr("quiet") else if (it > 60) tr("loud") else null },
    ).joinToString(", ").ifEmpty { null }

    companion object {
        const val STILL = 0.12f
        const val MOVING = 0.35f
        const val SMILE = 0.5f
        const val QUIET = 30
    }
}

/** Something to do while the session plays, checked by what the phone notices. */
enum class TaskKind(val textEn: String, val needs: Sense) {
    STILL("Stay completely still", Sense.MOTION),
    MOVE("Keep moving", Sense.MOTION),
    QUIET("Stay quiet", Sense.VOICE),
    LOOK("Keep looking at the phone", Sense.CAMERA),
    EYES("Close your eyes and relax", Sense.CAMERA),
    SMILE("Hold a smile", Sense.CAMERA),
    ;

    val text: String get() = tr(textEn)

    /** Whether [g] fulfils the task right now; null when it cannot be told. */
    fun met(g: Glimpse): Boolean? = when (this) {
        STILL -> g.movement?.let { it < Glimpse.STILL * 1.5f }
        MOVE -> g.movement?.let { it > Glimpse.STILL * 1.5f }
        QUIET -> g.loudness?.let { it < Glimpse.QUIET + 10 }
        LOOK -> g.face?.let { it && g.eyesClosed != true }
        EYES -> g.eyesClosed
        SMILE -> g.smile?.let { it > Glimpse.SMILE * 0.8f }
    }
}

data class CoachTask(val kind: TaskKind, val seconds: Int) {
    val text: String get() = tr("{0} for {1}", kind.text, Durations.short(seconds))

    companion object {
        /** A task that the switched-on senses can check, different from [previous]; harder ones come later. */
        fun pick(senses: Set<Sense>, previous: TaskKind?, done: Int, random: Random): CoachTask? {
            val kinds = TaskKind.entries.filter { it.needs in senses }
            val kind = (kinds.filter { it != previous }.ifEmpty { kinds }).randomOrNull(random) ?: return null
            val base = when (kind) {
                TaskKind.SMILE -> 10
                TaskKind.LOOK, TaskKind.QUIET -> 20
                else -> 15
            }
            return CoachTask(kind, (base + 5 * done.coerceAtMost(6)))
        }
    }
}

/** Follows a task: the time only counts while it is being done, short slips are forgiven. */
class TaskTracker(val task: CoachTask, private val startMs: Long) {

    enum class State { RUNNING, DONE, MISSED }

    var state = State.RUNNING
        private set
    private var heldMs = 0L
    private var lastMs = startMs
    private var slipMs = 0L

    val progress: Float get() = (heldMs / (task.seconds * 1000f)).coerceIn(0f, 1f)

    /** True while the person is doing it right now. */
    var onTrack = false
        private set

    fun feed(g: Glimpse, nowMs: Long): State {
        if (state != State.RUNNING) return state
        val dt = (nowMs - lastMs).coerceIn(0, 1_000)
        lastMs = nowMs
        val met = task.kind.met(g)
        if (met == true) {
            slipMs = 0
            heldMs += dt
        } else if (met == false) {
            slipMs += dt
            // After a real break, progress slowly drains instead of being lost at once.
            if (slipMs > SLIP_MS) heldMs = (heldMs - dt).coerceAtLeast(0)
        }
        onTrack = met == true || (met == false && slipMs <= SLIP_MS)
        if (heldMs >= task.seconds * 1000L) {
            state = State.DONE
        } else if (nowMs - startMs > LEAD_IN_MS + task.seconds * 3_000L) {
            state = State.MISSED
        }
        return state
    }

    private companion object {
        const val SLIP_MS = 1_200L
        const val LEAD_IN_MS = 5_000L
    }
}

/** Nodding and shaking the head as "yes" and "no", from where the nose points. */
class HeadGestures {

    enum class Gesture { NOD, SHAKE }

    private val samples = ArrayDeque<Triple<Long, Float, Float>>()
    private var quietUntil = 0L

    /** [yaw] and [pitch]: nose position relative to the eyes, in eye distances. */
    fun feed(yaw: Float, pitch: Float, nowMs: Long): Gesture? {
        samples.addLast(Triple(nowMs, yaw, pitch))
        while (samples.isNotEmpty() && nowMs - samples.first().first > WINDOW_MS) samples.removeFirst()
        if (nowMs < quietUntil || samples.size < 6) return null
        val shakes = swings(samples.map { it.second }, YAW_SWING)
        val nods = swings(samples.map { it.third }, PITCH_SWING)
        val gesture = when {
            shakes >= SWINGS && shakes > nods -> Gesture.SHAKE
            nods >= SWINGS && nods > shakes -> Gesture.NOD
            else -> return null
        }
        samples.clear()
        quietUntil = nowMs + COOLDOWN_MS
        return gesture
    }

    fun reset() = samples.clear()

    /** How often the value turned around after moving by at least [amount]. */
    private fun swings(values: List<Float>, amount: Float): Int {
        var count = 0
        var direction = 0
        var low = values.first()
        var high = low
        for (v in values) {
            low = minOf(low, v)
            high = maxOf(high, v)
            if (direction <= 0 && v - low >= amount) {
                direction = 1
                count++
                high = v
            } else if (direction >= 0 && high - v >= amount) {
                direction = -1
                count++
                low = v
            }
            // Only the extreme in the current direction matters for the next turn.
            if (direction > 0) low = minOf(v, high) else if (direction < 0) high = maxOf(v, low)
            if (direction > 0) high = maxOf(high, v)
            if (direction < 0) low = minOf(low, v)
        }
        return count
    }

    private companion object {
        const val WINDOW_MS = 1_600L
        const val COOLDOWN_MS = 1_500L
        const val YAW_SWING = 0.16f
        const val PITCH_SWING = 0.11f
        const val SWINGS = 3
    }
}

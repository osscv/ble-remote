package com.osscv.bleremote.core

import kotlinx.serialization.Serializable

/** One wish in the queue: control for a while, or a program to be played. */
data class QueueEntry(
    val id: Int,
    /** Who asked: a guest's number, an AI's id, or "host". */
    val who: String,
    val name: String,
    val seconds: Int,
    /** Null: live control. */
    val title: String? = null,
    val program: ProgramSpec? = null,
    /** An AI character takes this turn. */
    val ai: Boolean = false,
)

/** What everybody sees of an entry. */
@Serializable
data class QueueLine(
    val id: Int,
    val name: String,
    val what: String,
    /** Seconds left for the one playing; for the others, seconds until their turn. */
    val seconds: Int,
    val now: Boolean,
    val mine: Boolean = false,
    val ai: Boolean = false,
)

/**
 * Several people, or several AI characters, take turns. Wishes wait in line; the first one
 * plays until its time is over, then the next follows. Pure bookkeeping: the caller starts
 * and stops things when [tick] says that the turn has changed. Thread-safe.
 */
class ControlQueue(turnSeconds: Int = 120) {
    var turnSeconds: Int = turnSeconds
        @Synchronized set(value) {
            field = value.coerceIn(MIN_TURN, MAX_TURN)
        }

    private val waiting = ArrayDeque<QueueEntry>()
    private var endsAt = 0L
    private var nextId = 1
    var current: QueueEntry? = null
        private set

    val isEmpty: Boolean @Synchronized get() = current == null && waiting.isEmpty()

    /** Adds a wish. Returns why not, or null. */
    @Synchronized
    fun ask(who: String, name: String, title: String? = null, program: ProgramSpec? = null, seconds: Int? = null, ai: Boolean = false): String? {
        val mine = waiting.count { it.who == who }
        if (mine >= MAX_EACH) return tr("You already have {0} turns waiting", MAX_EACH)
        if (program == null && !ai && waiting.any { it.who == who && it.program == null }) return tr("You are already in line")
        if (waiting.size >= MAX_ALL) return tr("The line is full")
        val length = (seconds ?: program?.let(ProgramLength::seconds) ?: turnSeconds).coerceIn(MIN_TURN, MAX_TURN)
        waiting.addLast(QueueEntry(nextId++, who, name.take(24), length, title?.take(60), program, ai))
        return null
    }

    /** Starts the next turn when the last one is over. Returns true when somebody else is on now (or nobody). */
    @Synchronized
    fun tick(nowMs: Long): Boolean {
        val was = current
        if (was != null && nowMs < endsAt) return false
        if (was == null && waiting.isEmpty()) return false
        next(nowMs)
        return true
    }

    private fun next(nowMs: Long) {
        current = waiting.removeFirstOrNull()
        endsAt = current?.let { nowMs + it.seconds * 1_000L } ?: 0
    }

    /** Ends the turn that is on, whoever has it. */
    @Synchronized
    fun skip(nowMs: Long) = next(nowMs)

    /** [who] ends their own turn early. */
    @Synchronized
    fun finish(who: String, nowMs: Long): Boolean {
        if (current?.who != who) return false
        next(nowMs)
        return true
    }

    @Synchronized
    fun extend(seconds: Int) {
        if (current != null) endsAt += seconds.coerceIn(0, MAX_TURN) * 1_000L
    }

    /** Takes a waiting wish out; [who] null means the host does it. */
    @Synchronized
    fun remove(id: Int, who: String? = null): Boolean = waiting.removeAll { it.id == id && (who == null || it.who == who) }

    /** Moves a wish to the front. */
    @Synchronized
    fun first(id: Int) {
        val e = waiting.firstOrNull { it.id == id } ?: return
        waiting.remove(e)
        waiting.addFirst(e)
    }

    /** Someone left: their wishes go too. Returns true if it was their turn. */
    @Synchronized
    fun leave(who: String, nowMs: Long): Boolean {
        waiting.removeAll { it.who == who }
        return finish(who, nowMs)
    }

    /** Like [leave], for everyone [who] says yes to. */
    @Synchronized
    fun leaveAll(nowMs: Long, who: (String) -> Boolean): Boolean {
        waiting.removeAll { who(it.who) }
        return current?.let { who(it.who) && finish(it.who, nowMs) } ?: false
    }

    /** STOP: nothing that was waiting plays any more. */
    @Synchronized
    fun clear() {
        waiting.clear()
        current = null
        endsAt = 0
    }

    @Synchronized
    fun mayControl(who: String) = current?.who == who

    @Synchronized
    fun leftSeconds(nowMs: Long): Int = if (current == null) 0 else ((endsAt - nowMs + 999) / 1_000).toInt().coerceAtLeast(0)

    /** The line as [who] sees it. */
    @Synchronized
    fun lines(nowMs: Long, who: String? = null): List<QueueLine> {
        var until = leftSeconds(nowMs)
        val first = current?.let { QueueLine(it.id, it.name, it.title ?: LIVE, until, true, it.who == who, it.ai) }
        return listOfNotNull(first) + waiting.map { e ->
            QueueLine(e.id, e.name, e.title ?: LIVE, until, false, e.who == who, e.ai).also { until += e.seconds }
        }
    }

    companion object {
        const val MIN_TURN = 15
        const val MAX_TURN = 30 * 60
        const val MAX_EACH = 3
        const val MAX_ALL = 20
        val LIVE get() = tr("Live control")
    }
}

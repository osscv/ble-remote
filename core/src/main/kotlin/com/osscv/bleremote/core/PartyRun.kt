package com.osscv.bleremote.core

import kotlin.random.Random

/** What a shared session needs from the phone. */
interface PartyPlayer {
    /** Starts [program] for someone who joined. */
    fun start(program: ProgramSpec, ai: Boolean): Boolean

    /** Changes the level (one, or one for every part) of what was started for them, or starts it. */
    fun level(levels: List<Int>): Boolean

    /** STOP, pressed by someone who joined. */
    fun stop(): Boolean

    /** Ends what was started for someone who joined; what the person started themselves goes on. */
    fun end()

    /** Why nothing may start by itself now (a call, a meeting, quiet hours), or null. */
    fun blocked(): String?

    /** Something the person at the phone started plays: the next turn and other AIs leave it alone. */
    fun busy(): Boolean = false
}

/**
 * The rules of a shared session, however people are connected: who may change something,
 * whose turn it is, and that STOP ends it for everybody. The person at the phone is always
 * allowed. Not thread-safe except for the chat; the app calls it on one thread.
 */
class PartyRun(private val player: PartyPlayer, private val random: Random = Random.Default, private val clock: () -> Long) {
    val queue = ControlQueue()
    val chat = PartyChat()
    val questions = PartyQuestions()
    val notes = CallNotes()

    var mode = ShareMode.CONTROL
        set(value) {
            field = value
            // Whoever may only watch has no turn any more either.
            if (value == ShareMode.WATCH && queue.leaveAll(clock()) { it.startsWith(GUEST) }) changed()
        }
    var maxLevel = Command.MODE_COUNT

    /** The person pressed STOP: nobody else starts anything until they allow it again. */
    var held = false
        private set

    var turns = false
        set(value) {
            if (field == value) return
            field = value
            if (!value) endTurns()
        }

    private class Player(val persona: Persona, val seconds: Int)

    /** AI characters that keep taking turns. */
    private val players = linkedMapOf<String, Player>()
    private var aiUntil = 0L

    val aiPlayers: List<Persona> get() = players.values.map { it.persona }

    /** Why [who] cannot change anything now, or null. */
    fun refusal(who: String): String? = when {
        held -> HELD
        mode == ShareMode.WATCH && who != MCP -> tr("You can only watch")
        else -> player.blocked() ?: if (turns && !queue.isEmpty && !queue.mayControl(who)) tr("It is not your turn yet") else null
    }

    fun mayControl(who: String) = !held && (mode != ShareMode.WATCH || who == MCP) && (!turns || queue.isEmpty || queue.mayControl(who))

    /** Plays [program] now, or puts it in the line when people take turns. */
    fun play(program: ProgramSpec, who: String, name: String): String? {
        if (who == MCP && player.busy()) return BUSY
        val capped = program.capped(maxLevel)
        if (turns && !held && mode != ShareMode.WATCH && !(queue.mayControl(who))) return turn(who, name, capped)
        return refusal(who) ?: if (player.start(capped, false)) null else FAILED
    }

    fun level(levels: List<Int>, who: String, name: String): String? {
        if (who == MCP && player.busy()) return BUSY
        // Nobody is waiting: touching it is enough to get a turn.
        if (turns && !held && mode != ShareMode.WATCH && queue.isEmpty && levels.any { it > 0 }) turn(who, name, null)
        return refusal(who) ?: if (player.level(levels.map { it.coerceIn(0, maxLevel) })) null else FAILED
    }

    /** STOP always works, for everybody, and nothing that was waiting plays any more. */
    fun stop(who: String): String? {
        clearLine()
        return if (player.stop()) null else FAILED
    }

    /** STOP on the phone itself. */
    fun hold() {
        clearLine()
        held = true
    }

    fun allowAgain() {
        held = false
    }

    // --- Turns ---

    fun turn(who: String, name: String, program: ProgramSpec? = null, seconds: Int? = null): String? {
        if (held) return HELD
        if (mode == ShareMode.WATCH) return tr("You can only watch")
        if (!turns) return tr("Taking turns is off")
        return queue.ask(who, name, program?.name, program, seconds) ?: run { tick(); null }
    }

    fun leaveTurn(who: String, id: Int?) {
        if (id != null && queue.remove(id, who)) return
        if (id == null || queue.current?.id == id) if (queue.finish(who, clock())) changed()
    }

    /** An AI character joins the line and comes back round after round, for [totalMinutes] at most. */
    fun addPlayer(persona: Persona, seconds: Int, totalMinutes: Int): String? {
        if (held) return HELD
        if (players.size >= MAX_PLAYERS) return tr("Four characters are enough")
        turns = true
        if (players.isEmpty()) aiUntil = clock() + totalMinutes.coerceIn(1, 240) * 60_000L
        val problem = queue.ask(AI + persona.id, persona.name, tr("plays for you"), seconds = seconds, ai = true)
        if (problem != null) return problem
        players[AI + persona.id] = Player(persona, seconds)
        tick()
        return null
    }

    fun removePlayer(persona: Persona) {
        players.remove(AI + persona.id)
        if (queue.leave(AI + persona.id, clock())) changed()
    }

    /** Someone left or was sent away. */
    fun gone(who: String) {
        if (queue.leave(who, clock())) changed()
    }

    /** The person at the phone ends the turn that is on. */
    fun skip() {
        queue.skip(clock())
        changed()
    }

    /** Call every second. */
    fun tick() {
        val before = queue.current
        if (!turns || !queue.tick(clock())) return
        if (before != null && before.ai) again(before)
        // An AI character alone in the line comes back at once.
        if (queue.current == null) queue.tick(clock())
        changed()
    }

    private fun again(entry: QueueEntry) {
        val p = players[entry.who] ?: return
        if (clock() >= aiUntil) {
            players.remove(entry.who)
            chat.say(AI_NUMBER, p.persona.name, tr("That was my last turn. Thank you!"))
        } else {
            queue.ask(entry.who, entry.name, tr("plays for you"), seconds = p.seconds, ai = true)
        }
    }

    private fun changed() {
        val now = queue.current
        if (now == null) {
            player.end()
            return
        }
        val p = players[now.who]
        val program = when {
            p != null -> Autopilot.program(style(p.persona.manner), now.seconds, minOf(maxLevel, p.persona.maxLevel), random = random).copy(name = p.persona.name)
            now.program != null -> ProgramLength.fit(now.program.capped(maxLevel), now.seconds)
            else -> null
        }
        if (program == null) {
            player.end()
            chat.say(SYSTEM, "", tr("Now: {0}, {1}", now.name, Durations.short(now.seconds)))
            return
        }
        // It takes over from whoever was before without a STOP in between, so the session and its time limit go on.
        val blocked = player.blocked() ?: if (player.busy()) BUSY else null
        if (blocked != null || !player.start(program, now.ai)) {
            player.end()
            chat.say(SYSTEM, "", blocked ?: FAILED)
            return
        }
        if (p != null) chat.say(AI_NUMBER, p.persona.name, LINES.getValue(p.persona.manner).random(random)) else chat.say(SYSTEM, "", tr("Now: \"{0}\" for {1}", program.name, now.name))
    }

    private fun clearLine() {
        players.clear()
        queue.clear()
    }

    private fun endTurns() {
        val on = !queue.isEmpty
        clearLine()
        if (on) player.end()
    }

    companion object {
        const val HOST = "host"
        const val MCP = "mcp"
        private const val AI = "ai:"
        private const val GUEST = "guest:"
        const val AI_NUMBER = -1
        const val SYSTEM = -2
        const val MAX_PLAYERS = 4
        val HELD get() = tr("Control is on hold. The other phone has to allow it again.")
        val BUSY get() = tr("Something the person here started themselves is playing")
        private val FAILED get() = tr("That did not work on the other phone")

        fun guest(id: Int) = "$GUEST$id"

        /** How a character plays, from how it talks. */
        fun style(manner: Manner): PlayStyle = when (manner) {
            Manner.WARM -> PlayStyle.WAVES
            Manner.PLAYFUL -> PlayStyle.SURPRISE
            Manner.CALM -> PlayStyle.LAZY
            Manner.COACH -> PlayStyle.BUILD
        }

        private val LINES get() = mapOf(
            Manner.WARM to listOf(tr("My turn. Lean back, I look after you."), tr("I am here. Let's take it easy together."), tr("Here come my waves, nice and round.")),
            Manner.PLAYFUL to listOf(tr("Mine now! Guess what comes next."), tr("Ha, my turn. Ready or not!"), tr("Let me surprise you a little.")),
            Manner.CALM to listOf(tr("Slowly now. Just breathe."), tr("My turn. Nothing to do but rest."), tr("Soft and quiet, for a while.")),
            Manner.COACH to listOf(tr("My round. We build it up step by step."), tr("Stay with me, one level at a time."), tr("New round, new goal. Here we go.")),
        )
    }
}

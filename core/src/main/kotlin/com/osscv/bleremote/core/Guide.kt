package com.osscv.bleremote.core

import java.util.Locale
import kotlin.random.Random

enum class GuidePattern(val label: String) { STEADY("steady"), WAVES("waves"), PULSES("pulses") }

enum class GuideSpeed(val label: String) { SLOW("slow"), MEDIUM("medium"), FAST("fast") }

/** What the guide plays: a level (0 = paused) held steady, in waves around it, or in pulses. */
data class GuidePlan(
    val level: Int,
    val pattern: GuidePattern = GuidePattern.STEADY,
    val speed: GuideSpeed = GuideSpeed.MEDIUM,
) {
    val paused: Boolean get() = level == 0

    fun program(): ProgramSpec {
        val l = level.coerceIn(0, Command.MODE_COUNT)
        if (l == 0) return ProgramSpec.Live(0, NAME)
        return when (pattern) {
            GuidePattern.STEADY -> ProgramSpec.Live(Command.mode(l).code, NAME)
            GuidePattern.WAVES -> {
                var from = (l - 2).coerceAtLeast(1)
                var to = (l + 2).coerceAtMost(Command.MODE_COUNT)
                if (to - from < 2) {
                    from = (to - 2).coerceAtLeast(1)
                    to = (from + 2).coerceAtMost(Command.MODE_COUNT)
                }
                val step = when (speed) {
                    GuideSpeed.SLOW -> 12
                    GuideSpeed.MEDIUM -> 6
                    GuideSpeed.FAST -> 3
                }
                ProgramSpec.Ramp(NAME, from, to, step, andBack = true, ending = RampEnding.REPEAT)
            }
            GuidePattern.PULSES -> {
                val (on, off) = when (speed) {
                    GuideSpeed.SLOW -> 12 to 6
                    GuideSpeed.MEDIUM -> 6 to 4
                    GuideSpeed.FAST -> 3 to 3
                }
                ProgramSpec.Custom(NAME, listOf(SeqStep(l, on), SeqStep(if (l >= 4) l - 3 else 0, off)), repeat = 0)
            }
        }
    }

    /** "Mode 5 · waves · fast" */
    fun describe(names: ModeNames = ModeNames.DEFAULT): String = when {
        paused -> "Paused"
        pattern == GuidePattern.STEADY -> names.mode(level)
        else -> "${names.mode(level)} · ${pattern.label} · ${speed.label}"
    }

    companion object {
        /** Title of everything the guide plays, so the screen can tell its session apart. */
        const val NAME = "Guide"
    }
}

/** What the guide understood from an answer. */
sealed interface GuideAction {
    data class More(val steps: Int = 1) : GuideAction
    data class Less(val steps: Int = 1) : GuideAction
    data object Keep : GuideAction
    data object Pause : GuideAction
    data class Resume(val gentler: Boolean = false) : GuideAction
    data object Stop : GuideAction
    data object Surprise : GuideAction
    data class Level(val level: Int) : GuideAction
    data class Pattern(val pattern: GuidePattern) : GuideAction
    data object Faster : GuideAction
    data object Slower : GuideAction
    /** Minutes; 0 = until stopped. */
    data class Length(val minutes: Int) : GuideAction
    data class Start(val level: Int, val surprise: Boolean = false) : GuideAction
    data class Extend(val minutes: Int) : GuideAction
    /** Whether to give tasks, and whether finishing one goes up a level. */
    data class Tasks(val on: Boolean, val reward: Boolean) : GuideAction
    data object SkipTask : GuideAction

    companion object {
        fun fromCode(code: String): GuideAction? {
            val key = code.substringBefore(':')
            val value = code.substringAfter(':', "")
            return when (key) {
                "more" -> More(value.toIntOrNull() ?: 1)
                "less" -> Less(value.toIntOrNull() ?: 1)
                "keep" -> Keep
                "pause" -> Pause
                "resume" -> Resume(gentler = value == "gentler")
                "stop", "end" -> Stop
                "surprise" -> Surprise
                "level" -> value.toIntOrNull()?.takeIf { it in 1..Command.MODE_COUNT }?.let(::Level)
                "pattern" -> GuidePattern.entries.firstOrNull { it.name.equals(value, true) }?.let(::Pattern)
                "faster" -> Faster
                "slower" -> Slower
                "len" -> value.toIntOrNull()?.takeIf { it in 0..RunPlan.MAX_MINUTES }?.let(::Length)
                "start" -> when (value) {
                    "gentle" -> Start(2)
                    "medium" -> Start(5)
                    "strong" -> Start(7)
                    "surprise" -> Start(4, surprise = true)
                    else -> value.toIntOrNull()?.takeIf { it in 1..Command.MODE_COUNT }?.let { Start(it) }
                }
                "extend" -> value.toIntOrNull()?.takeIf { it > 0 }?.let(::Extend)
                "tasks" -> Tasks(on = value != "off", reward = value == "up")
                "skip" -> SkipTask
                else -> null
            }
        }

        /** Reads a typed (or model-written) answer; null if it is not clear. */
        fun fromText(text: String, askId: String? = null): GuideAction? {
            val s = " " + text.lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{N} ]"), " ") + " "
            fun has(vararg words: String) = words.any { Regex("\\b$it\\b").containsMatchIn(s) }
            val number = Regex("\\b(?:mode|level)?\\s*([1-9])\\b").find(s)?.groupValues?.get(1)?.toInt()
            val minutes = Regex("\\b(\\d{1,4})\\s*(?:min\\w*|m)\\b").find(s)?.groupValues?.get(1)?.toInt()
            val hours = Regex("\\b(\\d{1,2})\\s*(?:hours?|h)\\b").find(s)?.groupValues?.get(1)?.toInt()
            if (askId == "length") {
                if (has("until", "forever", "as long", "no limit", "keep going", "open")) return Length(0)
                (minutes ?: hours?.times(60))?.let { return Length(it.coerceIn(1, RunPlan.MAX_MINUTES)) }
            }
            if (askId == "tasks") {
                if (has("no", "nope", "none", "without", "off")) return Tasks(on = false, reward = false)
                if (has("up", "higher", "stronger", "reward")) return Tasks(on = true, reward = true)
                if (has("yes", "yeah", "sure", "ok", "okay", "please", "tasks?")) return Tasks(on = true, reward = false)
            }
            if (has("skip", "skip it", "another task", "can't do it", "cannot do it")) return SkipTask
            if (askId == "end") {
                minutes?.let { return Extend(it) }
                if (has("yes", "more", "keep going", "continue", "longer")) return Extend(5)
            }
            return when {
                has("stop", "end", "enough", "finish\\w*", "done", "quit") -> Stop
                has("pause", "break", "rest", "wait", "hold on") -> Pause
                has("too much", "too strong", "too intense", "too hard", "back off", "ease off", "calm down") -> Less(1)
                has("continue", "resume", "go on", "again", "back") -> Resume(gentler = has("gentl\\w*", "soft\\w*", "less", "lower"))
                askId == "start" && has("gentl\\w*", "soft\\w*", "light\\w*", "low", "easy", "calm") -> Start(2)
                askId == "start" && has("medium", "middle", "moderate", "normal") -> Start(5)
                askId == "start" && has("strong\\w*", "hard", "high", "intense", "max\\w*") -> Start(7)
                askId == "start" && has("surpris\\w*", "random", "anything", "whatever", "you choose", "up to you") -> Start(4, surprise = true)
                askId == "start" && number != null -> Start(number)
                number != null && has("mode", "level", "go to", "set", "make it") -> Level(number)
                has("waves?", "wavy", "up and down", "rolling") -> Pattern(GuidePattern.WAVES)
                has("puls\\w*", "beats?", "bursts?", "on and off") -> Pattern(GuidePattern.PULSES)
                has("steady", "constant", "still", "smooth", "even") -> Pattern(GuidePattern.STEADY)
                has("faster", "quicker", "speed up", "more often") -> Faster
                has("slower", "slow down", "less often") -> Slower
                has("surpris\\w*", "random", "change it up", "something else", "mix it up", "different", "you choose", "up to you") -> Surprise
                has("much more", "a lot more", "way more", "lots more", "much stronger") -> More(2)
                has("much less", "a lot less", "way less", "much softer", "much gentler") -> Less(2)
                has("more", "stronger", "harder", "higher", "up", "increase", "intensify") -> More(1)
                has("less", "softer", "gentler", "weaker", "lower", "down", "decrease") -> Less(1)
                has("good", "great", "perfect", "nice", "right", "fine", "ok", "okay", "keep", "stay", "same", "like it", "love it") -> Keep
                number != null -> Level(number)
                else -> null
            }
        }
    }
}

/** A line of the conversation. */
data class GuideLine(val fromGuide: Boolean, val text: String)

/**
 * A guided live session: the guide asks how long and how to start, plays, and checks in
 * now and then. Each answer changes what plays. Without answers it never goes up; when
 * the agreed time is up it asks whether to keep going and ends if nobody answers.
 * All times are on the monotonic clock, passed in.
 */
class GuideSession(
    private val names: ModeNames = ModeNames.DEFAULT,
    private val random: Random = Random.Default,
) {
    /** One step of the conversation: what to say, what to ask, what to play. */
    data class Turn(
        val say: String?,
        val ask: Ask?,
        /** New plan to play, or null to keep playing as is. */
        val plan: GuidePlan?,
        val stop: Boolean = false,
        /** When to call [checkIn] if nothing else happens, or null for no check-in. */
        val checkInAtMs: Long?,
        /** A new task to follow; report back with [taskFinished]. */
        val task: CoachTask? = null,
    )

    var plan: GuidePlan? = null
        private set

    /** Agreed length in ms (0 = until stopped), or null before it was agreed. */
    var lengthMs: Long? = null
        private set

    var startedAtMs: Long? = null
        private set

    /** The question on screen, if any. */
    var pending: Ask? = null
        private set

    val transcript = mutableListOf<GuideLine>()

    var ended = false
        private set

    /** What the phone may notice (set before [begin]); tasks need at least one. */
    var senses: Set<Sense> = emptySet()

    /** The task being done, if any. */
    var task: CoachTask? = null
        private set
    var tasksDone = 0
        private set
    var tasksGiven = 0
        private set
    private var tasksOn = false
    private var taskReward = false
    private var previousTask: TaskKind? = null

    private var interval = FIRST_CHECK_MS
    private var checkIns = 0
    private var unanswered = 0
    private var happyStreak = 0
    private var resumeLevel = 2
    private var endAsked = false

    fun elapsedMs(nowMs: Long): Long = startedAtMs?.let { nowMs - it } ?: 0L

    /** Opens the conversation. Nothing plays until the start is agreed. */
    fun begin(): Turn = turn(say = "Hi! I'll guide this session. Answer by tapping, or type your own.", ask = LENGTH, plan = null, checkInAt = null)

    /** A tapped option: its code if it has one, otherwise its label as typed text. */
    fun answer(option: AskOption, nowMs: Long): Turn =
        option.code?.let { code -> GuideAction.fromCode(code)?.let { act(it, option.label, nowMs) } }
            ?: answerText(option.label, nowMs)

    /** A typed answer. [recorded]: the answer is already in the transcript (see [note]). */
    fun answerText(text: String, nowMs: Long, recorded: Boolean = false): Turn {
        val action = GuideAction.fromText(text, pending?.id)
        if (action == null) {
            if (!recorded) transcript += GuideLine(false, text)
            return turn(say = "Sorry, I didn't catch that. Tap an answer or try other words.", ask = pending, plan = null, checkInAt = null)
        }
        return act(action, if (recorded) null else text, nowMs)
    }

    /**
     * What the rules read from an answer to the question on screen. A plain "yes" only
     * means "more" when the question offered more.
     */
    fun read(option: AskOption): GuideAction? =
        option.code?.let { GuideAction.fromCode(it) }
            ?: GuideAction.fromText(option.label, pending?.id)
            ?: GuideAction.More(1).takeIf { YES.containsMatchIn(option.label) && pending?.let { q -> OFFERS_MORE.containsMatchIn(q.text) } == true }

    /**
     * A nod or a shake of the head (or a spoken yes/no) as an answer to the question on
     * screen; null when it means nothing here. Without a question, a shake eases off.
     */
    fun yesNo(yes: Boolean): AskOption? {
        val ask = pending ?: return if (plan == null || plan?.paused == true) null else if (yes) AskOption("👍", "keep") else AskOption("👎", "less")
        if (ask.id == "ai") {
            if (yes) return AskOption("Yes", if (OFFERS_MORE.containsMatchIn(ask.text)) "more" else null)
            return AskOption("No", if (OFFERS_MORE.containsMatchIn(ask.text)) "keep" else null)
        }
        val code = when (ask.id) {
            "how" -> if (yes) "keep" else "less"
            "ready" -> if (yes) "more" else "keep"
            "move", "speed" -> if (yes) null else "keep"
            "paused" -> if (yes) "resume" else null
            "gentlest" -> if (yes) "pause" else "keep"
            "end" -> if (yes) "extend:5" else "end"
            "tasks" -> if (yes) "tasks:on" else "tasks:off"
            else -> null
        } ?: return null
        return ask.options.firstOrNull { it.code == code }
    }

    /** Records an answer that the model will respond to; the question is cleared. */
    fun note(said: String) {
        transcript += GuideLine(false, said)
        unanswered = 0
        pending = null
    }

    /** Applies [action]; [said] is what the person tapped or typed (for the transcript). */
    fun act(action: GuideAction, said: String?, nowMs: Long): Turn {
        if (said != null) transcript += GuideLine(false, said)
        unanswered = 0
        val current = plan
        val askId = pending?.id
        pending = null

        // Opening: length, then how to start.
        if (current == null) {
            return when (action) {
                is GuideAction.Length -> {
                    lengthMs = action.minutes * 60_000L
                    turn(
                        say = if (action.minutes == 0) "Until you stop it, then." else "${Durations.short(action.minutes * 60)} it is.",
                        ask = if (senses.isEmpty()) START else TASKS,
                        plan = null,
                        checkInAt = null,
                    )
                }
                is GuideAction.Tasks -> {
                    setTasks(action)
                    turn(say = if (action.on) "Good, I'll have some for you." else "No tasks, then.", ask = START, plan = null, checkInAt = null)
                }
                is GuideAction.Start, is GuideAction.Level, GuideAction.Surprise -> {
                    if (lengthMs == null) lengthMs = 0L
                    val start = when (action) {
                        is GuideAction.Start -> action
                        is GuideAction.Level -> GuideAction.Start(action.level)
                        else -> GuideAction.Start(4, surprise = true)
                    }
                    val first = if (start.surprise) {
                        GuidePlan(random.nextInt(3, 7), GuidePattern.entries.random(random), GuideSpeed.MEDIUM)
                    } else {
                        GuidePlan(start.level)
                    }
                    startedAtMs = nowMs
                    interval = FIRST_CHECK_MS
                    turn(say = "Starting with ${first.describe(names)}.", ask = null, plan = first, checkInAt = nowMs + interval)
                }
                GuideAction.Stop -> finish("Okay, nothing started.")
                else -> turn(
                    say = null,
                    ask = if (askId == "tasks") TASKS else if (askId == "start" || lengthMs != null) START else LENGTH,
                    plan = null,
                    checkInAt = null,
                )
            }
        }

        val p = current
        return when (action) {
            is GuideAction.More -> {
                happyStreak = 0
                if (p.paused) return act(GuideAction.Resume(), null, nowMs)
                val level = (p.level + action.steps).coerceAtMost(Command.MODE_COUNT)
                if (level == p.level) {
                    turn("This is the strongest (${names.mode(level)}).", null, null, nowMs + interval)
                } else {
                    interval = AFTER_CHANGE_MS
                    turn("A little more: ${names.mode(level)}.", null, p.copy(level = level), nowMs + interval)
                }
            }
            is GuideAction.Less -> {
                happyStreak = 0
                if (p.paused) return turn("It's paused.", READY, null, null)
                val level = (p.level - action.steps).coerceAtLeast(1)
                if (level == p.level) {
                    turn("This is the gentlest. Pause instead?", GENTLEST, null, null)
                } else {
                    interval = AFTER_CHANGE_MS
                    turn("Easing off: ${names.mode(level)}.", null, p.copy(level = level), nowMs + interval)
                }
            }
            GuideAction.Keep -> {
                happyStreak++
                interval = (interval * 3 / 2).coerceAtMost(MAX_CHECK_MS)
                turn(if (happyStreak > 1) "Good, staying here." else "Great, I'll keep it like this.", null, null, nowMs + interval)
            }
            is GuideAction.Tasks -> {
                setTasks(action)
                turn(if (action.on) "I'll give you tasks now and then." else "Okay, no more tasks.", null, null, nowMs + interval)
            }
            GuideAction.SkipTask -> {
                val had = task != null
                endTask()
                turn(if (had) "Skipped. No problem." else null, null, null, nowMs + interval)
            }
            GuideAction.Pause -> {
                endTask()
                if (!p.paused) resumeLevel = p.level
                turn("Paused.", READY, GuidePlan(0), null)
            }
            is GuideAction.Resume -> {
                val level = if (action.gentler) (resumeLevel - 2).coerceAtLeast(1) else resumeLevel
                val next = if (p.paused) GuidePlan(level) else p
                interval = AFTER_CHANGE_MS
                turn("Back to ${next.describe(names)}.", null, next, nowMs + interval)
            }
            GuideAction.Stop -> finish("Ending now. Thanks!")
            GuideAction.Surprise -> {
                happyStreak = 0
                val base = if (p.paused) resumeLevel else p.level
                val pattern = GuidePattern.entries.filter { it != p.pattern }.random(random)
                // A surprise never jumps up by more than one level.
                val level = (base + random.nextInt(-1, 2)).coerceIn(1, Command.MODE_COUNT)
                val next = GuidePlan(level, pattern, GuideSpeed.entries.random(random))
                interval = AFTER_CHANGE_MS
                turn("Let's try ${next.describe(names)}.", null, next, nowMs + interval)
            }
            is GuideAction.Level -> {
                happyStreak = 0
                interval = AFTER_CHANGE_MS
                val next = p.copy(level = action.level)
                turn("${names.mode(action.level)} it is.", null, next, nowMs + interval)
            }
            is GuideAction.Pattern -> {
                val next = (if (p.paused) GuidePlan(resumeLevel) else p).copy(pattern = action.pattern)
                interval = AFTER_CHANGE_MS
                val say = if (action.pattern == GuidePattern.STEADY) "Holding steady at ${names.mode(next.level)}." else "Switching to ${next.describe(names)}."
                turn(say, null, next, nowMs + interval)
            }
            GuideAction.Faster, GuideAction.Slower -> {
                val faster = action == GuideAction.Faster
                val speed = GuideSpeed.entries[(p.speed.ordinal + if (faster) 1 else -1).coerceIn(0, GuideSpeed.entries.size - 1)]
                if (p.pattern == GuidePattern.STEADY) {
                    // Speed only means something when it moves.
                    val next = p.copy(pattern = GuidePattern.WAVES, speed = speed)
                    turn("Adding some movement: ${next.describe(names)}.", null, next, nowMs + AFTER_CHANGE_MS)
                } else if (speed == p.speed) {
                    turn(if (faster) "That's already the fastest." else "That's already the slowest.", null, null, nowMs + interval)
                } else {
                    turn(if (faster) "A bit faster." else "A bit slower.", null, p.copy(speed = speed), nowMs + AFTER_CHANGE_MS)
                }
            }
            is GuideAction.Length -> {
                lengthMs = action.minutes * 60_000L
                endAsked = false
                turn(if (action.minutes == 0) "No time limit, then." else "Okay, ${Durations.short(action.minutes * 60)} in total.", null, null, nowMs + interval)
            }
            is GuideAction.Extend -> {
                val elapsed = elapsedMs(nowMs)
                lengthMs = elapsed + action.minutes * 60_000L
                endAsked = false
                val next = if (askId == "end" && resumeLevel > 0) p.copy(level = resumeLevel) else null
                turn("${Durations.short(action.minutes * 60)} more.", null, next, nowMs + interval)
            }
            is GuideAction.Start -> act(GuideAction.Level(action.level), null, nowMs)
        }
    }

    /** Called when a check-in is due: asks how it is, or wraps up when the time is up. */
    fun checkIn(nowMs: Long): Turn {
        val p = plan ?: return turn(null, pending, null, null)
        val length = lengthMs ?: 0L
        if (length > 0 && elapsedMs(nowMs) >= length) {
            endTask()
            if (!endAsked) {
                endAsked = true
                resumeLevel = p.level
                val eased = if (p.paused) null else GuidePlan((p.level - 2).coerceAtLeast(1))
                return turn("That's the ${Durations.short((length / 1000).toInt())} we agreed. Easing off.", END, eased, nowMs + END_WAIT_MS)
            }
            return finish("No answer, so I'm ending here. Thanks!")
        }
        if (p.paused) return turn(null, pending ?: READY, null, null)
        if (pending != null) {
            unanswered++
            if (unanswered >= 2) {
                return turn("I'll keep it like this. Tap whenever you like.", pending, null, timeLeftCheck(nowMs))
            }
            return turn(null, pending, null, nowMs + interval)
        }
        if (task != null) return turn(null, null, null, timeLeftCheck(nowMs))
        checkIns++
        if (tasksOn && checkIns % 2 == 1) {
            val next = CoachTask.pick(senses, previousTask, tasksDone, random)
            if (next != null) {
                task = next
                previousTask = next.kind
                tasksGiven++
                return turn("Here's a task: ${next.text.replaceFirstChar { it.lowercase(Locale.ROOT) }}.", null, null, timeLeftCheck(nowMs)).copy(task = next)
            }
        }
        val ask = when {
            happyStreak >= 2 -> READY_FOR_MORE
            checkIns % 3 == 0 && p.pattern == GuidePattern.STEADY -> MOVE
            checkIns % 3 == 0 -> SPEED
            else -> HOW
        }
        return turn(null, ask, null, nowMs + interval)
    }

    /**
     * The task was done or missed. Finishing one goes up a level only if the person chose
     * that at the start; missing one never changes anything.
     */
    fun taskFinished(done: Boolean, nowMs: Long): Turn {
        val finished = task ?: return turn(null, pending, null, nowMs + interval)
        endTask()
        val p = plan
        if (!done || p == null) {
            return turn("That's okay, that one was hard.", pending, null, nowMs + interval)
        }
        tasksDone++
        val level = p.level + 1
        if (taskReward && !p.paused && level <= Command.MODE_COUNT) {
            interval = AFTER_CHANGE_MS
            return turn("You did it: ${Durations.short(finished.seconds)}! Going up to ${names.mode(level)}.", null, p.copy(level = level), nowMs + interval)
        }
        return turn("You did it: ${Durations.short(finished.seconds)}!", pending, null, nowMs + interval)
    }

    private fun setTasks(action: GuideAction.Tasks) {
        tasksOn = action.on
        taskReward = action.reward
        if (!action.on) endTask()
    }

    private fun endTask() {
        task = null
    }

    /** With no answers, the only thing left to check is the end of the agreed time. */
    private fun timeLeftCheck(nowMs: Long): Long? {
        val length = lengthMs ?: return null
        val start = startedAtMs ?: return null
        return if (length > 0) maxOf(start + length, nowMs + 1_000) else null
    }

    /**
     * Applies a model's reply. [after] is the action the rules read from the answer that
     * led to it (null for a check-in or an unclear answer). Safety limits: the level only
     * goes up when the answer asked for more (at most two) or for a surprise (at most one),
     * or to a level the person named; it goes down by at most two; continuing after a pause
     * never goes above where it was; and at a check-in nothing changes.
     */
    fun applyReply(reply: GuidePrompt.Reply, after: GuideAction?, checkIn: Boolean, nowMs: Long): Turn {
        val p = plan ?: return turn(null, pending, null, null)
        var next: GuidePlan? = null
        if (!checkIn) {
            val maxUp = when (after) {
                is GuideAction.More -> 2
                GuideAction.Surprise -> 1
                is GuideAction.Level -> Command.MODE_COUNT
                else -> 0
            }
            val requested = reply.level ?: p.level
            val base = if (p.paused) resumeLevel else p.level
            val level = when {
                requested == 0 -> 0
                after is GuideAction.Level -> after.level
                else -> requested.coerceIn((base - 2).coerceAtLeast(1), (base + maxUp).coerceAtMost(Command.MODE_COUNT))
            }
            val candidate = GuidePlan(level, reply.pattern ?: p.pattern, reply.speed ?: p.speed)
            if (candidate != p) {
                if (level == 0 && !p.paused) resumeLevel = p.level
                next = candidate
            }
        }
        val ask = reply.ask?.let { q ->
            val options = reply.options.map { AskOption(it) }
            if (options.size >= 2) Ask("ai", q, options) else null
        }
        if (next != null) interval = AFTER_CHANGE_MS
        if (next?.paused == true && ask == null) return turn(reply.say ?: "Paused.", READY, next, null)
        return turn(reply.say, ask, next, if ((next ?: p).paused) null else nowMs + interval)
    }

    /** The state, for the model; [seen] is what the phone notices right now. */
    fun snapshot(nowMs: Long, seen: Glimpse? = null): GuidePrompt.State = GuidePrompt.State(
        plan = plan ?: GuidePlan(0),
        elapsedSeconds = (elapsedMs(nowMs) / 1000).toInt(),
        lengthSeconds = lengthMs?.let { (it / 1000).toInt() } ?: 0,
        recent = transcript.takeLast(6),
        senses = seen?.describe(),
        task = task?.text,
    )

    private fun finish(say: String): Turn {
        ended = true
        endTask()
        return turn(say, null, null, null, stop = true)
    }

    private fun turn(say: String?, ask: Ask?, plan: GuidePlan?, checkInAt: Long?, stop: Boolean = false): Turn {
        if (plan != null) this.plan = plan
        pending = ask
        if (say != null) transcript += GuideLine(true, say)
        if (ask != null && transcript.lastOrNull()?.text != ask.text) transcript += GuideLine(true, ask.text)
        return Turn(say, ask, plan, stop, checkInAt)
    }

    companion object {
        const val FIRST_CHECK_MS = 30_000L
        const val AFTER_CHANGE_MS = 25_000L
        const val MAX_CHECK_MS = 180_000L
        const val END_WAIT_MS = 30_000L

        private fun opts(vararg pairs: Pair<String, String>) = pairs.map { AskOption(it.first, it.second) }

        val LENGTH = Ask("length", "How long shall we go?", opts("10 min" to "len:10", "20 min" to "len:20", "30 min" to "len:30", "Until I stop" to "len:0"))
        val START = Ask("start", "How would you like to start?", opts("Gentle" to "start:gentle", "Medium" to "start:medium", "Strong" to "start:strong", "Surprise me" to "start:surprise"))
        val HOW = Ask("how", "How is this?", opts("More" to "more", "Just right" to "keep", "Less" to "less", "Pause" to "pause"))
        val READY_FOR_MORE = Ask("ready", "Ready for a little more?", opts("Yes, a bit more" to "more", "Stay here" to "keep", "Change it up" to "surprise"))
        val MOVE = Ask("move", "Want it to move?", opts("Waves" to "pattern:waves", "Pulses" to "pattern:pulses", "Keep it steady" to "keep"))
        val SPEED = Ask("speed", "Faster or slower changes?", opts("Faster" to "faster", "Just right" to "keep", "Slower" to "slower", "Steady" to "pattern:steady"))
        val READY = Ask("paused", "Ready to continue?", opts("Continue" to "resume", "Gentler" to "resume:gentler", "Stop" to "stop"))
        val GENTLEST = Ask("gentlest", "Pause, or stay at the gentlest?", opts("Pause" to "pause", "Stay here" to "keep", "Stop" to "stop"))
        val TASKS = Ask(
            "tasks", "Want me to give you tasks?",
            opts("Yes, and go up when I finish one" to "tasks:up", "Yes, just tasks" to "tasks:on", "No tasks" to "tasks:off"),
        )
        private val YES = Regex("(?i)\\b(yes|yeah|yep|sure|okay|ok|please|go on|do it)\\b")
        private val OFFERS_MORE = Regex("(?i)\\b(more|stronger|higher|up|increase|intense|harder|further)\\b")
        val END = Ask("end", "Keep going?", opts("5 more min" to "extend:5", "10 more min" to "extend:10", "End now" to "end"))
    }
}

/** Prompt and reply format for letting the on-device model run the guide. */
object GuidePrompt {

    data class State(
        val plan: GuidePlan,
        val elapsedSeconds: Int,
        val lengthSeconds: Int,
        val recent: List<GuideLine>,
        /** What camera, microphone and motion show, in words. */
        val senses: String? = null,
        val task: String? = null,
    )

    data class Reply(
        val level: Int?,
        val pattern: GuidePattern?,
        val speed: GuideSpeed?,
        val say: String?,
        val ask: String?,
        val options: List<String>,
    )

    /** [event] says what just happened, e.g. the answer or "time to check in". */
    fun build(state: State, event: String): String = buildString {
        appendLine("You are a friendly guide running a live session on a remote with levels 1 (gentlest) to 9 (strongest); level 0 pauses.")
        appendLine("Patterns: steady (one level), waves (rises and falls around the level), pulses (on and off).")
        appendLine("Rules: change gradually, at most 2 levels at a time unless the person names a level. Only go up when the person asks for more or agrees. Keep every sentence short and kind. Offer 2 to 4 short answers.")
        val p = state.plan
        val time = if (state.lengthSeconds > 0) {
            "${Durations.short(state.elapsedSeconds)} of ${Durations.short(state.lengthSeconds)} played"
        } else {
            "${Durations.short(state.elapsedSeconds)} played, no time limit"
        }
        appendLine("Now: level ${p.level}, ${p.pattern.label}, ${p.speed.label} speed, $time.")
        state.senses?.let { appendLine("You notice: the person is $it.") }
        state.task?.let { appendLine("They are doing a task: $it.") }
        if (state.recent.isNotEmpty()) {
            appendLine("Conversation so far:")
            for (line in state.recent) appendLine((if (line.fromGuide) "Guide: " else "Person: ") + line.text.replace('\n', ' '))
        }
        appendLine("What happened: ${event.replace('\n', ' ')}")
        appendLine("Reply in exactly this format and nothing else:")
        appendLine("LEVEL: <0-9>")
        appendLine("PATTERN: <steady, waves or pulses>")
        appendLine("SPEED: <slow, medium or fast>")
        appendLine("SAY: <one short sentence>")
        appendLine("ASK: <one short question>")
        appendLine("OPTIONS: <answer> | <answer> | <answer>")
    }

    /** Reads a reply; null when it has nothing usable. */
    fun parse(answer: String): Reply? {
        val fields = mutableMapOf<String, String>()
        for (raw in answer.lineSequence()) {
            val line = raw.trim().trim('*', '`', '-', ' ')
            val m = Regex("(?i)^(level|pattern|speed|say|ask|options)\\s*[:=]\\s*(.*)$").find(line) ?: continue
            fields.putIfAbsent(m.groupValues[1].lowercase(Locale.ROOT), m.groupValues[2].trim())
        }
        if (fields.isEmpty()) return null
        val level = fields["level"]?.let { Regex("\\d").find(it)?.value?.toInt() }?.takeIf { it in 0..Command.MODE_COUNT }
        val pattern = fields["pattern"]?.lowercase(Locale.ROOT)?.let { v -> GuidePattern.entries.firstOrNull { v.contains(it.label.trimEnd('s')) } }
        val speed = fields["speed"]?.lowercase(Locale.ROOT)?.let { v -> GuideSpeed.entries.firstOrNull { v.contains(it.label) } }
        val say = fields["say"]?.let(::clean)?.take(MAX_SAY)?.ifEmpty { null }
        val ask = fields["ask"]?.let(::clean)?.take(MAX_ASK)?.ifEmpty { null }
        val options = fields["options"].orEmpty()
            .split('|', '/', ';')
            .map { clean(it).take(MAX_OPTION) }
            .filter { it.isNotEmpty() }
            .distinct()
            .take(4)
        if (level == null && say == null && ask == null) return null
        return Reply(level, pattern, speed, say, ask, if (options.size >= 2) options else emptyList())
    }

    private fun clean(s: String) = s.trim().trim('"', '\'', '*', '`', '<', '>', '[', ']').replace(Regex("\\s+"), " ").trim()

    private const val MAX_SAY = 120
    private const val MAX_ASK = 90
    private const val MAX_OPTION = 28
}

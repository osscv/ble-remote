package com.osscv.bleremote.core

import java.util.Locale
import kotlin.random.Random

enum class GuidePattern(val labelEn: String) { STEADY("steady"), WAVES("waves"), PULSES("pulses"); val label: String get() = tr(labelEn) }

enum class GuideSpeed(val labelEn: String) { SLOW("slow"), MEDIUM("medium"), FAST("fast"); val label: String get() = tr(labelEn) }

/** What the guide plays: a level (0 = paused) held steady, in waves around it, or in pulses. */
data class GuidePlan(
    val level: Int,
    val pattern: GuidePattern = GuidePattern.STEADY,
    val speed: GuideSpeed = GuideSpeed.MEDIUM,
    /** Nothing in the program goes above this, also not the top of a wave. */
    val max: Int = Command.MODE_COUNT,
) {
    val paused: Boolean get() = level == 0

    fun program(): ProgramSpec {
        val top = max.coerceIn(1, Command.MODE_COUNT)
        val l = level.coerceIn(0, top)
        if (l == 0) return ProgramSpec.Live(0, NAME)
        return when (pattern) {
            GuidePattern.STEADY -> ProgramSpec.Live(Command.mode(l).code, NAME)
            GuidePattern.WAVES -> {
                var from = (l - 2).coerceAtLeast(1)
                var to = (l + 2).coerceAtMost(top)
                if (to - from < 2) {
                    from = (to - 2).coerceAtLeast(1)
                    to = (from + 2).coerceAtMost(top)
                }
                if (to == from) return ProgramSpec.Live(Command.mode(l).code, NAME)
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
        paused -> tr("Paused")
        pattern == GuidePattern.STEADY -> names.mode(level)
        else -> "${names.mode(level)} · ${pattern.label} · ${speed.label}"
    }

    companion object {
        /** Title of everything the guide plays, so the screen can tell its session apart. */
        val NAME get() = tr("Guide")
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

    // Before the start, when the guide gets to know the person first.
    /** How they feel; null when they skipped it or it was not clear. */
    data class Feel(val mood: Mood?) : GuideAction
    /** Where they are: a place's id or name; null = skipped. */
    data class At(val place: String?) : GuideAction
    data object Go : GuideAction
    data class Adjust(val steps: Int) : GuideAction
    /** The person wants something else than proposed, in their own words. */
    data class Replan(val words: String) : GuideAction
    data object Choose : GuideAction
    /** Moves the agreed limit; only ever from the person's own answer. */
    data class Limit(val level: Int) : GuideAction

    companion object {
        private val OPENING_ASKS = setOf("feel", "place", "plan")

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
                "feel" -> Feel(Mood.entries.firstOrNull { it.name == value })
                "place" -> At(value.takeIf { it != "skip" })
                "plan" -> when (value) {
                    "go" -> Go
                    "softer" -> Adjust(-1)
                    "stronger" -> Adjust(1)
                    else -> Choose
                }
                "limit" -> value.toIntOrNull()?.takeIf { it in 1..Command.MODE_COUNT }?.let(::Limit)
                else -> null
            }
        }

        /** Reads a typed (or model-written) answer; null if it is not clear. */
        fun fromText(text: String, askId: String? = null): GuideAction? {
            val s = " " + Hears.english(text).lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{N} ]"), " ") + " "
            fun has(vararg words: String) = words.any { Regex("\\b$it\\b").containsMatchIn(s) }
            val number = Regex("\\b(?:mode|level)?\\s*([1-9])\\b(?! ?(?:more )?(?:min|m\\b|sec|s\\b|h\\b|hour|times|x\\b))").find(s)?.groupValues?.get(1)?.toInt()
            val minutes = Regex("\\b(\\d{1,4})\\s*(?:min\\w*|m)\\b").find(s)?.groupValues?.get(1)?.toInt()
            val hours = Regex("\\b(\\d{1,2})\\s*(?:hours?|h)\\b").find(s)?.groupValues?.get(1)?.toInt()
            if (askId in OPENING_ASKS && has("stop", "quit", "cancel", "never mind")) return Stop
            if (askId == "feel") return Feel(MoodReader.fromWords(text))
            if (askId == "place") return At(text.trim())
            if (askId == "plan") {
                return when {
                    SessionBrief.read(text).says -> Replan(text)
                    has("i ll choose", "let me choose", "choose myself", "something else") -> Choose
                    has("softer", "gentler", "less", "lower", "weaker") -> Adjust(-1)
                    has("stronger", "more", "higher", "harder") -> Adjust(1)
                    has("yes", "yeah", "yep", "sure", "ok", "okay", "go", "let s go", "start", "good", "great", "perfect", "sounds good", "fine", "do it") -> Go
                    else -> null
                }
            }
            // "5 more minutes" is about time, not about strength.
            Regex("\\b(\\d{1,3}) ?(?:more (min|hour)|(min|hour)\\w* (?:more|longer|extra))").find(s)?.let { m ->
                return Extend((m.groupValues[1].toInt() * if ("hour" in m.value) 60 else 1).coerceIn(1, RunPlan.MAX_MINUTES))
            }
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
                has("stop", "end", "enough", "finish\\w*", "done", "quit", "turn (?:it )?off", "switch (?:it )?off", "red") -> Stop
                has("pause", "break", "rest", "wait", "hold on") -> Pause
                has("too much", "too strong", "too intense", "too hard", "back off", "ease off", "calm down") -> Less(1)
                refusesMore(s) -> if (s.trim().endsWith("no more")) Stop else Keep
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
 * With a [style] it gets to know the person first (mood, place, their own plan), talks in
 * its character, reacts to how they seem to feel and, if they want, steers by itself:
 * never above the agreed limit, up only while they show signs of being there.
 * All times are on the monotonic clock, passed in.
 */
class GuideSession(
    private val names: ModeNames = ModeNames.DEFAULT,
    private val random: Random = Random.Default,
    private val style: GuideStyle? = null,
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

    private val voice = style?.let { GuideVoice(it.persona.manner, random) }

    /** The highest level this session may play. */
    var ceiling = style?.let(GuideOpening::limit) ?: Command.MODE_COUNT
        private set

    /** How the person seems to feel, or null when nothing recent is known. */
    var mood: Mood? = null
        private set
    private var moodAtMs = 0L
    private var moodAskedMs = Long.MIN_VALUE / 2

    var place: PlaceMode? = style?.place
        private set

    /** The idea for the session, before it starts. */
    var opening: GuideOpening? = null
        private set

    /** Set while the guide changes things by itself. */
    private var steering: Steering? = null
    val steers: Boolean get() = steering != null
    private var lastSignMs = 0L
    private var lastRiseMs = 0L

    /** What the guide noticed, what it does and why. */
    var analysis: GuideAnalysis? = null
        private set

    /** What camera, microphone and motion show right now. */
    var seen: Glimpse? = null

    private fun words(moment: GuideMoment, plain: String, x: String = "") = voice?.line(moment, x) ?: plain

    fun elapsedMs(nowMs: Long): Long = startedAtMs?.let { nowMs - it } ?: 0L

    /** Opens the conversation. Nothing plays until the start is agreed. */
    fun begin(): Turn {
        val s = style ?: return turn(say = tr("Hi! I'll guide this session. Answer by tapping, or type your own."), ask = LENGTH, plan = null, checkInAt = null)
        if (s.tasks && !s.limits.noTasks && senses.isNotEmpty()) setTasks(GuideAction.Tasks(on = true, reward = s.taskReward))
        val hello = words(GuideMoment.HELLO, "", s.callName?.let { comma + it } ?: "") + tr(" I'm {0}.", s.persona.name)
        s.brief?.mood?.let { mood = it }
        return if (s.brief != null) propose(hello) else turn(hello, FEEL, null, null)
    }

    /** Shows the idea for the session and asks whether to start. */
    private fun propose(before: String?): Turn {
        val s = checkNotNull(style)
        val idea = GuideOpening.propose(mood, s.copy(place = place))
        opening = idea
        val understood = s.brief?.points(names).orEmpty()
        val say = listOfNotNull(
            before,
            understood.takeIf { it.isNotEmpty() }?.let { tr("I understood: {0}.", it.joinToString(if (Lang.chinese) "；" else "; ")) },
            ideaText(idea),
        ).let(::sentences)
        analysis = GuideAnalysis(
            noticed = listOfNotNull(mood?.let { tr("You feel {0}", it.label) }, place?.let { tr("Place: {0}", it.name) }, s.habits.sentences().firstOrNull()),
            doing = tr("Waiting for your go"),
            why = if (s.brief != null) tr("This is your own plan") else if (mood != null) tr("It fits how you feel") else tr("It fits what you usually like"),
        )
        return turn(say, PLAN, null, null)
    }

    private fun ideaText(o: GuideOpening): String {
        val time = if (o.minutes == 0) tr("until you stop it") else Durations.short(o.minutes * 60)
        val how = GuidePlan(o.level, o.pattern, o.speed).describe(names)
        val top = if (o.ceiling < Command.MODE_COUNT) tr(", never above {0}", names.mode(o.ceiling)) else ""
        val who = if (steersByItself()) tr("I'll change things along the way.") else tr("I'll ask before I change anything.")
        return tr("My idea: {0}, starting with {1}{2}. {3}", time, how, top, who)
    }

    private fun steersByItself() = style?.let { !it.limits.ask && (it.brief?.steers ?: it.persona.steers) } == true

    /** Answers before the start; null when it is not one of these. */
    private fun open(action: GuideAction, nowMs: Long): Turn? {
        val s = style ?: return null
        return when (action) {
            is GuideAction.Feel -> {
                mood = action.mood
                val react = action.mood?.let(REACTIONS::get)
                if (place == null && s.places.size > 1) turn(react, placeAsk(s.places), null, null) else propose(react)
            }
            is GuideAction.At -> {
                val wanted = action.place
                place = s.places.firstOrNull { it.id == wanted }
                    ?: wanted?.let { w -> SpokenChoice.pick(w, s.places.map { AskOption(it.name, it.id) })?.let { o -> s.places.first { it.id == o.code } } }
                place?.let { ceiling = minOf(ceiling, it.maxLevel) }
                propose(null)
            }
            is GuideAction.Adjust -> {
                val before = opening ?: return propose(null)
                val after = if (action.steps < 0) before.softer() else before.stronger(ceiling)
                opening = after
                if (after == before) {
                    turn(if (action.steps > 0) words(GuideMoment.LIMIT, tr("That is the limit."), names.mode(ceiling)) else tr("This is as soft as it gets."), PLAN, null, null)
                } else {
                    turn(ideaText(after), PLAN, null, null)
                }
            }
            is GuideAction.Replan -> {
                val before = opening ?: return propose(null)
                val change = SessionBrief.read(action.words, names)
                val top = (change.maxLevel ?: before.ceiling).coerceAtMost(ceiling)
                val after = before.copy(
                    level = (change.startLevel ?: before.level).coerceAtMost(top),
                    pattern = change.pattern ?: before.pattern.takeIf { it !in change.avoid } ?: GuidePattern.entries.first { it !in change.avoid },
                    speed = change.speed ?: before.speed,
                    minutes = change.minutes ?: before.minutes,
                    ceiling = top,
                    arc = change.arc ?: before.arc,
                )
                opening = after
                turn(ideaText(after), PLAN, null, null)
            }
            GuideAction.Go, GuideAction.Keep -> {
                val idea = opening ?: return null
                agree(idea.minutes)
                ceiling = idea.ceiling
                if (steersByItself()) steering = Steering(idea, GuideOpening.avoided(s), random)
                startedAtMs = nowMs
                lastSignMs = nowMs
                lastRiseMs = nowMs
                interval = FIRST_CHECK_MS
                val first = GuidePlan(idea.level, idea.pattern, idea.speed, ceiling)
                explain(first, tr("that is what we agreed on"), nowMs)
                turn(words(GuideMoment.START, tr("Starting."), first.describe(names)), null, first, nowMs + interval)
            }
            GuideAction.Choose -> turn(tr("Okay, you choose."), LENGTH, null, null)
            else -> null
        }
    }

    private fun placeAsk(places: List<PlaceMode>) =
        Ask("place", tr("And where are you?"), places.map { AskOption(it.name, "place:${it.id}") } + AskOption(tr("Skip"), "place:skip"))

    /** Any sign that the person is there: a tap, a word, a nod, a look at the phone. */
    fun sign(nowMs: Long) {
        lastSignMs = nowMs
    }

    /**
     * How the person seems to feel, from their voice, words or face. A guess never makes it
     * stronger: too much goes down at once, everything else is asked. Null = nothing to do.
     */
    fun feel(guess: MoodGuess, nowMs: Long): Turn? {
        val p = plan ?: return null
        if (style == null || ended) return null
        mood = guess.mood
        moodAtMs = nowMs
        if (guess.mood == Mood.TOO_MUCH && !p.paused) {
            val level = (p.level - 2).coerceAtLeast(1)
            // It stays below what was too much, until the person moves the limit.
            ceiling = minOf(ceiling, (p.level - 1).coerceAtLeast(1))
            interval = AFTER_CHANGE_MS
            moodAskedMs = nowMs
            val next = p.copy(level = level, speed = GuideSpeed.SLOW)
            explain(next, tr("it was too much"), nowMs, guess)
            return turn(words(GuideMoment.TOO_MUCH, tr("Easing off."), names.mode(level)), BETTER, next, nowMs + interval)
        }
        explain(p, tr("I keep an eye on how you feel"), nowMs, guess)
        if (p.paused || pending != null || task != null || nowMs - moodAskedMs < MOOD_EVERY_MS) return null
        moodAskedMs = nowMs
        val (moment, ask) = when (guess.mood) {
            Mood.BORED -> GuideMoment.BORED to BORED_ASK
            Mood.STRESSED -> GuideMoment.TENSE to TENSE_ASK
            Mood.TIRED -> GuideMoment.TIRED to TIRED_ASK
            Mood.EXCITED -> GuideMoment.LIVELY to if (steers || p.level >= ceiling) null else READY_FOR_MORE
            else -> GuideMoment.GLAD to null
        }
        return turn(words(moment, ""), ask, null, nowMs + interval)
    }

    private fun explain(doing: GuidePlan, why: String, nowMs: Long, guess: MoodGuess? = null) {
        if (style == null) return
        val length = lengthMs ?: 0L
        analysis = GuideAnalysis(
            noticed = listOfNotNull(
                (guess?.mood ?: mood?.takeIf { nowMs - moodAtMs < MOOD_FADES_MS })?.let { m ->
                    tr("You seem {0}", m.label) + (guess?.clues?.takeIf { it.isNotEmpty() }?.let { c -> tr(" ({0})", c.joinToString(comma) { it.label }) } ?: "")
                },
                seen?.describe()?.let(::capital),
                place?.takeIf { it.id != PlaceMode.HOME.id }?.let { tr("Place: {0}", it.name) },
                if (length > 0) tr("{0} of {1} done", Durations.short((elapsedMs(nowMs) / 60_000).toInt() * 60), Durations.short((length / 1000).toInt())) else null,
            ),
            doing = doing.describe(names) + if (ceiling < Command.MODE_COUNT) tr(", at most {0}", names.mode(ceiling)) else "",
            why = capital(why),
        )
    }

    /** The next change when the guide steers; null when nothing should change now. */
    private fun steer(p: GuidePlan, nowMs: Long): Turn? {
        val s = steering ?: return null
        val length = lengthMs ?: 0L
        val elapsed = elapsedMs(nowMs)
        val progress = if (length > 0) elapsed.toFloat() / length else (elapsed % OPEN_ROUND_MS).toFloat() / OPEN_ROUND_MS
        val feeling = mood?.takeIf { nowMs - moodAtMs < MOOD_FADES_MS }
        val mayRise = nowMs - lastRiseMs >= RISE_EVERY_MS && nowMs - lastSignMs < LOST_MS
        val move = s.next(p, progress, ceiling, feeling, mayRise) ?: return null
        if (move.plan.level > p.level) lastRiseMs = nowMs
        if (feeling == Mood.BORED) mood = null // Something was done about it.
        explain(move.plan, move.why, nowMs)
        val moment = when {
            move.plan.level > p.level -> GuideMoment.UP
            move.plan.level < p.level -> GuideMoment.DOWN
            else -> GuideMoment.CHANGE
        }
        return turn(words(moment, "", move.plan.describe(names)), null, move.plan, nowMs + STEER_EVERY_MS)
    }

    /** A tapped option: its code if it has one, otherwise its label as typed text. */
    fun answer(option: AskOption, nowMs: Long): Turn =
        option.code?.let { code -> GuideAction.fromCode(code)?.let { act(it, option.label, nowMs) } }
            ?: answerText(option.label, nowMs)

    /** A typed answer. [recorded]: the answer is already in the transcript (see [note]). */
    fun answerText(text: String, nowMs: Long, recorded: Boolean = false): Turn {
        val action = GuideAction.fromText(text, pending?.id)
        if (action == null) {
            if (!recorded) transcript += GuideLine(false, text)
            return turn(say = tr("Sorry, I didn't catch that. Tap an answer or try other words."), ask = pending, plan = null, checkInAt = null)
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
            ?: GuideAction.More(1).takeIf { YES.containsMatchIn(Hears.english(option.label)) && pending?.let(::offersMore) == true }

    /**
     * A nod or a shake of the head (or a spoken yes/no) as an answer to the question on
     * screen; null when it means nothing here. Without a question, a shake eases off.
     */
    fun yesNo(yes: Boolean): AskOption? {
        val ask = pending ?: return if (plan == null || plan?.paused == true) null else if (yes) AskOption("👍", "keep") else AskOption("👎", "less")
        if (ask.id == "ai") {
            if (yes) return AskOption(tr("Yes"), if (offersMore(ask)) "more" else null)
            return AskOption(tr("No"), if (offersMore(ask)) "keep" else null)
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

    private fun offersMore(ask: Ask) = OFFERS_MORE.containsMatchIn(Hears.english(ask.text))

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
            open(action, nowMs)?.let { return it }
            return when (action) {
                is GuideAction.Length -> {
                    agree(action.minutes)
                    turn(
                        say = if (action.minutes == 0) tr("Until you stop it, then.") else tr("{0} it is.", Durations.short(action.minutes * 60)),
                        ask = if (senses.isEmpty() || style != null) START else TASKS,
                        plan = null,
                        checkInAt = null,
                    )
                }
                is GuideAction.Tasks -> {
                    setTasks(action)
                    turn(say = if (action.on) tr("Good, I'll have some for you.") else tr("No tasks, then."), ask = START, plan = null, checkInAt = null)
                }
                is GuideAction.Start, is GuideAction.Level, GuideAction.Surprise -> {
                    if (lengthMs == null) agree(0)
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
                    lastSignMs = nowMs
                    lastRiseMs = nowMs
                    interval = FIRST_CHECK_MS
                    val fitted = fit(first)
                    if (steersByItself()) {
                        val idea = GuideOpening(fitted.level, fitted.pattern, fitted.speed, ((lengthMs ?: 0L) / 60_000).toInt(), ceiling, if (start.surprise) Arc.SURPRISE else Arc.BUILD)
                        steering = Steering(idea, style?.let(GuideOpening::avoided).orEmpty(), random)
                    }
                    explain(fitted, tr("you chose it"), nowMs)
                    turn(say = words(GuideMoment.START, tr("Starting with {0}.", fitted.describe(names)), fitted.describe(names)), ask = null, plan = fitted, checkInAt = nowMs + interval)
                }
                GuideAction.Stop -> finish(tr("Okay, nothing started."))
                else -> turn(
                    say = null,
                    ask = if (askId == "tasks") TASKS else if (askId == "feel") FEEL else if (askId == "plan") PLAN else if (askId == "start" || lengthMs != null) START else LENGTH,
                    plan = null,
                    checkInAt = null,
                )
            }
        }

        val p = current
        lastSignMs = nowMs
        return when (action) {
            is GuideAction.More -> {
                happyStreak = 0
                if (p.paused) return act(GuideAction.Resume(), null, nowMs)
                val level = (p.level + action.steps).coerceAtMost(ceiling)
                if (level <= p.level && ceiling < Command.MODE_COUNT) {
                    atLimit(p.level + 1, nowMs)
                } else if (level == p.level) {
                    turn(tr("This is the strongest ({0}).", names.mode(level)), null, null, nowMs + interval)
                } else {
                    interval = AFTER_CHANGE_MS
                    lastRiseMs = nowMs
                    explain(p.copy(level = level), tr("you asked for more"), nowMs)
                    turn(words(GuideMoment.UP, tr("A little more: {0}.", names.mode(level)), names.mode(level)), null, p.copy(level = level), nowMs + interval)
                }
            }
            is GuideAction.Less -> {
                happyStreak = 0
                if (p.paused) return turn(tr("It's paused."), READY, null, null)
                val level = (p.level - action.steps).coerceAtLeast(1)
                if (level == p.level) {
                    turn(tr("This is the gentlest. Pause instead?"), GENTLEST, null, null)
                } else {
                    interval = AFTER_CHANGE_MS
                    explain(p.copy(level = level), tr("you asked for less"), nowMs)
                    turn(words(GuideMoment.DOWN, tr("Easing off: {0}.", names.mode(level)), names.mode(level)), null, p.copy(level = level), nowMs + interval)
                }
            }
            GuideAction.Keep -> {
                happyStreak++
                interval = (interval * 3 / 2).coerceAtMost(MAX_CHECK_MS)
                turn(words(GuideMoment.KEEP, if (happyStreak > 1) tr("Good, staying here.") else tr("Great, I'll keep it like this.")), null, null, nowMs + interval)
            }
            is GuideAction.Tasks -> {
                setTasks(action)
                turn(if (action.on) tr("I'll give you tasks now and then.") else tr("Okay, no more tasks."), null, null, nowMs + interval)
            }
            GuideAction.SkipTask -> {
                val had = task != null
                endTask()
                turn(if (had) tr("Skipped. No problem.") else null, null, null, nowMs + interval)
            }
            GuideAction.Pause -> {
                endTask()
                if (!p.paused) resumeLevel = p.level
                turn(words(GuideMoment.PAUSE, tr("Paused.")), READY, GuidePlan(0), null)
            }
            is GuideAction.Resume -> {
                val level = if (action.gentler) (resumeLevel - 2).coerceAtLeast(1) else resumeLevel
                val next = if (p.paused) GuidePlan(level) else p
                interval = AFTER_CHANGE_MS
                turn(words(GuideMoment.BACK, tr("Back to {0}.", next.describe(names)), next.describe(names)), null, next, nowMs + interval)
            }
            GuideAction.Stop -> finish(words(GuideMoment.END, tr("Ending now. Thanks!")))
            GuideAction.Surprise -> {
                happyStreak = 0
                val base = if (p.paused) resumeLevel else p.level
                val avoid = style?.let(GuideOpening::avoided).orEmpty()
                val pattern = GuidePattern.entries.filter { it != p.pattern && it !in avoid }.ifEmpty { listOf(p.pattern) }.random(random)
                // A surprise never jumps up by more than one level.
                val level = (base + random.nextInt(-1, 2)).coerceIn(1, ceiling)
                val next = GuidePlan(level, pattern, GuideSpeed.entries.random(random))
                interval = AFTER_CHANGE_MS
                explain(next, tr("you wanted a change"), nowMs)
                turn(words(GuideMoment.CHANGE, tr("Let's try {0}.", next.describe(names)), next.describe(names)), null, next, nowMs + interval)
            }
            is GuideAction.Level -> {
                happyStreak = 0
                interval = AFTER_CHANGE_MS
                if (action.level > ceiling) return atLimit(action.level, nowMs)
                val next = p.copy(level = action.level)
                turn(tr("{0} it is.", names.mode(action.level)), null, next, nowMs + interval)
            }
            is GuideAction.Pattern -> {
                val next = (if (p.paused) GuidePlan(resumeLevel) else p).copy(pattern = action.pattern)
                interval = AFTER_CHANGE_MS
                val say = if (action.pattern == GuidePattern.STEADY) tr("Holding steady at {0}.", names.mode(next.level)) else tr("Switching to {0}.", next.describe(names))
                turn(say, null, next, nowMs + interval)
            }
            GuideAction.Faster, GuideAction.Slower -> {
                val faster = action == GuideAction.Faster
                val speed = GuideSpeed.entries[(p.speed.ordinal + if (faster) 1 else -1).coerceIn(0, GuideSpeed.entries.size - 1)]
                if (p.pattern == GuidePattern.STEADY) {
                    // Speed only means something when it moves.
                    val next = p.copy(pattern = GuidePattern.WAVES, speed = speed)
                    turn(tr("Adding some movement: {0}.", next.describe(names)), null, next, nowMs + AFTER_CHANGE_MS)
                } else if (speed == p.speed) {
                    turn(if (faster) tr("That's already the fastest.") else tr("That's already the slowest."), null, null, nowMs + interval)
                } else {
                    turn(if (faster) tr("A bit faster.") else tr("A bit slower."), null, p.copy(speed = speed), nowMs + AFTER_CHANGE_MS)
                }
            }
            is GuideAction.Length -> {
                agree(action.minutes)
                endAsked = false
                turn(if (action.minutes == 0) tr("No time limit, then.") else tr("Okay, {0} in total.", Durations.short(action.minutes * 60)), null, null, nowMs + interval)
            }
            is GuideAction.Extend -> {
                val elapsed = elapsedMs(nowMs)
                agree(action.minutes, elapsed)
                endAsked = false
                val next = if (askId == "end" && resumeLevel > 0) p.copy(level = resumeLevel) else null
                turn(tr("{0} more.", Durations.short(action.minutes * 60)), null, next, nowMs + interval)
            }
            is GuideAction.Start -> act(GuideAction.Level(action.level), null, nowMs)
            is GuideAction.Limit -> {
                ceiling = action.level
                interval = AFTER_CHANGE_MS
                val next = if (p.paused || action.level <= p.level) null else p.copy(level = p.level + 1)
                if (next != null) lastRiseMs = nowMs
                turn(tr("Okay, up to {0} from now on.", names.mode(action.level)), null, next, nowMs + interval)
            }
            is GuideAction.Feel -> {
                action.mood?.let { feel(MoodGuess(it, sure = true, listOf(MoodClue.WORDS)), nowMs) } ?: turn(null, null, null, nowMs + interval)
            }
            is GuideAction.At, is GuideAction.Adjust, is GuideAction.Replan, GuideAction.Go, GuideAction.Choose -> turn(null, null, null, nowMs + interval)
        }
    }

    /** The person wants more than they agreed to: their own limit only moves if they say so. */
    private fun atLimit(wanted: Int, nowMs: Long): Turn {
        val to = wanted.coerceAtMost(Command.MODE_COUNT)
        val ask = Ask("limit", tr("Raise your limit?"), listOf(AskOption(tr("Yes, up to {0}", names.mode(to)), "limit:$to"), AskOption(tr("Stay below"), "keep")), allowOther = false)
        return turn(words(GuideMoment.LIMIT, tr("Your limit is {0}.", names.mode(ceiling)), names.mode(ceiling)), ask, null, nowMs + interval)
    }

    private fun fit(p: GuidePlan) = p.copy(level = p.level.coerceAtMost(ceiling), max = ceiling)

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
                return turn(tr("That's the {0} we agreed. Easing off.", Durations.short((length / 1000).toInt())), END, eased, nowMs + END_WAIT_MS)
            }
            return finish(tr("No answer, so I'm ending here. Thanks!"))
        }
        if (p.paused) return turn(null, pending ?: READY, null, null)
        if (pending != null) {
            unanswered++
            if (steering != null) {
                if (nowMs - lastSignMs < LOST_MS) {
                    // No answer is fine too: it carries on by itself.
                    pending = null
                    return steer(p, nowMs) ?: turn(null, null, null, nowMs + STEER_EVERY_MS)
                }
                if (pending?.id != HERE.id) return turn(words(GuideMoment.STILL_THERE, ""), HERE, null, nowMs + interval)
                // Nobody there: go easy, and look again now and then.
                val again = minOf(timeLeftCheck(nowMs) ?: Long.MAX_VALUE, nowMs + RISE_EVERY_MS)
                if (p.level <= EASY) return turn(null, HERE, null, again)
                val next = GuidePlan(EASY, GuidePattern.STEADY, GuideSpeed.SLOW)
                explain(next, tr("I have not heard from you"), nowMs)
                return turn(tr("I'll go easy until I hear from you."), HERE, next, again)
            }
            if (unanswered >= 2) {
                return turn(tr("I'll keep it like this. Tap whenever you like."), pending, null, timeLeftCheck(nowMs))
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
                return turn(tr("Here's a task: {0}.", next.text.replaceFirstChar { it.lowercase(Locale.ROOT) }), null, null, timeLeftCheck(nowMs)).copy(task = next)
            }
        }
        if (steering != null) {
            if (nowMs - lastSignMs >= LOST_MS) return turn(words(GuideMoment.STILL_THERE, ""), HERE, null, nowMs + interval)
            // Mostly it just does its thing; now and then it asks.
            if (checkIns % 4 != 0) return steer(p, nowMs) ?: turn(null, null, null, nowMs + STEER_EVERY_MS)
        }
        val ask = when {
            happyStreak >= 2 && p.level < ceiling -> READY_FOR_MORE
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
            return turn(words(GuideMoment.TASK_MISSED, tr("That's okay, that one was hard.")), pending, null, nowMs + interval)
        }
        tasksDone++
        lastSignMs = nowMs
        val level = p.level + 1
        if (taskReward && !p.paused && level <= ceiling) {
            interval = AFTER_CHANGE_MS
            return turn(tr("You did it: {0}! Going up to {1}.", Durations.short(finished.seconds), names.mode(level)), null, p.copy(level = level), nowMs + interval)
        }
        return turn(words(GuideMoment.TASK_DONE, tr("You did it: {0}!", Durations.short(finished.seconds)), Durations.short(finished.seconds)), pending, null, nowMs + interval)
    }

    /** The agreed length, which a rule may cap; 0 = until stopped. */
    private fun agree(minutes: Int, elapsed: Long = 0) {
        val total = if (minutes == 0) 0 else minutes + (elapsed / 60_000).toInt()
        lengthMs = (style?.limits?.minutes(total) ?: total) * 60_000L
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
        if (after != null) lastSignMs = nowMs
        if (!checkIn || steering != null) {
            // Steering allows single steps up to the agreed limit, unless something speaks against it.
            val steps = if (steering != null && after !is GuideAction.Less && mood?.good != false && nowMs - lastRiseMs >= RISE_EVERY_MS && nowMs - lastSignMs < LOST_MS) 1 else 0
            val maxUp = when (after) {
                is GuideAction.More -> 2
                GuideAction.Surprise -> 1
                is GuideAction.Level -> Command.MODE_COUNT
                else -> steps
            }
            val requested = reply.level ?: p.level
            val base = if (p.paused) resumeLevel else p.level
            val level = when {
                requested == 0 -> 0
                after is GuideAction.Level -> after.level.coerceAtMost(ceiling)
                else -> requested.coerceIn((base - 2).coerceAtLeast(1), maxOf((base + maxUp).coerceAtMost(ceiling), 1))
            }
            val avoid = style?.let(GuideOpening::avoided).orEmpty()
            val candidate = GuidePlan(level, reply.pattern?.takeIf { it !in avoid } ?: p.pattern, reply.speed ?: p.speed, ceiling)
            if (candidate != p) {
                if (level > p.level) lastRiseMs = nowMs
                explain(candidate, if (checkIn) tr("I felt like a change") else tr("it answers what you said"), nowMs)
                if (level == 0 && !p.paused) resumeLevel = p.level
                next = candidate
            }
        }
        val ask = reply.ask?.let { q ->
            val options = reply.options.map { AskOption(it) }
            if (options.size >= 2) Ask("ai", q, options) else null
        }
        if (next != null) interval = AFTER_CHANGE_MS
        if (next?.paused == true && ask == null) return turn(reply.say ?: tr("Paused."), READY, next, null)
        return turn(reply.say, ask, next, if ((next ?: p).paused) null else nowMs + interval)
    }

    /**
     * Whether a model may lead this check-in instead of the rules: only while the guide
     * steers, nothing is open and the person was there a moment ago. Now and then is enough.
     */
    fun mayImprovise(nowMs: Long): Boolean {
        val length = lengthMs ?: 0L
        return steering != null && plan?.paused == false && pending == null && task == null &&
            (length == 0L || elapsedMs(nowMs) < length * 0.85) && nowMs - lastSignMs < LOST_MS && ++improvised % 3 == 0
    }
    private var improvised = 0

    /** More than the person agreed to: the rules ask about the limit, no model decides that. */
    fun beyondLimit(action: GuideAction?): Boolean = ceiling < Command.MODE_COUNT && when (action) {
        is GuideAction.More -> (plan?.level ?: 0) >= ceiling
        is GuideAction.Level -> action.level > ceiling
        else -> false
    }

    /** The state, for the model; [seen] is what the phone notices right now. */
    fun snapshot(nowMs: Long, seen: Glimpse? = null): GuidePrompt.State = GuidePrompt.State(
        plan = plan ?: GuidePlan(0),
        elapsedSeconds = (elapsedMs(nowMs) / 1000).toInt(),
        lengthSeconds = lengthMs?.let { (it / 1000).toInt() } ?: 0,
        recent = transcript.takeLast(6),
        senses = Lang.english { seen?.describe() },
        task = Lang.english { task?.text },
        persona = style?.persona?.prompt(),
        about = style?.let { Lang.english { AboutPerson.prompt(it.notes, it.habits) } },
        wishes = style?.brief?.words,
        mood = mood?.takeIf { style != null && (moodAtMs == 0L || nowMs - moodAtMs < MOOD_FADES_MS) }?.labelEn,
        ceiling = ceiling,
        steers = steering != null,
        skills = style?.let { s -> SkillPicker.pick(s.skills, (transcript.filter { !it.fromGuide }.takeLast(4).map { it.text } + listOfNotNull(s.brief?.words, mood?.labelEn)).joinToString(" ")) }.orEmpty(),
        rules = style?.rules.orEmpty(),
    )

    private fun finish(say: String): Turn {
        ended = true
        endTask()
        return turn(say, null, null, null, stop = true)
    }

    private fun turn(say: String?, ask: Ask?, plan: GuidePlan?, checkInAt: Long?, stop: Boolean = false): Turn {
        val fitted = plan?.let(::fit)
        if (fitted != null) this.plan = fitted
        pending = ask
        if (!say.isNullOrEmpty()) transcript += GuideLine(true, say)
        if (ask != null && transcript.lastOrNull()?.text != ask.text) transcript += GuideLine(true, ask.text)
        return Turn(say?.ifEmpty { null }, ask, fitted, stop, checkInAt)
    }

    companion object {
        const val FIRST_CHECK_MS = 30_000L
        const val AFTER_CHANGE_MS = 25_000L
        const val MAX_CHECK_MS = 180_000L
        const val END_WAIT_MS = 30_000L
        /** How often the guide changes something while it steers. */
        const val STEER_EVERY_MS = 40_000L
        const val RISE_EVERY_MS = 60_000L
        /** Without any sign of the person for this long, nothing goes up any more. */
        const val LOST_MS = 240_000L
        private const val MOOD_EVERY_MS = 75_000L
        private const val MOOD_FADES_MS = 180_000L
        /** Without a time limit, the session rises and rests in rounds of this length. */
        private const val OPEN_ROUND_MS = 12 * 60_000L
        private const val EASY = 2

        private fun opts(vararg pairs: Pair<String, String>) = pairs.map { AskOption(it.first, it.second) }

        val LENGTH get() = Ask("length", tr("How long shall we go?"), opts(tr("10 min") to "len:10", tr("20 min") to "len:20", tr("30 min") to "len:30", tr("Until I stop") to "len:0"))
        val START get() = Ask("start", tr("How would you like to start?"), opts(tr("Gentle") to "start:gentle", tr("Medium") to "start:medium", tr("Strong") to "start:strong", tr("Surprise me") to "start:surprise"))
        val FEEL get() = Ask(
            "feel", tr("How are you feeling right now?"),
            opts(tr("Excited") to "feel:EXCITED", tr("Relaxed") to "feel:RELAXED", tr("Bored") to "feel:BORED", tr("Tired") to "feel:TIRED", tr("Stressed") to "feel:STRESSED", tr("Just start") to "feel:skip"),
        )
        val PLAN get() = Ask("plan", tr("Shall we?"), opts(tr("Let's go") to "plan:go", tr("Softer") to "plan:softer", tr("Stronger") to "plan:stronger", tr("I'll choose") to "plan:choose"))
        private val BORED_ASK get() = Ask("bored", tr("What would help?"), opts(tr("Change it up") to "surprise", tr("A bit stronger") to "more", tr("Faster") to "faster", tr("I'm fine") to "keep"))
        private val TENSE_ASK get() = Ask("tense", tr("What feels right?"), opts(tr("Softer") to "less", tr("Slower") to "slower", tr("Pause") to "pause", tr("I'm fine") to "keep"))
        private val TIRED_ASK get() = Ask("tired", tr("What would you like?"), opts(tr("Slow down") to "slower", tr("Softer") to "less", tr("Finish") to "end", tr("Keep going") to "keep"))
        private val BETTER get() = Ask("better", tr("Is this better?"), opts(tr("Yes, better") to "keep", tr("Still too much") to "less:2", tr("Pause") to "pause", tr("Stop") to "stop"))
        private val HERE get() = Ask("here", tr("All good?"), opts(tr("I'm here") to "keep", tr("Softer") to "less", tr("Pause") to "pause", tr("Stop") to "stop"))
        private val REACTIONS get() = mapOf(
            Mood.EXCITED to tr("Excited? I like that!"),
            Mood.HAPPY to tr("Lovely, let's keep that feeling."),
            Mood.RELAXED to tr("Nice. Let's keep it that way."),
            Mood.BORED to tr("Bored? We can change that."),
            Mood.TIRED to tr("Tired, got it. Then we take it slow."),
            Mood.STRESSED to tr("Stressed, got it. Let's get that off your shoulders."),
            Mood.TOO_MUCH to tr("That sounds like a lot. Very gentle, then."),
        )
        val HOW get() = Ask("how", tr("How is this?"), opts(tr("More") to "more", tr("Just right") to "keep", tr("Less") to "less", tr("Pause") to "pause"))
        val READY_FOR_MORE get() = Ask("ready", tr("Ready for a little more?"), opts(tr("Yes, a bit more") to "more", tr("Stay here") to "keep", tr("Change it up") to "surprise"))
        val MOVE get() = Ask("move", tr("Want it to move?"), opts(tr("Waves") to "pattern:waves", tr("Pulses") to "pattern:pulses", tr("Keep it steady") to "keep"))
        val SPEED get() = Ask("speed", tr("Faster or slower changes?"), opts(tr("Faster") to "faster", tr("Just right") to "keep", tr("Slower") to "slower", tr("Steady") to "pattern:steady"))
        val READY get() = Ask("paused", tr("Ready to continue?"), opts(tr("Continue") to "resume", tr("Gentler") to "resume:gentler", tr("Stop") to "stop"))
        val GENTLEST get() = Ask("gentlest", tr("Pause, or stay at the gentlest?"), opts(tr("Pause") to "pause", tr("Stay here") to "keep", tr("Stop") to "stop"))
        val TASKS get() = Ask(
            "tasks", tr("Want me to give you tasks?"),
            opts(tr("Yes, and go up when I finish one") to "tasks:up", tr("Yes, just tasks") to "tasks:on", tr("No tasks") to "tasks:off"),
        )
        private val YES = Regex("(?i)\\b(yes|yeah|yep|sure|okay|ok|please|go on|do it)\\b")
        private val OFFERS_MORE = Regex("(?i)\\b(more|stronger|higher|up|increase|intense|harder|further)\\b")
        val END get() = Ask("end", tr("Keep going?"), opts(tr("5 more min") to "extend:5", tr("10 more min") to "extend:10", tr("End now") to "end"))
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
        /** Who the guide is, see [Persona.prompt]. */
        val persona: String? = null,
        /** What is remembered about the person. */
        val about: String? = null,
        /** The person's own plan for this session. */
        val wishes: String? = null,
        val mood: String? = null,
        val ceiling: Int = Command.MODE_COUNT,
        val steers: Boolean = false,
        val skills: List<Skill> = emptyList(),
        val rules: List<Rule> = emptyList(),
    )

    data class Reply(
        val level: Int?,
        val pattern: GuidePattern?,
        val speed: GuideSpeed?,
        val say: String?,
        val ask: String?,
        val options: List<String>,
    )

    /** [event] says what just happened, e.g. the answer. [short] keeps it small, for models with little room. */
    fun build(state: State, event: String, short: Boolean = false): String = buildString {
        val language = Lang.answerIn
        Lang.english { write(state, event, short, language) }
    }

    private fun StringBuilder.write(state: State, event: String, short: Boolean, language: String?) {
        val room = if (short) 220 else 700
        appendLine("You are a friendly guide running a live session on a remote with levels 1 (gentlest) to 9 (strongest); level 0 pauses.")
        appendLine("Patterns: steady (one level), waves (rises and falls around the level), pulses (on and off).")
        appendLine("Rules: change gradually, at most 2 levels at a time unless the person names a level. Only go up when the person asks for more or agrees. Keep every sentence short and kind. Offer 2 to 4 short answers.")
        state.persona?.let { appendLine(it.take(room)) }
        if (state.ceiling < Command.MODE_COUNT) appendLine("Never go above level ${state.ceiling}; the person set this limit.")
        if (state.steers) appendLine("The person lets you lead: you may change level (one step), pattern and speed by yourself.")
        RuleBook.prompt(state.rules, short)?.let(::appendLine)
        SkillPicker.prompt(state.skills, short)?.let(::appendLine)
        state.about?.let { appendLine("About the person: ${it.take(room)}") }
        state.wishes?.let { appendLine("Their plan for today: \"${it.take(room)}\"") }
        state.mood?.let { appendLine("They seem $it.") }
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
            for (line in state.recent.takeLast(if (short) 3 else 6)) appendLine((if (line.fromGuide) "Guide: " else "Person: ") + line.text.replace('\n', ' '))
        }
        appendLine("What happened: ${event.replace('\n', ' ')}")
        language?.let { appendLine("$it This is for SAY, ASK and OPTIONS.") }
        appendLine("Reply in exactly this format and nothing else:")
        appendLine("LEVEL: <0-9>")
        appendLine("PATTERN: <steady, waves or pulses>")
        appendLine("SPEED: <slow, medium or fast>")
        appendLine("SAY: <one short sentence>")
        appendLine("ASK: <one short question>")
        appendLine("OPTIONS: <answer> | <answer> | <answer>")
        appendLine()
        appendLine("Example, for a person who said it is boring:")
        appendLine("LEVEL: ${p.level}")
        appendLine("PATTERN: ${if (p.pattern == GuidePattern.PULSES) "waves" else "pulses"}")
        appendLine("SPEED: fast")
        appendLine("SAY: Let's wake things up with a new rhythm!")
        appendLine("ASK: Better like this?")
        appendLine("OPTIONS: Much better | A bit stronger | Too fast")
    }

    /** Reads a reply; null when it has nothing usable. */
    fun parse(answer: String): Reply? {
        val fields = mutableMapOf<String, String>()
        // Small models like to write the answers below each other instead of on one line.
        val listed = mutableListOf<String>()
        var inOptions = false
        for (raw in answer.lineSequence()) {
            val line = raw.trim().trim('*', '`', '-', '•', ' ')
            val m = FIELD.find(line)
            if (m != null) {
                val key = m.groupValues[1].lowercase(Locale.ROOT)
                inOptions = key == "options" && key !in fields
                fields.putIfAbsent(key, m.groupValues[2].trim())
            } else if (inOptions && line.isNotEmpty()) {
                listed += line.replace(NUMBERED, "")
            }
        }
        if (listed.isNotEmpty() && fields["options"].isNullOrEmpty()) fields["options"] = listed.joinToString("|")
        if (fields.isEmpty()) return null
        val level = fields["level"]?.let { Regex("\\d").find(it)?.value?.toInt() }?.takeIf { it in 0..Command.MODE_COUNT }
        val pattern = fields["pattern"]?.lowercase(Locale.ROOT)?.let { v -> GuidePattern.entries.firstOrNull { v.contains(it.labelEn.trimEnd('s')) } }
        val speed = fields["speed"]?.lowercase(Locale.ROOT)?.let { v -> GuideSpeed.entries.firstOrNull { v.contains(it.labelEn) } }
        val say = fields["say"]?.let(::clean)?.take(MAX_SAY)?.ifEmpty { null }
        val ask = fields["ask"]?.let(::clean)?.take(MAX_ASK)?.ifEmpty { null }
        val options = fields["options"].orEmpty()
            .split('|', '/', ';', '｜', '；')
            .map { clean(it).take(MAX_OPTION) }
            .filter { it.isNotEmpty() }
            .distinct()
            .take(4)
        if (level == null && say == null && ask == null) return null
        return Reply(level, pattern, speed, say, ask, if (options.size >= 2) options else emptyList())
    }

    private val FIELD = Regex("(?i)^(level|pattern|speed|say|ask|options)\\s*[:=：]\\s*(.*)$")
    private val NUMBERED = Regex("(?i)^(?:answer|option)?\\s*\\d*\\s*[:.)：、]\\s*")

    private fun clean(s: String) = s.trim().trim('"', '\'', '*', '`', '<', '>', '[', ']').replace(Regex("\\s+"), " ").trim()

    private const val MAX_SAY = 120
    private const val MAX_ASK = 90
    private const val MAX_OPTION = 28
}

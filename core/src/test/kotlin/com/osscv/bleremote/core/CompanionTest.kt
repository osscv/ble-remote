package com.osscv.bleremote.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlin.random.Random

/** Characters, names, moods, plans in words, memory, chats, usage and steering. */
class CompanionTest {

    // --- Choosing an answer by voice ---

    private val softness = listOf(AskOption("Gentle", "a"), AskOption("Medium", "b"), AskOption("Strong", "c"))

    @Test
    fun spokenAnswersPickTheRightOption() {
        fun pick(text: String, options: List<AskOption> = softness) = SpokenChoice.pick(text, options)?.label
        assertEquals("Gentle", pick("gentle"))
        assertEquals("Gentle", pick("I'd like the gentle one please"))
        assertEquals("Medium", pick("the second one"))
        assertEquals("Medium", pick("number two"))
        assertEquals("Strong", pick("the last one"))
        assertNull(pick("what is the weather"))
        assertNull(pick(""))
        val yesNo = listOf(AskOption("Yes, a bit more"), AskOption("No, stay here"))
        assertEquals("Yes, a bit more", pick("yeah", yesNo))
        assertEquals("No, stay here", pick("nope", yesNo))
        val times = listOf(AskOption("10 min"), AskOption("20 min"), AskOption("Until I stop"))
        assertEquals("20 min", pick("twenty minutes please", times))
        assertEquals("Until I stop", pick("until I stop", times))
        // The longer answer wins over a shorter one inside it.
        assertEquals("Keep going", pick("keep going", listOf(AskOption("Keep"), AskOption("Keep going"))))
        assertEquals("One: Gentle. Two: Medium. Three: Strong.", SpokenChoice.readOut(softness))
    }

    // --- Being called by name ---

    @Test
    fun hearsItsName() {
        assertEquals("a bit softer", CalledName.heard("Hey Nova, a bit softer", "Nova"))
        assertEquals("softer", CalledName.heard("nova softer", "Nova"))
        assertEquals("softer please", CalledName.heard("softer please Nova", "Nova"))
        assertEquals("", CalledName.heard("Hey Nova!", "Nova"))
        assertEquals("stop", CalledName.heard("ok nova stop", "Nova"))
        // Speech services spell names their own way.
        assertEquals("faster", CalledName.heard("hey novah faster", "Nova"))
        assertEquals("go on", CalledName.heard("hey Mister Fox go on", "Mr Fox".replace("Mr", "Mister")))
        assertNull(CalledName.heard("a bit softer", "Nova"))
        assertNull(CalledName.heard("maximum please", "Max"))
        assertNull(CalledName.heard("I never asked", "Nova"))
    }

    @Test
    fun charactersAreTidiedAndBuiltInsStay() {
        val own = Persona("x1", "  Captain \n  Whisker the very long name  ", Manner.COACH, "Talks like a pirate", maxLevel = 40)
        val list = Personas.decode(Personas.encode(listOf(own, Persona.BUILT_IN[0].copy(name = "Nora"))))
        assertEquals(Persona.BUILT_IN.size + 1, list.size)
        assertEquals("Nora", list[0].name)
        val saved = list.last()
        assertTrue(saved.name.length <= Persona.MAX_NAME)
        assertEquals(9, saved.maxLevel)
        assertFalse(saved.builtIn)
        assertTrue(saved.prompt().contains("Talks like a pirate."))
        assertEquals(Persona.BUILT_IN, Personas.decode("nonsense"))
        assertEquals("Nova", Persona("y", "   ").tidy().name)
    }

    // --- Mood ---

    @Test
    fun readsTheMoodFromWords() {
        fun mood(text: String) = MoodReader.fromWords(text)
        assertEquals(Mood.BORED, mood("this is kind of boring"))
        assertEquals(Mood.EXCITED, mood("wow I'm so excited"))
        assertEquals(Mood.TOO_MUCH, mood("ouch that's too much"))
        assertEquals(Mood.TIRED, mood("I'm really tired"))
        assertEquals(Mood.STRESSED, mood("I had a long day"))
        assertEquals(Mood.RELAXED, mood("very relaxed"))
        assertEquals(Mood.HAPPY, mood("not boring at all"))
        assertEquals(Mood.STRESSED, mood("I don't feel good"))
        assertEquals(Mood.STRESSED, mood("not really relaxed"))
        assertNull(mood("not tired"))
        assertNull(mood("play mode three"))
    }

    @Test
    fun comparesTheVoiceWithHowThePersonUsuallySounds() {
        val reader = MoodReader()
        var t = 0L
        fun say(text: String, loud: Int, seconds: Float, seen: Glimpse? = null): MoodGuess? {
            val n = 10
            repeat(n) { reader.loudness(loud, t + (it * seconds * 1000 / n).toLong()) }
            t += (seconds * 1000).toLong()
            return reader.heard(text, t, seen).also { t += 3_000 }
        }
        // The first phrases only teach it how this person sounds.
        assertNull(say("let us begin with something now", 50, 2.5f))
        assertNull(say("and then we go on like this", 50, 2.5f))
        val lively = say("go on with that thing now please", 75, 1.2f)
        assertEquals(Mood.EXCITED, lively?.mood)
        assertFalse(lively!!.sure)
        assertTrue(MoodClue.LOUDER in lively.clues && MoodClue.FASTER in lively.clues)
        // Words beat the voice.
        val said = say("I am bored of this one now", 80, 1.2f)
        assertEquals(Mood.BORED, said?.mood)
        assertTrue(said!!.sure)
    }

    // --- A plan in the person's own words ---

    @Test
    fun understandsAPlanInOwnWords() {
        val b = SessionBrief.read("Twenty minutes please, start gentle and slowly build up, never above five, no pulses, and ask me before you change anything")
        assertEquals(20, b.minutes)
        assertEquals(2, b.startLevel)
        assertEquals(5, b.maxLevel)
        assertEquals(Arc.BUILD, b.arc)
        assertEquals(setOf(GuidePattern.PULSES), b.avoid)
        assertNull(b.pattern)
        assertEquals(false, b.steers)
        assertEquals(listOf("20 min", "Starts with Mode 2", "Never above Mode 5", "Builds up slowly", "No pulses", "I ask before I change anything"), b.points())

        val c = SessionBrief.read("I had a long day. Take the lead for half an hour, slow waves, surprise me near the end")
        assertEquals(30, c.minutes)
        assertEquals(GuidePattern.WAVES, c.pattern)
        assertEquals(GuideSpeed.SLOW, c.speed)
        assertEquals(Arc.SURPRISE, c.arc)
        assertEquals(true, c.steers)
        assertEquals(Mood.STRESSED, c.mood)

        assertEquals(0, SessionBrief.read("until I say stop").minutes)
        assertEquals(90, SessionBrief.read("1.5 hours").minutes)
        assertEquals(15, SessionBrief.read("5 min warm up, 15 min in total").minutes)
        assertFalse(SessionBrief.read("be nice to me").says)
    }

    @Test
    fun findsTheLimitSomeoneNames() {
        fun top(text: String) = SessionBrief.ceiling(text)
        assertEquals(4, top("never above mode 4, gently up and down"))
        assertEquals(5, top("don't go over five"))
        assertEquals(6, top("max 6"))
        assertEquals(6, top("a maximum of level 6"))
        assertEquals(6, top("stay below 7"))
        assertEquals(3, top("nothing stronger than 3 please"))
        assertEquals(4, top("at most 4"))
        // Times are not levels.
        assertNull(top("no more than 5 minutes"))
        assertNull(top("max 3 min"))
        assertNull(top("under 5 min"))
        assertNull(top("play mode 4"))
    }

    // --- Memory and habits ---

    @Test
    fun remembersWhatIsSaidAboutOneself() {
        fun read(text: String) = Memories.read(text, "id", 1)
        assertEquals(MemoryKind.LIKE to "slow waves", read("I really love slow waves!")?.let { it.kind to it.text })
        assertEquals(MemoryKind.DISLIKE to "pulses", read("I don't like pulses")?.let { it.kind to it.text })
        assertEquals("Called Sam", read("call me sam")?.text)
        assertEquals(MemoryKind.ABOUT to "my back hurts sometimes", read("Remember that my back hurts sometimes")?.let { it.kind to it.text })
        assertEquals("slow waves", read("remember I like slow waves")?.text)
        assertEquals(MemoryKind.ABOUT, read("I usually do this in the evening")?.kind)
        assertNull(read("I like it"))
        assertNull(read("do you think I like waves?"))
        assertNull(read("a bit softer"))

        var notes = emptyList<MemoryNote>()
        for ((i, said) in listOf("I like pulses", "call me sam", "I don't like pulses", "call me Kim").withIndex()) {
            notes = Memories.add(notes, Memories.read(said, "n$i", i.toLong())!!)
        }
        assertEquals(listOf("Called Kim", "pulses"), notes.map { it.text })
        assertEquals(MemoryKind.DISLIKE, notes[1].kind)
        assertEquals("Kim", Memories.callName(notes))
        assertEquals(notes, Memories.decode(Memories.encode(notes)))
    }

    private fun record(id: Int, day: Int, hour: Int, minutes: Int, title: String, level: Float, feeling: Int = 0) = SessionRecord(
        "r$id", LocalDateTime.of(2026, 3, day, hour, 0).toEpochSecond(ZoneOffset.UTC) * 1000, minutes * 60, minutes * 60, title, level, level.toInt(), feeling = feeling,
    )

    @Test
    fun findsHabitsInTheRecords() {
        assertEquals(Habits.NONE, Habits.of(emptyList(), ZoneOffset.UTC))
        assertTrue(Habits.of(listOf(record(1, 1, 20, 10, "A", 3f)), ZoneOffset.UTC).sentences().isEmpty())
        // Sundays in March 2026: 1, 8, 15, 22, 29.
        val h = Habits.of(
            listOf(
                record(1, 1, 21, 20, "Calm Tide", 3f, 5), record(2, 8, 20, 20, "Calm Tide", 3f, 5), record(3, 15, 21, 25, "Calm Tide", 4f, 4),
                record(4, 18, 9, 10, "Storm", 7f, 2), record(5, 22, 22, 20, "Storm", 6f, 1),
            ),
            ZoneOffset.UTC,
        )
        assertEquals(20, h.minutes)
        assertEquals(4, h.level)
        assertEquals(Habits.PartOfDay.EVENING, h.partOfDay)
        assertEquals(DayOfWeek.SUNDAY, h.day)
        assertEquals("Calm Tide", h.favourite)
        assertEquals("Calm Tide", h.feltBest)
        assertEquals(3, h.goodLevel)
        val prompt = AboutPerson.prompt(listOf(MemoryNote("a", MemoryKind.LIKE, "slow waves", 0)), h)!!
        assertTrue(prompt, prompt.startsWith("Likes: slow waves. Usually in the evening"))
        assertNull(AboutPerson.prompt(emptyList(), Habits.NONE))
    }

    // --- Chats ---

    @Test
    fun chatsKeepTheirPlace() {
        var a = Chat("a", createdAt = 1, changedAt = 1).with(ChatLine(false, "Hi!"), 2).with(ChatLine(true, "something calm for the evening, about twenty minutes long"), 3)
        assertEquals("Something calm for the evening, about…", a.title)
        val b = Chat("b", createdAt = 5, changedAt = 5).with(ChatLine(true, "storm"), 6)
        var all = Chats.put(Chats.put(emptyList(), a), b)
        assertEquals(listOf("b", "a"), all.map { it.id })
        a = a.with(ChatLine(false, "Here it is", "12 tokens"), 9)
        all = Chats.put(all, a)
        assertEquals(listOf("a", "b"), all.map { it.id })
        assertEquals("Here it is", all[0].preview)
        assertEquals(listOf("a"), Chats.search(all, "CALM twenty").map { it.id })
        // An empty chat is not worth keeping.
        assertEquals(2, Chats.put(all, Chat("c", createdAt = 10, changedAt = 10)).size)
        assertEquals(all, Chats.decode(Chats.encode(all)))
        repeat(400) { a = a.with(ChatLine(true, "x"), 10L + it) }
        assertEquals(Chat.MAX_LINES, a.lines.size)
    }

    // --- Usage ---

    @Test
    fun countsWhatTheAiUsed() {
        val day = LocalDate.of(2026, 3, 10)
        fun at(d: Int) = LocalDateTime.of(2026, 3, d, 12, 0).toEpochSecond(ZoneOffset.UTC) * 1000
        var log = UsageLog()
        log = log.add(AiCall(at(9), "Small", AiPlace.PHONE, ModelJob.TALK, 300, 112, 3_200, 41.5f), ZoneOffset.UTC)
        log = log.add(AiCall(at(10), "Small", AiPlace.PHONE, ModelJob.TALK, 100, 50, 1_000), ZoneOffset.UTC)
        log = log.add(AiCall(at(10), "Small", AiPlace.PHONE, ModelJob.TALK, 100, 50, 1_000), ZoneOffset.UTC)
        log = log.add(AiCall(at(10), "Big", AiPlace.SERVICE, ModelJob.CREATE, 1_000, 200, 2_000, estimated = true), ZoneOffset.UTC)
        assertEquals("412 tokens · 3.2 s · 42 tokens/s", log.recent.last().line())
        assertEquals("about 1,200 tokens · 2.0 s · 100 tokens/s", log.recent.first().line())
        assertEquals(3, log.days.size)
        val all = log.totals()
        assertEquals(4, all.all.calls)
        assertEquals(1_912, all.all.tokens)
        assertEquals(listOf("Big", "Small"), all.models.map { it.model })
        assertEquals(1_500, log.totals(day).all.tokens)
        assertEquals(listOf(0L, 412L, 1_500L), log.perDay(day, 3).map { it.second })
        assertEquals(log, UsageLog.decode(log.encode()))
        assertEquals("12.4k", AiCall.count(12_400))
        assertEquals("1.2M", AiCall.count(1_200_000))
        assertEquals("4.5 tokens/s", AiCall.speed(4.5f))
    }

    // --- The guide with a character ---

    private fun guide(style: GuideStyle, seed: Int = 1) = GuideSession(random = Random(seed), style = style)

    @Test
    fun asksHowOneFeelsAndProposesSomethingThatFits() {
        val g = guide(GuideStyle(persona = Persona.BUILT_IN[0], callName = "Sam", places = PlaceMode.BUILT_IN))
        val first = g.begin()
        assertTrue(first.say!!, first.say!!.contains("Sam") && first.say!!.contains("I'm Nova."))
        assertEquals("feel", first.ask?.id)
        val where = g.act(GuideAction.fromText("pretty stressed today", "feel")!!, "feel", 0)
        assertEquals(Mood.STRESSED, g.mood)
        assertEquals("place", where.ask?.id)
        val idea = g.act(GuideAction.fromText("outdoors", "place")!!, "place", 0)
        assertEquals("Outdoors", g.place?.name)
        assertEquals("plan", idea.ask?.id)
        assertNull(idea.plan)
        assertEquals(2, g.opening!!.level)
        assertTrue(g.opening!!.ceiling <= 4)
        // More than the place allows is not possible.
        repeat(9) { g.act(GuideAction.Adjust(1), "plan", 0) }
        assertEquals(4, g.opening!!.ceiling)
        // Changing the plan in words.
        g.act(GuideAction.fromText("ten minutes and never above 3", "plan")!!, "plan", 0)
        assertEquals(10, g.opening!!.minutes)
        assertEquals(3, g.opening!!.ceiling)
        val start = g.act(GuideAction.fromText("sounds good", "plan")!!, "plan", 0)
        assertNotNull(start.plan)
        assertEquals(3, g.ceiling)
        assertTrue(g.steers)
        assertTrue(start.plan!!.program().timeline().segments.maxOf { it.mode } <= 3)
    }

    @Test
    fun anOwnPlanIsShownBackAndFollowed() {
        val brief = SessionBrief.read("fifteen minutes, start at 2, never above 5, no pulses, you decide")
        val g = guide(GuideStyle(persona = Persona.BUILT_IN[1], brief = brief))
        val first = g.begin()
        assertTrue(first.say!!, first.say!!.contains("I understood: 15 min; Starts with Mode 2; Never above Mode 5; No pulses; I decide what comes next."))
        g.act(GuideAction.Go, "plan", 0)
        assertEquals(5, g.ceiling)
        assertEquals(2, g.plan!!.level)
    }

    @Test
    fun rulesHoldTheWholeSessionWhateverIsAsked() {
        val rules = listOf(Rule("1", "Never above 5"), Rule("2", "At most 20 minutes"), Rule("3", "No pulses"))
        for (seed in 1..20) {
            val g = guide(GuideStyle(persona = Persona.BUILT_IN[0], brief = SessionBrief.read("60 min, start at 4, never above 9, build up, you decide"), rules = rules), seed)
            g.begin()
            assertTrue(g.opening!!.ceiling <= 5)
            assertEquals(20, g.opening!!.minutes)
            val plans = run(g, 40) { it % 60_000 == 0L }
            assertTrue(plans.isNotEmpty())
            for ((_, p) in plans) {
                assertTrue("${p.level}", p.level <= 5)
                assertTrue(p.pattern != GuidePattern.PULSES)
            }
            assertTrue("over after the time in the rule", g.ended || plans.last().first <= 20 * 60_000L)
        }
        // "Ask first" keeps it from steering by itself, also when the plan says otherwise.
        val asks = guide(GuideStyle(persona = Persona.BUILT_IN[0], brief = SessionBrief.read("20 min, never above 6, you decide"), rules = listOf(Rule("4", "Always ask first"))))
        asks.begin()
        asks.act(GuideAction.Go, "plan", 0)
        assertFalse(asks.steers)
    }

    @Test
    fun rulesCapFinishedProgramsInLevelAndLength() {
        val limits = RuleBook.limits(listOf(Rule("1", "Never above 4"), Rule("2", "At most 10 minutes")))
        for (scene in Scenes.all) {
            val held = limits.apply(scene.spec)
            assertTrue(scene.title, held.timeline().segments.maxOf { it.mode } <= 4)
            assertTrue(scene.title, ProgramLength.seconds(held)!! <= 10 * 60)
        }
        assertEquals(10, limits.minutes(0))
        assertEquals(5, limits.minutes(5))
        val short = ProgramSpec.Timer(Command.mode(2).code, 5, 0)
        assertEquals("nothing to change", short, limits.apply(short))
        assertEquals(30, RuleLimits().minutes(30))
    }

    @Test
    fun rulesAndFittingSkillsReachTheModel() {
        val rules = listOf(Rule("1", "Call me captain"))
        val prompt = ChatPrompt.build(Persona.BUILT_IN[0], null, null, emptyList(), "I am so tired today", skills = Skill.BUILT_IN, rules = rules)
        assertTrue(prompt.contains("Call me captain"))
        assertTrue(prompt.contains("[Winding down]"))
        assertFalse(prompt.contains("[Trainer]"))
        val plain = ChatPrompt.build(Persona.BUILT_IN[0], null, null, emptyList(), "Hello there")
        assertFalse(plain.contains("Rules from the person"))
    }

    /** Runs a whole session with someone who taps "I'm fine" now and then. */
    private fun run(g: GuideSession, minutes: Int, sign: (Long) -> Boolean): List<Pair<Long, GuidePlan>> {
        val plans = mutableListOf<Pair<Long, GuidePlan>>()
        var now = 0L
        val turn = g.act(GuideAction.Go, "plan", 0)
        turn.plan?.let { plans += 0L to it }
        var due = turn.checkInAtMs ?: Long.MAX_VALUE
        while (now < minutes * 60_000L && !g.ended) {
            now += 10_000
            if (sign(now)) g.sign(now)
            if (now >= due) {
                val next = g.checkIn(now)
                next.plan?.let { plans += now to it }
                due = next.checkInAtMs ?: Long.MAX_VALUE
            }
        }
        return plans
    }

    @Test
    fun steersWithinTheAgreedLimitAndOneStepAtATime() {
        for (seed in 1..40) {
            for (words in listOf("20 min, never above 6, build up", "20 min, never above 4, surprise me", "20 min, max 7, up and down")) {
                val g = guide(GuideStyle(persona = Persona.BUILT_IN[0], brief = SessionBrief.read("$words, you decide, no pulses")), seed)
                g.begin()
                val plans = run(g, 20) { it % 60_000 == 0L }
                val top = g.ceiling
                assertTrue("changes: ${plans.size}", plans.size > 4)
                for ((_, p) in plans) {
                    assertTrue("$words: ${p.level} > $top", p.level in 0..top)
                    assertTrue(p.pattern != GuidePattern.PULSES)
                    if (!p.paused) assertTrue(p.program().timeline().segments.maxOf { it.mode } <= top)
                }
                var lastRise = -60_000L
                for ((a, b) in plans.zipWithNext()) {
                    assertTrue("jump ${a.second.level} -> ${b.second.level}", b.second.level - a.second.level <= 1)
                    if (b.second.level > a.second.level) {
                        assertTrue(b.first - lastRise >= GuideSession.RISE_EVERY_MS)
                        lastRise = b.first
                    }
                }
            }
        }
    }

    @Test
    fun withoutAnySignItNeverGoesUpAndThenGoesEasy() {
        val g = guide(GuideStyle(brief = SessionBrief.read("60 min, start at 3, never above 8, build up, you decide")))
        g.begin()
        val plans = run(g, 40) { false }
        val risen = plans.filter { it.first > GuideSession.LOST_MS }
        assertTrue(risen.zipWithNext().all { (a, b) -> b.second.level <= a.second.level })
        assertTrue("ended at ${g.plan!!.level}", g.plan!!.level <= 2)
        assertTrue(g.transcript.any { it.text.contains("go easy") })
    }

    @Test
    fun tooMuchGoesDownAtOnceAndStaysBelow() {
        val g = guide(GuideStyle(brief = SessionBrief.read("20 min, start at 6, never above 8, you decide")))
        g.begin()
        g.act(GuideAction.Go, "plan", 0)
        val turn = g.feel(MoodGuess(Mood.TOO_MUCH, true, listOf(MoodClue.WORDS)), 30_000)!!
        assertEquals(4, turn.plan!!.level)
        assertEquals(5, g.ceiling)
        assertEquals("better", turn.ask?.id)
        assertTrue(g.analysis!!.noticed.first().contains("overwhelmed"))
        // Asking for more now runs into the new limit, which only the person can lift.
        g.act(GuideAction.More(1), null, 60_000)
        val limit = g.act(GuideAction.More(1), null, 90_000)
        assertEquals("limit", limit.ask?.id)
        assertNull(limit.plan)
        g.act(GuideAction.Limit(6), "limit", 95_000)
        assertEquals(6, g.ceiling)
        assertEquals(6, g.plan!!.level)
    }

    @Test
    fun aGuessedMoodNeverMakesItStronger() {
        for (mood in Mood.entries) {
            val g = guide(GuideStyle(persona = Persona.BUILT_IN[0].copy(steers = false), brief = SessionBrief.read("20 min, start at 4, never above 8")))
            g.begin()
            g.act(GuideAction.Go, "plan", 0)
            val turn = g.feel(MoodGuess(mood, false, listOf(MoodClue.LOUDER)), 100_000)
            assertTrue("$mood", (turn?.plan?.level ?: 4) <= 4)
        }
        // Boredom is asked about, with answers to tap or say.
        val g = guide(GuideStyle(brief = SessionBrief.read("20 min, never above 8")))
        g.begin()
        g.act(GuideAction.Go, "plan", 0)
        val asked = g.feel(MoodGuess(Mood.BORED, false, listOf(MoodClue.QUIETER)), 100_000)
        assertEquals("bored", asked?.ask?.id)
        // Not again right away.
        assertNull(g.feel(MoodGuess(Mood.BORED, false, emptyList()), 110_000))
    }

    @Test
    fun everyCharacterHasWordsForEveryMoment() {
        for (m in Manner.entries) {
            val voice = GuideVoice(m, Random(1))
            for (moment in GuideMoment.entries) {
                val a = voice.line(moment, "X")
                assertTrue(a.isNotBlank() && "{x}" !in a)
                assertTrue("$m $moment repeats", voice.line(moment, "X") != a)
            }
        }
    }

    @Test
    fun aModelIsToldWhoItIsAndWhatWasAgreed() {
        val own = Persona("c", "Captain", Manner.PLAYFUL, "Talks like a pirate", maxLevel = 6)
        val g = guide(GuideStyle(persona = own, notes = listOf(MemoryNote("a", MemoryKind.LIKE, "slow waves", 0)), brief = SessionBrief.read("Be very kind to me, 20 min, max 5")))
        g.begin()
        g.act(GuideAction.Go, "plan", 0)
        val prompt = GuidePrompt.build(g.snapshot(1_000), "The person said: hi")
        for (part in listOf("Your name is Captain", "Talks like a pirate.", "Never go above level 5", "Likes: slow waves", "\"Be very kind to me, 20 min, max 5\"")) {
            assertTrue("missing $part in\n$prompt", part in prompt)
        }
        // A model that ignores the limit does not get past it.
        val turn = g.applyReply(checkNotNull(GuidePrompt.parse("LEVEL: 9\nPATTERN: pulses\nSAY: Arr!")), GuideAction.More(2), checkIn = false, nowMs = 2_000)
        assertTrue((turn.plan ?: g.plan)!!.level <= 5)
    }
}

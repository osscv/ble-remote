package com.osscv.bleremote.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

class TogetherTest {

    // --- Guard ---

    @Test
    fun `calls stop what plays from the start, other things only when chosen`() {
        val g = Guard(GuardSettings())
        assertNull(g.update(emptySet()))
        assertEquals(Interruption.RINGING, g.update(setOf(Interruption.RINGING)))
        assertNull("only once", g.update(setOf(Interruption.RINGING)))
        assertEquals(Interruption.CALL, g.update(setOf(Interruption.CALL)))
        assertNull(g.update(emptySet()))
        assertNull(g.update(setOf(Interruption.HEADPHONES)))
        assertEquals(Interruption.HEADPHONES, Guard(GuardSettings().with(Interruption.HEADPHONES, true)).update(setOf(Interruption.HEADPHONES)))
        assertNull(Guard(GuardSettings(emptySet())).update(setOf(Interruption.CALL)))
    }

    @Test
    fun `a single moment can happen again, a call counts once`() {
        val g = Guard(GuardSettings(Interruption.entries.map { it.name }.toSet()))
        assertEquals(Interruption.FACE_DOWN, g.update(setOf(Interruption.FACE_DOWN)))
        assertEquals(Interruption.FACE_DOWN, g.update(setOf(Interruption.FACE_DOWN)))
    }

    @Test
    fun `during a call nothing starts by itself or by others, and a person is asked`() {
        val s = GuardSettings()
        val call = setOf(Interruption.CALL)
        assertEquals(Interruption.CALL, Guard.blocks(s, call, Starter.AUTOMATIC))
        assertEquals(Interruption.CALL, Guard.blocks(s, call, Starter.GUEST))
        assertNull(Guard.blocks(s, call, Starter.PERSON))
        assertEquals(Interruption.CALL, Guard.question(s, call))
        assertNull(Guard.blocks(s, setOf(Interruption.MEETING), Starter.AUTOMATIC))
        assertNull("a moment does not block", Guard.blocks(s.with(Interruption.FACE_DOWN, true), setOf(Interruption.FACE_DOWN), Starter.AUTOMATIC))
    }

    @Test
    fun `guard settings survive saving and damaged ones stay safe`() {
        val s = GuardSettings().with(Interruption.MEETING, true).with(Interruption.CALL, false)
        assertEquals(s, GuardSettings.decode(GuardSettings.encode(s)))
        assertTrue(GuardSettings.decode("broken").has(Interruption.CALL))
        assertTrue(GuardSettings.decode(null).has(Interruption.RINGING))
    }

    @Test
    fun `turning the phone face down counts, lying there from the start does not`() {
        fun run(vararg z: Float) = FaceDown().let { f -> z.withIndex().any { (i, v) -> f.feed(v, i * 200L) } }
        assertTrue(run(9.8f, 9.8f, -9.7f, -9.8f, -9.8f, -9.8f))
        assertFalse(run(-9.8f, -9.8f, -9.8f, -9.8f, -9.8f))
        assertFalse("just for a moment", run(9.8f, -9.8f, -9.8f, 9.8f, 9.8f))
        assertFalse("held above the face", run(9.8f, -6f, -6f, -6f, -6f, -6f))
    }

    @Test
    fun `two quick presses count once`() {
        val d = DoublePress()
        assertEquals(listOf(false, true, false, false, true), listOf(0L, 300L, 600L, 2_000L, 2_500L).map(d::press))
    }

    @Test
    fun `holidays, free time and declined invitations are not meetings`() {
        val m = BusyTime(1_000, 2_000, allDay = false, busy = true, declined = false)
        assertTrue(m.isMeeting(1_000) && !m.isMeeting(2_000) && !m.isMeeting(999))
        assertFalse(m.copy(allDay = true).isMeeting(1_500) || m.copy(busy = false).isMeeting(1_500) || m.copy(declined = true).isMeeting(1_500))
    }

    // --- Queue ---

    @Test
    fun `turns follow each other and everyone sees who is on and how long`() {
        val q = ControlQueue(60)
        assertFalse(q.tick(0))
        assertNull(q.ask("1", "Sam"))
        assertNull(q.ask("2", "Alex", "Slow waves", ProgramSpec.Custom("Slow waves", listOf(SeqStep(2, 90)))))
        assertNull(q.ask("nova", "Nova", ai = true))
        assertTrue(q.tick(0))
        assertTrue(q.mayControl("1") && !q.mayControl("2"))
        val l = q.lines(20_000, "2")
        assertEquals(listOf("Sam", "Alex", "Nova"), l.map { it.name })
        assertEquals(listOf(40, 40, 130), l.map { it.seconds })
        assertEquals(listOf("Live control", "Slow waves", "Live control"), l.map { it.what })
        assertEquals(listOf(true, false, false), l.map { it.now })
        assertEquals(listOf(false, true, false), l.map { it.mine })
        assertFalse(q.tick(59_999))
        assertTrue(q.tick(60_000))
        assertEquals("Alex", q.current?.name)
        assertEquals("a program takes as long as it is", 90, q.current?.seconds)
        assertTrue(q.finish("2", 70_000))
        assertTrue(q.current!!.ai)
        assertFalse(q.tick(129_000))
        assertTrue(q.tick(130_000))
        assertTrue(q.isEmpty)
        assertFalse("nothing more happens", q.tick(200_000))
    }

    @Test
    fun `nobody can fill the line, jump it or end someone else's turn`() {
        val q = ControlQueue(60)
        assertNull(q.ask("1", "Sam"))
        assertNotNull("already in line", q.ask("1", "Sam"))
        val p = ProgramSpec.Custom("x", listOf(SeqStep(1, 30)))
        assertNull(q.ask("1", "Sam", "x", p))
        assertNull(q.ask("1", "Sam", "x", p))
        assertNotNull(q.ask("1", "Sam", "x", p))
        assertNull(q.ask("2", "Alex"))
        q.tick(0)
        assertFalse(q.finish("2", 10))
        val alex = q.lines(0).first { it.name == "Alex" }.id
        assertFalse(q.remove(alex, "1"))
        q.first(alex)
        assertEquals("Alex", q.lines(0)[1].name)
        assertTrue(q.leave("1", 1_000))
        assertEquals("Alex", q.current?.name)
        repeat(50) { q.ask("g$it", "G") }
        assertEquals(ControlQueue.MAX_ALL, q.lines(0).size - 1)
        q.clear()
        assertTrue(q.isEmpty && !q.mayControl("2"))
    }

    // --- Wheel ---

    @Test
    fun `the wheel stops where it says and is fair`() {
        val w = Wheel(listOf(WheelSlice("a"), WheelSlice("b", weight = 3), WheelSlice("c"), WheelSlice("d", weight = 5)))
        val r = Random(7)
        var degrees = 0f
        val count = IntArray(4)
        repeat(20_000) {
            val i = w.spin(r)
            count[i]++
            val to = w.turnTo(i, degrees, r)
            assertTrue(to - degrees >= 4 * 360f)
            assertEquals(i, w.at(to))
            degrees = to % 360f
        }
        listOf(1, 3, 1, 5).forEachIndexed { i, weight -> assertTrue(abs(count[i] / 20_000.0 - weight / 10.0) < 0.02) }
        assertEquals(360f, w.slices.indices.map { w.arc(it).second }.sum(), 0.01f)
    }

    @Test
    fun `wheels for levels`() {
        assertEquals(5, Wheel.levels(5).slices.size)
        assertEquals("a wheel of one field cannot be spun", 2, Wheel.levels(1).slices.size)
    }

    @Test
    fun `an own wheel is written one field per line, with chances`() {
        assertEquals(listOf(WheelField("Waves", 3), WheelField("Me"), WheelField("Level x9"), WheelField("Box", 2)), OwnWheel.fields("Waves x3\n\n Me ,Level x9\nBox ×2"))
        assertEquals(Wheel.MAX, OwnWheel.fields((1..40).joinToString("\n")).size)
        val wheel = OwnWheel("a", "A", OwnWheel.fields("one x3\ntwo")).wheel()!!
        assertEquals(270f, wheel.arc(0).second, 0.01f)
        assertNull("one field cannot be spun", OwnWheel("a", "A", OwnWheel.fields("one")).wheel())
    }

    @Test
    fun `each field only once leaves the wheel until it is filled again`() {
        var own = OwnWheel("a", "A", OwnWheel.fields("one\ntwo\nthree"), once = true)
        own = own.drawn(1)
        assertEquals(listOf("0", "2"), own.wheel()!!.slices.map { it.value })
        // Removing a field before the one that is out keeps the right one out.
        assertEquals(setOf(0), own.with(0, null).out)
        assertEquals(emptySet<Int>(), own.with(1, null).out)
        own = own.drawn(0)
        assertNull(own.wheel())
        assertEquals(3, own.refilled().wheel()!!.slices.size)
        assertEquals("without the option nothing leaves", 3, own.copy(once = false).drawn(2).wheel()!!.slices.size)
    }

    @Test
    fun `fields can be added, changed and capped`() {
        val own = OwnWheel("a", "A", OwnWheel.fields("one\ntwo"))
        assertEquals("three", own.with(2, WheelField("three")).fields[2].label)
        assertEquals("new", own.with(0, WheelField("new")).fields[0].label)
        val messy = WheelField("  long ".repeat(20), 99, "scene:nope", ProgramSpec.Live(1, "x"), 77, 9_999, 42).tidy()
        assertEquals(WheelField.MAX_WEIGHT, messy.weight)
        assertNull(messy.target)
        assertNull(messy.program)
        assertEquals(Command.MODE_COUNT, messy.level)
        assertEquals(240, messy.minutes)
        assertNull(messy.color)
        assertTrue(messy.label.length <= WheelField.MAX_LABEL)
        assertFalse(WheelField("only words").plays)
        assertTrue(WheelField("strong", level = 3).plays)
    }

    @Test
    fun `wheels are stored and shared, never set to start by themselves`() {
        val program = ProgramSpec.Timer(3, 5, 0, "Mine")
        val own = OwnWheel("a", "Friday", listOf(WheelField("Mine", 2, program = program), WheelField("Theirs", target = "preset:xyz"), WheelField("Kim", color = 2)), once = true, playNow = true, out = setOf(0))
        assertEquals(listOf(own), OwnWheel.decode(OwnWheel.encode(listOf(own))))
        assertEquals(emptyList<OwnWheel>(), OwnWheel.decode("not json"))
        val got = ShareCodec.read(ShareCodec.toCode(ShareBundle(wheels = listOf(own))))!!.bundle.wheels.single()
        assertEquals(program, got.fields[0].program)
        assertNull("the other phone does not have that program", got.fields[1].target)
        assertEquals(2, got.fields[2].color)
        assertFalse(got.playNow)
        assertEquals(emptySet<Int>(), got.out)
    }

    // --- Autopilot ---

    private fun run(style: PlayStyle, seed: Int, max: Int, seconds: Int = 1_200, react: (Autopilot, Autopilot.Beat, Int) -> Unit = { _, _, _ -> }): List<Autopilot.Beat> {
        val a = Autopilot(style, max, seconds, random = Random(seed))
        val beats = mutableListOf<Autopilot.Beat>()
        var t = 0
        while (!a.over) {
            val b = a.next()
            beats += b
            t += b.seconds
            react(a, b, t)
        }
        return beats
    }

    @Test
    fun `every style stays within the limit, never jumps up and always changes`() {
        for (style in PlayStyle.entries) for (seed in 1..15) for (max in listOf(1, 4, 9)) {
            val beats = run(style, seed, max)
            assertTrue(beats.all { it.level in 0..max && it.seconds in 1..60 })
            beats.zipWithNext { a, b -> assertTrue("$style ${a.level}->${b.level}", b.level - a.level <= 2) }
            if (max > 1) assertTrue("$style", beats.map { it.level }.toSet().size > 1)
            assertTrue(beats.sumOf { it.seconds } >= 1_200)
        }
    }

    @Test
    fun `too much brings it down at once and it stays calm for a minute`() {
        for (style in PlayStyle.entries) for (seed in 1..20) {
            val a = Autopilot(style, 9, 1_200, random = Random(seed))
            repeat(4) { a.react(Reaction.MORE) }
            repeat(30) { a.next() }
            val before = a.ceiling
            a.react(Reaction.TOO_MUCH)
            assertEquals((before - 2).coerceAtLeast(1), a.ceiling)
            a.react(Reaction.MORE)
            assertEquals("not up again right away", (before - 2).coerceAtLeast(1), a.ceiling)
            var t = 0
            while (t < 50) a.next().also { t += it.seconds; assertTrue(it.level <= before - 2 || it.level <= 1) }
        }
    }

    @Test
    fun `build gets stronger, tease drops, lazy stays low`() {
        fun half(b: List<Autopilot.Beat>, second: Boolean): Double {
            val part = if (second) b.drop(b.size / 2) else b.take(b.size / 2)
            return part.sumOf { it.level * it.seconds } / part.sumOf { it.seconds }.toDouble()
        }
        val build = (1..20).map { run(PlayStyle.BUILD, it, 9) }
        assertTrue(build.count { half(it, true) > half(it, false) } >= 19)
        val tease = (1..20).map { run(PlayStyle.TEASE, it, 9) }
        assertTrue(tease.all { b -> b.zipWithNext().count { (x, y) -> y.level == 0 && x.level > 0 } >= 5 })
        assertTrue((1..20).map { run(PlayStyle.LAZY, it, 9) }.average { half(it, true) } < build.average { half(it, true) } - 1)
    }

    private fun <T> List<T>.average(of: (T) -> Double) = map(of).average()

    @Test
    fun `it learns what is liked`() {
        fun share(taste: Taste): Double {
            var waves = 0
            var all = 0
            for (seed in 1..20) {
                val a = Autopilot(PlayStyle.LEARN, 6, 1_200, taste, Random(seed))
                while (!a.over) a.next().let { all += it.seconds; if (it.phrase == Phrase.WAVE) waves += it.seconds }
            }
            return waves / all.toDouble()
        }
        var taste = Taste()
        val a = Autopilot(PlayStyle.LEARN, 6, 3_600, taste, Random(3))
        var t = 0
        while (!a.over) {
            val b = a.next()
            t += b.seconds
            if (t > 30) {
                t = 0
                a.react(if (b.phrase == Phrase.WAVE) Reaction.GOOD else Reaction.BORED)
            }
        }
        taste = a.taste
        assertEquals(Phrase.WAVE, taste.favourite)
        assertTrue(taste.scores.values.all { abs(it) <= Taste.LIMIT })
        assertTrue(share(taste) > share(Taste()) * 1.4)
    }

    @Test
    fun `a style can be written down as a program`() {
        for (style in PlayStyle.entries) {
            val p = Autopilot.program(style, 600, 5, random = Random(1))
            assertNull(style.name, p.validate())
            assertTrue(p.steps.size > 3 && p.steps.all { it.mode <= 5 })
            assertTrue(p.steps.sumOf { it.seconds } <= 600)
        }
    }

    // --- Skills and rules ---

    @Test
    fun `skill files are read in the usual format`() {
        val s = SkillFile.parse("---\nname: slow-evenings\ndescription: >\n  Use when it is late\n  or quiet.\nlicense: x\n---\n# Slow evenings\n\nSpeak softly.\n", "a")!!
        assertEquals("Slow evenings", s.name)
        assertEquals("Use when it is late or quiet.", s.description)
        assertTrue(s.instructions.endsWith("Speak softly."))
        assertEquals(s, SkillFile.parse(SkillFile.write(s), "a"))
        assertEquals("Only a title", SkillFile.parse("# Only a title\nDo this", "b")?.name)
        assertNull(SkillFile.parse("no name at all", "c"))
        assertNull(SkillFile.parse("", "c"))
        assertNull(SkillFile.parse("---\nname: empty\n---\n", "c"))
        assertEquals(Skill.MAX_TEXT, SkillFile.parse("# Long\n" + "x".repeat(9_000), "d")!!.instructions.length)
        for (b in Skill.BUILT_IN) assertNull(b.problem())
    }

    @Test
    fun `the fitting skill is picked, and only when it is on`() {
        fun pick(said: String, skills: List<Skill> = Skill.BUILT_IN) = SkillPicker.pick(skills, said).map { it.id }
        assertEquals("winding-down", pick("I'm so stressed, help me relax before sleep").first())
        assertEquals("trainer", pick("let's work on my training goals").first())
        assertEquals("story", pick("tell me a story").first())
        assertEquals("dares", pick("I'm bored").first())
        assertTrue(pick("play mode 3 for ten minutes").isEmpty())
        assertTrue(pick("tell me a story", Skill.BUILT_IN.map { it.copy(on = false) }).isEmpty())
        val always = Skill("x", "Mine", "", "Say please", always = true)
        assertEquals(listOf("x", "story"), pick("a story", Skill.BUILT_IN + always))
        assertTrue(SkillPicker.prompt(listOf(always.copy(instructions = "y".repeat(4_000))), short = true)!!.length < 750)
    }

    @Test
    fun `rules count where they belong and the strictest limit wins`() {
        val rules = listOf(
            Rule("1", "Never above 6"),
            Rule("2", "max 4 please", RuleScope.CHAT, "c1"),
            Rule("3", "no pulses, always ask me first", RuleScope.PERSONA, "nova"),
            Rule("4", "never longer than 20 minutes"),
            Rule("5", "never above 1", on = false),
        )
        fun limits(chat: String?, persona: String?) = RuleBook.limits(RuleBook.applying(rules, chat, persona))
        assertEquals(6, limits(null, null).maxLevel)
        assertEquals(20, limits(null, null).maxMinutes)
        assertFalse(limits(null, null).ask)
        assertEquals(4, limits("c1", null).maxLevel)
        assertEquals(6, limits("c2", "nova").maxLevel)
        assertTrue(limits("c2", "nova").ask && GuidePattern.PULSES in limits("c2", "nova").avoid)
        assertNull("a wish for a length is not a limit", RuleBook.limits(listOf(Rule("6", "I like 20 minutes"))).maxMinutes)
        assertFalse(RuleBook.limits(emptyList()).any)
        assertTrue(RuleBook.prompt(rules, true)!!.contains("Never above 6"))
        assertTrue(RuleBook.prompt(List(40) { Rule("$it", "z".repeat(300)) }, true)!!.length < 500)
    }
}

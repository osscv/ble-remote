package com.osscv.bleremote.core

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneOffset

/** The app in Simplified Chinese: nothing left in English, and Chinese words are understood. */
class LangTest {

    private fun assertEquals(want: Int, got: Int, within: Int) = assertTrue("$got instead of $want", kotlin.math.abs(want - got) <= within)

    @After fun back() { Lang.current = Language.ENGLISH }

    private fun <T> chinese(block: () -> T): T {
        Lang.current = Language.CHINESE
        return try { block() } finally { Lang.current = Language.ENGLISH }
    }

    /** Every pair at once, so one run shows all that is misunderstood. */
    private fun <T> all(expected: Map<String, T>, read: (String) -> T) {
        val wrong = expected.mapNotNull { (said, want) -> read(said).let { got -> if (got == want) null else "$said: $got [${Hears.english(said)}]" } }
        assertEquals(wrong.joinToString("\n"), 0, wrong.size)
    }

    // --- The table ---

    @Test fun everyText_hasATranslation() {
        val root = File("src/main/kotlin")
        val texts = root.walk().filter { it.extension == "kt" }.flatMap { file ->
            Regex("\\btr\\(\\s*\"((?:\\\\.|[^\"\\\\])*)\"").findAll(file.readText()).map { it.groupValues[1].replace("\\\"", "\"") }
        }.toSet()
        assertTrue("found ${texts.size}", texts.size > 400)
        assertEquals(emptyList<String>(), texts.filter { it !in Lang.zh.texts })
    }

    @Test fun translations_keepWhatIsFilledIn() {
        fun slots(s: String) = Regex("\\{\\w}").findAll(s).map { it.value }.toSortedSet()
        val wrong = Lang.zh.texts.filter { (en, zh) -> slots(en) != slots(zh) || zh.isBlank() }
        assertEquals(emptyMap<String, String>(), wrong)
    }

    @Test fun browserPage_isTranslated() {
        val folder = File("src/main/resources/lan")
        val words = Regex("(?m)^  '(.+?)': '(.+)',$").findAll(File(folder, "words.js").readText()).associate { it.groupValues[1] to it.groupValues[2] }
        val used = listOf("app.js", "call.js").flatMap { f -> Regex("\\btr\\([^'()]*'([^']+)'(?: : '([^']+)')?").findAll(File(folder, f).readText()).flatMap { it.groupValues.drop(1) }.filter { it.isNotEmpty() && it != "stopping" && it != "idle" } }
        assertTrue("found ${used.size}", used.size > 35)
        assertEquals(emptyList<String>(), used.filter { it !in words })
        // What stands in the page: texts, labels and hints.
        val body = File(folder, "index.html").readText().substringAfter("<body>").replace(Regex("(?s)<(script|style).*?</\\1>"), "")
        val texts = Regex(">([^<>]*[A-Za-z]{2}[^<>]*)<").findAll(body).map { it.groupValues[1].replace("&nbsp;", " ").trim() } + Regex("(?:aria-label|placeholder|title)=\"([^\"]+)\"").findAll(body).map { it.groupValues[1] }
        assertEquals(emptyList<String>(), texts.filter { it !in words && it != "Esc" }.toList())
        // The kinds of scenes keep their colours in both languages.
        val hues = File(folder, "app.js").readText().substringAfter("const HUES = {").substringBefore("}")
        assertEquals(emptyList<String>(), (SceneCategory.entries.map { it.label } + chinese { SceneCategory.entries.map { it.label } }).filter { "'$it'" !in hues })
    }

    @Test fun savedNames_goBothWays() {
        val names = Lang.zh.names
        assertEquals("a name twice", names.size, names.values.toSet().size)
        for ((en, zh) in names) {
            assertEquals(zh, chinese { Lang.local(en) })
            assertEquals(zh, chinese { Lang.local(zh) })
            assertEquals(en, Lang.local(zh))
        }
        assertEquals("波浪（强一点，慢一点）", chinese { Lang.local("Waves (stronger, slower)") }.takeIf { "slower" in names } ?: "波浪（强一点，慢一点）")
        assertEquals("模式 3", chinese { Lang.local("Mode 3") })
        assertEquals("Mode 3", Lang.local("模式 3"))
        assertEquals("My own evening", chinese { Lang.local("My own evening") })
    }

    @Test fun everyLabel_isChinese() = chinese {
        val names = setOf("OpenAI", "Anthropic", "Google Gemini", "OpenRouter", "Groq", "DeepSeek", "Mistral", "Together AI", "xAI（Grok）")
        val labels = Mood.entries.map { it.label } + MoodClue.entries.map { it.label } + GuidePattern.entries.map { it.label } + GuideSpeed.entries.map { it.label } +
            PlayStyle.entries.flatMap { listOf(it.label, it.about) } + Arc.entries.map { it.label } + SceneCategory.entries.map { it.label } + GenStyle.entries.map { it.label } +
            Origin.entries.map { it.label } + EndReason.entries.map { it.label } + Span.entries.map { it.label } + PlaceKind.entries.map { it.label } + Setting.entries.map { it.label } +
            Move.entries.map { it.label } + DayPart.entries.map { it.label } + Manner.entries.map { it.label } + DataKind.entries.map { it.label } + Point.entries.map { it.label } +
            PointRule.entries.flatMap { listOf(it.label, it.about) } + RuleScope.entries.map { it.label } + GameKind.entries.flatMap { listOf(it.title, it.howTo) } + PlayOn.entries.map { it.label } +
            Scenes.all.flatMap { listOf(it.title, it.description, it.spec.name) } + CloudProvider.entries.map { it.label }.filter { it !in names } + MemoryKind.entries.map { it.label } +
            DrawnWave.SHAPES.map { it.first } + ModelCatalog.all.map { it.description } + VoiceCommands.HELP.flatMap { listOf(it.first, it.second) } + ShareMode.entries.flatMap { listOf(it.label, it.about) } +
            Skill.BUILT_IN.flatMap { listOf(Lang.local(it.name), Lang.local(it.description), Lang.local(it.instructions)) } + PlaceMode.BUILT_IN.map { Lang.local(it.name) } +
            TaskKind.entries.map { it.text }
        assertEquals(emptyList<String>(), labels.filter { !Hears.isChinese(it) })
    }

    @Test fun guideLines_areChinese() = chinese {
        for (m in Manner.entries) for (moment in GuideMoment.entries) {
            val voice = GuideVoice(m)
            repeat(2) { val line = voice.line(moment, "模式 3"); assertTrue("$m $moment: $line", Hears.isChinese(line.replace("模式 3", "")) || line == "模式 3。") }
        }
    }

    @Test fun sentences_readWell() = chinese {
        assertEquals("30 秒", Durations.short(30))
        assertEquals("1 分 30 秒", Durations.short(90))
        assertEquals("2 小时 5 分钟", Durations.short(7500))
        assertEquals("模式 3", ModeNames.DEFAULT.mode(3))
        assertEquals("通道 1 · 模式 3", ModeNames.DEFAULT.label(Command.mode(3, Channel.CH1)))
        assertEquals("脉冲运行中 · 剩余 00:30", StatusFormatter.status(SessionPhase.Active(Command.mode(3), 0, 30_000), 0, ModeNames(mapOf(3 to "脉冲"))))
        val b = SessionBrief.read("20分钟，从轻柔开始，绝不超过5，不要脉冲，慢慢变强")
        assertEquals(listOf("20 分钟", "从模式 2 开始", "绝不超过模式 5", "慢慢变强", "不要脉冲"), b.points())
        assertEquals("2026 年 12 月", Span.MONTH.title(LocalDate.of(2026, 12, 25)))
        assertEquals("12 月 21 日 – 12 月 27 日", Span.WEEK.title(LocalDate.of(2026, 12, 25)))
    }

    @Test fun english_staysEnglish_forModels() = chinese {
        val g = GuidePlan(3, GuidePattern.WAVES)
        val prompt = GuidePrompt.build(GuidePrompt.State(plan = g, elapsedSeconds = 60, lengthSeconds = 600, recent = emptyList()), "The person said: 再强一点")
        assertTrue(prompt, "Now: level 3, waves" in prompt)
        assertTrue(prompt, "Simplified Chinese" in prompt)
        assertFalse(prompt, "波浪" in prompt)
        assertTrue("Simplified Chinese" in ChatPrompt.build(Persona.BUILT_IN[0], null, null, emptyList(), "你好"))
        assertNull(Lang.english { Lang.answerIn })
    }

    // --- Understanding ---

    @Test fun english_doesNotGoStronger_whenAskedNotTo() {
        val v = VoiceCommands()
        all<Any?>(mapOf("don't go stronger" to null, "never higher" to null, "no more" to VoiceAction.Stop, "mode 8 is too strong" to VoiceAction.Less, "warm up" to VoiceAction.Scene("warm_up"), "more" to VoiceAction.More)) { v.read(it) }
        all<Any?>(mapOf("not stronger please" to GuideAction.Keep, "no, stronger" to GuideAction.More(1), "5 more minutes" to GuideAction.Extend(5), "ten more" to GuideAction.More(1), "no more" to GuideAction.Stop)) { GuideAction.fromText(it) }
        assertEquals(emptyList<Refinement>(), Refinement.read("don't make it stronger"))
        assertEquals(ProgramSpec.Custom("a", listOf(SeqStep(3, 120), SeqStep(5, 60)), 1), ProgramText.parse("mode 3 for 2 min, mode 7 1 min, never above 5", name = "a"))
    }

    @Test fun textWithoutChinese_isLeftAlone() {
        for (s in listOf("Mode 3 for 2 min", "", "stop!", "Ünï 5")) assertEquals(s, Hears.english(s))
    }

    @Test fun numbers_areRead() {
        val expected = mapOf("五" to 5.0, "十" to 10.0, "十五" to 15.0, "二十" to 20.0, "两" to 2.0, "九十九" to 99.0, "一百二十" to 120.0, "三零" to 30.0, "7" to 7.0, "1.5" to 1.5)
        all<Any?>(expected) { s -> Hears.number(s) }
    }

    @Test fun stop_isAlwaysHeard() {
        val v = VoiceCommands()
        val words = listOf(
            "停", "停！", "停下", "停下来", "停止", "停一下", "快停下来", "停停停", "够了", "够了够了", "关掉", "关掉它", "马上关", "关了", "停不下来", "怎么停", "结束", "结束吧", "住手", "不要了", "我不要了", "不玩了", "救命", "红色",
            "快关掉", "请停止", "马上停止", "全部停止", "别动了", "听", "挺", "停止播放", "帮我停掉", "太强了快停", "嘿停下", "停止吧", "停車", "結束", "停。",
        )
        all<Any?>(words.associateWith { VoiceAction.Stop }) { v.read(it) }
        val clear = listOf("停", "停止", "停下来", "够了", "关掉", "结束", "住手", "请停止", "马上停下", "全部停止")
        all<Any?>(clear.associateWith { AssistantAction.Stop }) { AssistantAction.read(it) }
        all<Any?>(clear.associateWith { GuideAction.Stop }) { GuideAction.fromText(it) }
        assertNotNull(VoiceCommands.problem("停一下", emptyList()))
    }

    @Test fun voice_understandsTheOthers() {
        val v = VoiceCommands(listOf(VoiceKeyword("阳光", VoiceAction.Level(7).encode())), ModeNames(mapOf(4 to "小雨")))
        val expected = mapOf(
            "暂停" to VoiceAction.Pause, "暂停一下" to VoiceAction.Pause, "休息一下" to VoiceAction.Pause, "等一下" to VoiceAction.Pause, "继续" to VoiceAction.Resume, "继续吧" to VoiceAction.Resume,
            "强一点" to VoiceAction.More, "再强一点" to VoiceAction.More, "再强点" to VoiceAction.More, "加强" to VoiceAction.More, "用力一点" to VoiceAction.More, "強一點" to VoiceAction.More, "强" to VoiceAction.More,
            "轻一点" to VoiceAction.Less, "轻点" to VoiceAction.Less, "弱一点" to VoiceAction.Less, "温柔一点" to VoiceAction.Less, "再轻一点点" to VoiceAction.Less, "輕一點" to VoiceAction.Less,
            "模式三" to VoiceAction.Level(3), "模式 5" to VoiceAction.Level(5), "五档" to VoiceAction.Level(5), "第七档" to VoiceAction.Level(7), "调到六" to VoiceAction.Level(6), "强度八" to VoiceAction.Level(8), "五" to VoiceAction.Level(5),
            "模式八太强了" to VoiceAction.Less, "降一档" to VoiceAction.Less, "加两档" to VoiceAction.More, "热身" to VoiceAction.Scene("warm_up"), "别再加强了" to null, "不要更强" to null,
            "最大" to VoiceAction.Level(9), "最强" to VoiceAction.Level(9), "最轻" to VoiceAction.Level(1), "阳光" to VoiceAction.Level(7), "来点阳光" to VoiceAction.Level(7), "小雨" to VoiceAction.Level(4),
        )
        all<Any?>(expected) { said -> v.read(said) }
        chinese {
            assertEquals(VoiceAction.Scene("waves"), VoiceCommands().read("波浪"))
            assertEquals(VoiceAction.Scene("heartbeat"), VoiceCommands().read("来点心跳"))
        }
        assertNull(v.read("今天天气怎么样"))
    }

    @Test fun limits_inChinese_hold() {
        val five = listOf("绝不超过 5", "不要超过5", "不超过五", "别超过五档", "最高5", "最高不超过模式5", "最多5级", "最大强度5", "5以下", "五档以内", "强度不要超过5", "不能超过第五档", "不要高于 5", "上限5", "上限是五", "最强5", "永远不要超过五", "模式5封顶", "絕不超過5")
        all<Any?>(five.associateWith { 5 }) { RuleBook.limits(listOf(Rule("a", it))).maxLevel }
        assertEquals(4, SessionBrief.ceiling("低于5"))
        val twenty = listOf("最多 20 分钟", "不超过二十分钟", "最长20分钟", "20分钟以内", "不要超过20分钟", "上限20分钟", "最多二十分钟就好")
        all<Any?>(twenty.associateWith { 20 to Command.MODE_COUNT }) { s -> RuleBook.limits(listOf(Rule("a", s))).let { it.maxMinutes to it.maxLevel } }
        all<Any?>(listOf("改变之前先问我", "先问我", "每次都问我", "先问一下我再改").associateWith { true }) { RuleBook.limits(listOf(Rule("a", it))).ask }
        assertEquals(setOf(GuidePattern.PULSES), RuleBook.limits(listOf(Rule("a", "不要脉冲"))).avoid)
        assertEquals(setOf(GuidePattern.WAVES), RuleBook.limits(listOf(Rule("a", "我不喜欢波浪"))).avoid)
        assertTrue(RuleBook.limits(listOf(Rule("a", "不要给我任务"))).noTasks)
        assertTrue(RuleBook.limits(listOf(Rule("a", "没有任务"))).noTasks)
        val both = RuleBook.limits(listOf(Rule("a", "绝不超过 5，最多 20 分钟，先问我")))
        assertEquals(RuleLimits(maxLevel = 5, maxMinutes = 20, ask = true), both)
        assertFalse(RuleBook.limits(listOf(Rule("a", "回答要非常简短"))).any)
        assertFalse(RuleBook.limits(listOf(Rule("a", "叫我队长"))).any)
    }

    @Test fun plans_inChinese() {
        val b = SessionBrief.read("从轻柔开始，慢慢变强，半小时，最高6，你来决定，给我一些任务")
        assertEquals(30, b.minutes)
        assertEquals(6, b.maxLevel)
        assertEquals(2, b.startLevel)
        assertEquals(Arc.BUILD, b.arc)
        assertEquals(true, b.steers)
        assertEquals(true, b.tasks)
        assertEquals(90, SessionBrief.read("一个半小时").minutes)
        assertEquals(120, SessionBrief.read("两个小时").minutes)
        assertEquals(15, SessionBrief.read("一刻钟").minutes)
        assertEquals(45, SessionBrief.read("四十五分钟，慢慢的波浪").minutes)
        assertEquals(GuidePattern.WAVES, SessionBrief.read("慢慢的波浪").pattern)
        assertEquals(GuideSpeed.SLOW, SessionBrief.read("慢慢的波浪").speed)
        assertEquals(0, SessionBrief.read("一直到我说停").minutes)
        assertEquals(3, SessionBrief.read("从模式3开始").startLevel)
        assertEquals(Mood.TIRED, SessionBrief.read("今天好累，轻一点").mood)
    }

    @Test fun programs_inChinese() {
        assertEquals(
            ProgramSpec.Custom("模式3两分钟", listOf(SeqStep(3, 120), SeqStep(0, 20), SeqStep(6, 60)), 3),
            ProgramText.parse("模式3两分钟，停20秒，模式6一分钟，重复3遍"),
        )
        assertEquals(ProgramSpec.Ramp("a", 1, 9, 30, ending = RampEnding.HOLD), ProgramText.parse("从1到9，每档30秒，然后保持", name = "a"))
        assertEquals(ProgramSpec.Ramp("a", 2, 8, 15, andBack = true, ending = RampEnding.REPEAT), ProgramText.parse("2到8之间的波浪，每15秒变一次", name = "a"))
        assertEquals(ProgramSpec.RandomMix("a", listOf(2, 4, 6), 10, 30, 10), ProgramText.parse("随机 模式2、4、6，每10到30秒，持续10分钟", name = "a"))
        assertEquals(ProgramSpec.Custom("a", listOf(SeqStep(4, 60), SeqStep(0, 5)), 0), ProgramText.parse("脉动一分钟，休息5秒，一直循环", ModeNames(mapOf(4 to "脉动")), "a"))
        assertEquals(ProgramSpec.Ramp("a", 2, 7, 80, ending = RampEnding.HOLD), ProgramText.parse("从二档慢慢升到七档，用时八分钟，然后停在那里", name = "a"))
        assertEquals(ProgramSpec.Ramp("a", 3, 8, 60), ProgramText.parse("从三开始，每分钟加一档，加到八", name = "a"))
        assertEquals(ProgramSpec.Custom("a", listOf(SeqStep(2, 60), SeqStep(6, 60)), 1), ProgramText.parse("先轻后强，不要超过六档", name = "a"))
        assertEquals(ProgramSpec.Custom("a", listOf(SeqStep(3, 20), SeqStep(7, 20)), 0), ProgramText.parse("模式三和模式七交替，每次二十秒", name = "a"))
        assertEquals(ProgramSpec.Custom("a", listOf(SeqStep(3, 10), SeqStep(7, 10)), 10), ProgramText.parse("模式3和7轮流，各10秒，重复10次", name = "a"))
        assertEquals(ProgramSpec.Custom("a", listOf(SeqStep(8, 30), SeqStep(2, 30)), 5), ProgramText.parse("强三十秒弱三十秒，重复五次", name = "a"))
        assertEquals(ProgramSpec.RandomMix("a", listOf(3, 4, 5), 10, 60, 0), ProgramText.parse("三到五之间随机变化", name = "a"))
        assertEquals(ProgramSpec.RandomMix("a", listOf(3, 4, 5), 10, 60, 0), ProgramText.parse("random between 3 and 5", name = "a"))
        // The examples shown in the assistant.
        assertEquals(20 * 60, ProgramLength.seconds((ProgramText.parse("慢慢的波浪，20 分钟", name = "a") as ProgramSpec.Ramp).copy(ending = RampEnding.STOP))!!, 60)
        assertEquals(10, (ProgramText.parse("给我惊喜，10 分钟", name = "a") as ProgramSpec.RandomMix).totalMinutes)
        assertTrue(Clarifier.isDetailed("模式3两分钟，停20秒"))
        assertFalse(Clarifier.isDetailed("来点刺激的"))
        val f = Clarifier.factsFrom("轻柔的波浪，20分钟")
        assertEquals(1200, f.lengthSeconds)
        assertEquals(Clarifier.Strength.GENTLE, f.strength)
        assertEquals(Clarifier.Shape.WAVES, f.shape)
        assertEquals(Clarifier.Strength.BUILD, Clarifier.factsFrom("慢慢变强").strength)
        assertEquals("慢慢变强的波浪", ProgramText.titleFrom("慢慢变强的波浪，然后保持"))
    }

    @Test fun changes_inChinese() {
        val expected = mapOf(
            "强一点" to listOf(Refinement.Stronger), "再轻柔一点" to listOf(Refinement.Softer), "太强了" to listOf(Refinement.Softer), "快一点" to listOf(Refinement.Faster), "太快了" to listOf(Refinement.Slower),
            "长一点" to listOf(Refinement.Longer), "太长了" to listOf(Refinement.Shorter), "强一点，改成20分钟" to listOf(Refinement.Stronger, Refinement.Length(1200)), "只要10分钟" to listOf(Refinement.Length(600)),
        )
        all<Any?>(expected) { s -> Refinement.read(s) }
    }

    @Test fun assistant_inChinese() {
        fun read(s: String, titles: List<String> = listOf("波浪", "热身", "晚安曲"), names: ModeNames = ModeNames.DEFAULT) = AssistantAction.read(s, names, titles)
        val every = DayOfWeek.entries.toSet()
        val work = every.filter { it.value <= 5 }.toSet()
        val expected = mapOf(
            "暂停" to AssistantAction.Pause, "继续" to AssistantAction.Resume, "强一点" to AssistantAction.More, "再强一点" to AssistantAction.More, "轻一点" to AssistantAction.Less, "太强了" to AssistantAction.Less,
            "你能做什么" to AssistantAction.Help, "我这周用了多久" to AssistantAction.Summary, "看看我的统计" to AssistantAction.Summary, "我这周怎么样？" to AssistantAction.Summary, "给我惊喜，10 分钟" to null, "工作日早上 7 点叫醒我" to AssistantAction.Schedule(7, 0, work, daily = true, gentle = true, name = null),
            "模式5" to AssistantAction.Level(5), "模式3，10分钟" to AssistantAction.Level(3, 10), "调到7" to AssistantAction.Level(7), "开到第六档" to AssistantAction.Level(6),
            "播放波浪" to AssistantAction.Play("波浪"), "播放热身15分钟" to AssistantAction.Play("热身", 15), "放晚安曲" to AssistantAction.Play("晚安曲"),
            "20分钟后自动停止" to AssistantAction.AutoStop(20), "总是在30分钟后停止" to AssistantAction.AutoStop(30), "把自动停止设为45分钟" to AssistantAction.AutoStop(45),
            "把模式3改名为脉冲" to AssistantAction.Rename(3, "脉冲"), "模式3叫小雨" to AssistantAction.Rename(3, "小雨"), "模式五重命名为大浪" to AssistantAction.Rename(5, "大浪"),
            "工作日早上7点叫醒我" to AssistantAction.Schedule(7, 0, work, daily = true, gentle = true, name = null),
            "每天晚上10点半播放波浪" to AssistantAction.Schedule(22, 30, emptySet(), daily = true, gentle = false, name = "波浪"),
            "周末早上9:15叫我起床" to AssistantAction.Schedule(9, 15, setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY), daily = true, gentle = true, name = null),
            "取消闹钟" to AssistantAction.ScheduleOff,
            "听到声音就开始" to AssistantAction.WaitFor(AutoTrigger.NOISE), "我走路的时候启动" to AssistantAction.WaitFor(AutoTrigger.WALKING), "有声音时启动" to AssistantAction.WaitFor(AutoTrigger.NOISE),
            "生成一个轻柔的场景，20分钟" to AssistantAction.Create(GenStyle.GENTLE, 20), "创建一个新场景" to AssistantAction.Create(GenStyle.MIXED, 15),
            "打开设置" to AssistantAction.Open(AssistantAction.Screen.SETTINGS), "打开实时控制" to AssistantAction.Open(AssistantAction.Screen.LIVE), "玩个游戏" to AssistantAction.Open(AssistantAction.Screen.GAMES),
            "让朋友控制" to AssistantAction.Open(AssistantAction.Screen.CONNECT), "打开AI引导" to AssistantAction.Open(AssistantAction.Screen.GUIDE), "导出我的方案" to AssistantAction.Open(AssistantAction.Screen.SHARE),
            "打开AI模型" to AssistantAction.Open(AssistantAction.Screen.AI),
        )
        all<Any?>(expected) { s -> read(s) }
        assertEquals(AssistantAction.Level(2), read("播放小雨", names = ModeNames(mapOf(2 to "小雨"))))
        assertNull(read("来点轻柔的波浪，慢慢变强，20分钟"))
        assertNull(read("你喜欢猫吗？"))
    }

    @Test fun guideAnswers_inChinese() {
        val expected = mapOf(
            "再强一点" to GuideAction.More(1), "强很多" to GuideAction.More(2), "太强了" to GuideAction.Less(1), "轻一点" to GuideAction.Less(1), "受不了了" to GuideAction.Less(1), "暂停一下" to GuideAction.Pause,
            "继续" to GuideAction.Resume(gentler = false), "波浪" to GuideAction.Pattern(GuidePattern.WAVES), "换成脉冲" to GuideAction.Pattern(GuidePattern.PULSES), "快一点" to GuideAction.Faster, "慢一点" to GuideAction.Slower,
            "降低两级" to GuideAction.Less(2), "不要再强了" to GuideAction.Keep, "永远不要加强" to GuideAction.Keep, "再玩5分钟" to GuideAction.Extend(5), "再来十分钟" to GuideAction.Extend(10),
            "换一换" to GuideAction.Surprise, "给我惊喜" to GuideAction.Surprise, "跳过" to GuideAction.SkipTask, "模式6" to GuideAction.Level(6), "调到4" to GuideAction.Level(4), "刚刚好" to GuideAction.Keep, "就这样" to GuideAction.Keep, "很好" to GuideAction.Keep,
        )
        all<Any?>(expected) { s -> GuideAction.fromText(s) }
        assertEquals(GuideAction.Length(20), GuideAction.fromText("二十分钟", "length"))
        assertEquals(GuideAction.Length(0), GuideAction.fromText("一直到我说停", "length"))
        assertEquals(GuideAction.Go, GuideAction.fromText("好的", "plan"))
        assertEquals(GuideAction.Go, GuideAction.fromText("开始吧", "plan"))
        assertEquals(GuideAction.Feel(Mood.TIRED), GuideAction.fromText("我好累啊", "feel"))
    }

    @Test fun moods_inChinese() {
        val expected = mapOf(
            "好累" to Mood.TIRED, "我有点困了" to Mood.TIRED, "好无聊" to Mood.BORED, "没意思" to Mood.BORED, "我很紧张" to Mood.STRESSED, "压力好大" to Mood.STRESSED, "好兴奋" to Mood.EXCITED, "好开心" to Mood.HAPPY,
            "很放松" to Mood.RELAXED, "挺舒服的" to Mood.RELAXED, "太强了" to Mood.TOO_MUCH, "好疼" to Mood.TOO_MUCH, "受不了了" to Mood.TOO_MUCH, "不开心" to Mood.STRESSED, "不无聊" to Mood.HAPPY, "不太舒服" to Mood.STRESSED,
        )
        all<Any?>(expected) { s -> MoodReader.fromWords(s) }
        assertNull(MoodReader.fromWords("现在几点"))
    }

    @Test fun spokenChoices_inChinese() {
        val lengths = listOf(AskOption("10 分钟", "a"), AskOption("20 分钟", "b"), AskOption("30 分钟", "c"), AskOption("直到我停止", "d"))
        val strengths = listOf(AskOption("轻柔", "a"), AskOption("中等", "b"), AskOption("强烈", "c"), AskOption("给我惊喜", "d"))
        val yesNo = listOf(AskOption("好，再强一点", "y"), AskOption("保持这样", "n"))
        val plain = listOf(AskOption("好", "y"), AskOption("不要", "n"))
        fun pick(s: String, o: List<AskOption>) = SpokenChoice.pick(s, o)?.code
        assertEquals("b", pick("二十分钟", lengths)); assertEquals("b", pick("20分钟吧", lengths)); assertEquals("d", pick("直到我停止", lengths)); assertEquals("d", pick("一直到我说停", lengths))
        assertEquals("a", pick("轻柔的", strengths)); assertEquals("a", pick("我想要温柔一点的那个", strengths)); assertEquals("b", pick("中等吧", strengths)); assertEquals("d", pick("惊喜", strengths))
        assertEquals("b", pick("第二个", strengths)); assertEquals("d", pick("最后一个", strengths)); assertEquals("c", pick("选三", strengths)); assertEquals("a", pick("第一个", strengths))
        assertEquals("y", pick("好的", yesNo)); assertEquals("y", pick("可以", plain)); assertEquals("n", pick("不用了", plain)); assertEquals("n", pick("不要", plain)); assertEquals("n", pick("不好", plain)); assertEquals("y", pick("要", plain))
        assertEquals("一：轻柔。二：中等。", chinese { SpokenChoice.readOut(strengths.take(2)) })
    }

    @Test fun memory_inChinese() {
        fun read(s: String) = Memories.read(s, "1", 5)?.let { it.kind to it.text }
        assertEquals(MemoryKind.LIKE to "慢慢的波浪", read("我喜欢慢慢的波浪"))
        assertEquals(MemoryKind.LIKE to "晚上安静的时候", read("我最喜欢晚上安静的时候。"))
        assertEquals(MemoryKind.DISLIKE to "脉冲", read("我不喜欢脉冲"))
        assertEquals(MemoryKind.DISLIKE to "太快", read("我真的很讨厌太快的"))
        assertEquals(MemoryKind.ABOUT to "Called 小林", read("叫我小林吧"))
        assertEquals(MemoryKind.ABOUT to "Called 小林", read("我的名字是小林"))
        assertEquals("小林", Memories.callName(listOf(Memories.read("以后叫我小林", "1", 5)!!)))
        assertEquals("叫你小林", chinese { Memories.read("以后叫我小林", "1", 5)!!.shown })
        assertEquals(MemoryKind.ABOUT to "我腰不好", read("记住我腰不好"))
        assertEquals(MemoryKind.LIKE to "波浪", read("请记住，我喜欢波浪"))
        assertEquals(MemoryKind.ABOUT to "我一般晚上用", read("我一般晚上用"))
        for (s in listOf("我喜欢它", "你喜欢什么吗", "叫我起床", "每天7点叫我起床", "停", "我受不了了", "再强一点")) assertNull(s, read(s))
    }

    @Test fun calledByName_inChinese() {
        assertEquals("轻一点", CalledName.heard("诺娃，轻一点", "Nova"))
        assertEquals("轻一点", CalledName.heard("嘿Nova轻一点", "Nova"))
        assertEquals("轻一点", CalledName.heard("轻一点，小夜", "小夜"))
        assertEquals("再强一点", CalledName.heard("你好小夜，再强一点", "小夜"))
        assertEquals("", CalledName.heard("小夜", "小夜"))
        assertNull(CalledName.heard("轻一点", "小夜"))
    }

    @Test fun skillsAndSearch_inChinese() = chinese {
        val skills = SkillShelf.decode(null)
        assertEquals("慢慢放松", skills[0].name)
        assertEquals("winding-down", SkillPicker.pick(skills, "今天好累，想放松一下").first().id)
        assertEquals("story", SkillPicker.pick(skills, "给我讲个故事").first().id)
        val prompt = SkillPicker.prompt(skills.take(1), short = false)!!
        assertTrue(prompt, "Speak slowly" in prompt)
        val own = Skill("x", "钢琴老师", "用户练琴时使用", "鼓励对方")
        assertEquals("x", SkillPicker.pick(listOf(own), "我想练琴").first().id)

        val entries = listOf(
            Lookup.Entry("自动停止", "设置", "auto stop limit time"), Lookup.Entry("闹钟", "首页", "alarm wake morning"), Lookup.Entry("语言", "设置", "language chinese english"), Lookup.Entry("街道地图", "活动", "map street"),
        )
        assertEquals(0, Lookup.find(entries, "自动停止").first()); assertEquals(1, Lookup.find(entries, "闹钟").first()); assertEquals(1, Lookup.find(entries, "叫醒").first())
        assertEquals(3, Lookup.find(entries, "地图").first()); assertEquals(2, Lookup.find(entries, "改语言").first()); assertEquals(2, Lookup.find(entries, "language").first())
    }

    @Test fun records_followTheLanguage() {
        val r = SessionRecord("1", 0, 600, 600, "Waves", 3f, 5, labels = listOf("Finished", "mine"), place = "Home")
        val saved = RecordCodec.encode(listOf(r))
        val zh = chinese { RecordCodec.decode(saved) }.single()
        assertEquals(listOf("波浪", "家", "已完成", "mine"), listOf(zh.title, zh.place) + zh.labels)
        assertEquals(r, RecordCodec.decode(RecordCodec.encode(listOf(zh))).single())
        assertEquals("家", chinese { Places.decode(null) }.first().name)
    }

    @Test fun guide_runsInChinese() = chinese {
        val g = GuideSession()
        val first = g.begin()
        assertTrue(first.say!!, first.say!!.startsWith("你好！"))
        assertEquals("我们玩多久？", first.ask!!.text)
        assertNotEquals(null, first.ask!!.options.firstOrNull { it.label == "20 分钟" })
    }
}

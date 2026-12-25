package com.osscv.bleremote.core

import java.time.DayOfWeek
import java.util.Locale

/**
 * What the assistant can do in the app besides building programs. This closed list is all
 * it can ever do: the AI may only pick from it, and whatever the AI picks (rather than the
 * person's own clear words) is confirmed with a tap first.
 */
sealed interface AssistantAction {
    data object Stop : AssistantAction
    data object Pause : AssistantAction
    data object Resume : AssistantAction
    data object More : AssistantAction
    data object Less : AssistantAction
    data class Level(val level: Int, val minutes: Int? = null) : AssistantAction
    /** Plays a scene or saved program by name. */
    data class Play(val name: String, val minutes: Int? = null) : AssistantAction
    data class Create(val style: GenStyle, val minutes: Int) : AssistantAction
    data class AutoStop(val minutes: Int) : AssistantAction
    data class Rename(val mode: Int, val name: String) : AssistantAction
    data class Schedule(val hour: Int, val minute: Int, val days: Set<DayOfWeek>, val daily: Boolean, val gentle: Boolean, val name: String?) : AssistantAction
    data object ScheduleOff : AssistantAction
    data class WaitFor(val trigger: AutoTrigger) : AssistantAction
    data class Open(val screen: Screen) : AssistantAction
    data object Summary : AssistantAction
    data object Help : AssistantAction

    enum class Screen(val words: String) {
        LIVE("live control|touch|tilt|voice control"),
        GUIDE("guide|guided session|guide me|coach|coach me"),
        VIDEO("video|videos|music|song|movie"),
        GAMES("game|games|play a game"),
        CONNECT("wi ?fi|guest|guests|let (?:someone|others|my \\w+|a friend) (?:control|join)|connect"),
        AUTOMATIC("automatic|automations?"),
        RECORDS("records|map|history|statistics|stats"),
        AI("ai model|model|api key|own key"),
        SETTINGS("settings"),
        DEVICE("device|check device|device id"),
        SHARE("(?:export|import)(?: my| the)*(?: programs?| modes?| settings?| data| records?)?|backup|back up|share my (?:programs|modes|settings)"),
    }

    companion object {
        /** Reads a clear request; null means it is something to build, refine or ask the AI about. */
        fun read(text: String, names: ModeNames = ModeNames.DEFAULT, titles: List<String> = emptyList()): AssistantAction? {
            if (Hears.isChinese(text)) {
                ZH_RENAME.find(text.trim().trimEnd('。', '！', '!'))?.let { m ->
                    val mode = Hears.number(m.groupValues[1])?.toInt() ?: 0
                    val name = m.groupValues[2].trim().trim('“', '”', '"', '「', '」')
                    if (mode in 1..Command.MODE_COUNT && name.length in 1..ModeNames.MAX_LENGTH) return Rename(mode, name)
                }
            }
            val heard = Hears.english(Hears.apart(text, titles + (1..Command.MODE_COUNT).filter(names::own).map(names::mode)))
            val s = VoiceCommands.normalize(heard.replace(Regex("(\\d)[:.](\\d\\d)"), "$1h$2").replace("a.m.", "am").replace("p.m.", "pm"))
            if (s.isEmpty()) return null
            fun has(p: String) = Regex("\\b(?:$p)\\b").containsMatchIn(s)
            fun only(p: String) = Regex("(?:please )?(?:$p)(?: please| now| it| everything)*").matches(s)

            if (only("no more|stop|stop all|turn off|turn it off|off|enough|end|end session|stop the session|switch off|quit")) return Stop
            if (only("pause|wait|hold on")) return Pause
            if (only("continue|resume|go on|carry on")) return Resume
            if (only("help|what can you do|what can i say|how does this work")) return Help
            if (only("(?:a (?:bit|little) )?(?:more|stronger|harder|up)|turn it up|increase")) return More
            if (only("(?:a (?:bit|little) )?(?:less|softer|gentler|down)|turn it down|decrease|too strong|too much")) return Less

            if (has("how (?:much|long|often|many)|how (?:was|did) (?:my|this|last)|summary|statistics|stats|my records|streak") && has("i|my|me|week|today|session|sessions|streak|stats|statistics|summary|records")) return Summary

            val minutes = Regex("\\b(\\d{1,4}) ?(?:min|mins|minutes?|m)\\b").find(s)?.groupValues?.get(1)?.toInt()
                ?: Regex("\\b(\\d{1,2}) ?(?:hours?|hrs?|h)\\b(?!\\d)").find(s)?.groupValues?.get(1)?.toInt()?.times(60)
            val length = minutes?.takeIf { it in 1..RunPlan.MAX_MINUTES }

            if (has("auto ?stop|session limit|time limit|never run longer|maximum time") && (length != null || has("off|no|disable|remove"))) {
                return AutoStop(length ?: 0)
            }
            Regex("\\b(?:rename|call|name) (?:mode )?([1-9]) (?:to |as )?(.+)").find(s)?.let { m ->
                val name = m.groupValues[2].trim()
                if (name.length <= ModeNames.MAX_LENGTH) return Rename(m.groupValues[1].toInt(), name.replaceFirstChar { it.titlecase(Locale.ROOT) })
            }

            if (has("wake|alarm|schedule|every (?:day|morning|evening|night)|tomorrow|at \\d+\\w*")) {
                if (has("cancel|remove|delete|turn off|no more|disable")) return ScheduleOff
                time(s)?.let { (h, m) ->
                    val days = days(s)
                    return Schedule(
                        h, m, days,
                        daily = days.isNotEmpty() || has("every|daily|each"),
                        gentle = has("wake|gentle|gently|softly|slowly"),
                        name = match(s, titles),
                    )
                }
            }

            if (has("when|if|once|as soon as|wait (?:for|until)")) {
                if (has("nois\\w*|loud|sound|hear\\w*|talk\\w*|voice|snor\\w*")) return WaitFor(AutoTrigger.NOISE)
                if (has("walk\\w*|steps?|run|running|move|moving")) return WaitFor(AutoTrigger.WALKING)
            }

            if (has("create|make|generate|new|surprise me with|invent") && has("scene|scenes")) return Create(style(s), length ?: 15)
            fun onlyAbout(subject: String) = s.replaceFirst(subject, " ")
                .replace(Regex("\\b(?:\\d+ ?(?:min|mins|minutes?|m|hours?|hrs?|h)|$FILLERS)\\b"), " ").isBlank()

            val spoken = Regex("\\b(?:mode|level) ([1-9])\\b").find(s)
            if (spoken != null && onlyAbout(spoken.value)) return Level(spoken.groupValues[1].toInt(), length)
            for (n in 1..Command.MODE_COUNT) {
                val own = VoiceCommands.normalize(names.mode(n))
                if (names.own(n) && own.isNotEmpty() && " $s ".contains(" $own ") && onlyAbout(own)) return Level(n, length)
            }
            // Only when it is all about that title: "start gentle and build up…" is a description.
            match(s, titles)?.let { if (onlyAbout(VoiceCommands.normalize(it))) return Play(it, length) }

            for (screen in Screen.entries) {
                if (has("open|show|go to|take me to|where|let|want to|start|play") && has(screen.words) || only(screen.words)) return Open(screen)
            }
            return null
        }

        private val ZH_RENAME = Regex("(?:模式|强度|档位|第)\\s*([1-9一二三四五六七八九])\\s*(?:档|级|号)?\\s*(?:的?名字)?\\s*(?:改名|重命名|命名|改叫|叫做|叫作|叫|取名|起名|改成叫)\\s*(?:为|成|叫|做|作)?\\s*(.+)$")
        private const val FILLERS = "i|set to|play|start|put on|run|begin|launch|the|a|an|my|scene|program|called|for|please|now|again|me|just|can you|could you|i want|let s|some|go|to|set|change|switch"

        private fun match(s: String, titles: List<String>): String? =
            titles.filter { t -> VoiceCommands.normalize(t).let { it.isNotEmpty() && " $s ".contains(" $it ") } }.maxByOrNull { it.length }

        private fun style(s: String): GenStyle = when {
            Regex("\\b(gentle|soft|calm|relax\\w*|light)\\b").containsMatchIn(s) -> GenStyle.GENTLE
            Regex("\\b(build\\w*|rising|climb\\w*)\\b").containsMatchIn(s) -> GenStyle.BUILD
            Regex("\\b(rhythm\\w*|waves?|puls\\w*|beat)\\b").containsMatchIn(s) -> GenStyle.RHYTHM
            Regex("\\b(strong|intense|hard|wild)\\b").containsMatchIn(s) -> GenStyle.INTENSE
            Regex("\\b(surprise|random|crazy)\\b").containsMatchIn(s) -> GenStyle.SURPRISE
            else -> GenStyle.MIXED
        }

        private fun time(s: String): Pair<Int, Int>? {
            val m = Regex("\\b(\\d{1,2})(?:h(\\d\\d))? ?(am|pm)?\\b(?! ?(?:min|minutes?|sec|seconds?|hours?|days?))").findAll(s)
                .firstOrNull { it.groupValues[2].isNotEmpty() || it.groupValues[3].isNotEmpty() || Regex("\\b(?:at|around|by|for) ${it.value.trim()}").containsMatchIn(s) }
                ?: return null
            var hour = m.groupValues[1].toInt()
            val minute = m.groupValues[2].toIntOrNull() ?: 0
            when (m.groupValues[3]) {
                "pm" -> if (hour in 1..11) hour += 12
                "am" -> if (hour == 12) hour = 0
                "" -> if (hour in 1..11 && Regex("\\b(evening|night|tonight|afternoon)\\b").containsMatchIn(s)) hour += 12
            }
            return if (hour in 0..23 && minute in 0..59) hour to minute else null
        }

        private fun days(s: String): Set<DayOfWeek> {
            if (Regex("\\bweekdays?\\b|\\bwork ?days?\\b").containsMatchIn(s)) return DayOfWeek.entries.filter { it.value <= 5 }.toSet()
            if (Regex("\\bweekends?\\b").containsMatchIn(s)) return setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)
            return DayOfWeek.entries.filter { d ->
                val full = d.name.lowercase()
                Regex("\\b(?:$full|${full.take(3)})s?\\b").containsMatchIn(s)
            }.toSet()
        }

        /**
         * Asks a model to put a free request into one of the forms [read] understands, or
         * to say it is a program to build, or to answer in a sentence.
         */
        fun routePrompt(request: String, titles: List<String>): String = buildString {
            val language = Lang.answerIn
            val example = titles.firstOrNull() ?: "Soft Tide"
            appendLine("You help with an app that controls a remote with modes 1 (gentlest) to 9 (strongest).")
            appendLine("Read the LAST request and answer it with exactly ONE line in one of these forms:")
            appendLine("DO: stop | pause | resume | more | less")
            appendLine("DO: mode <1-9> for <n> min")
            appendLine("DO: play <name> for <n> min   (names: ${titles.take(40).joinToString(", ")})")
            appendLine("DO: create a <gentle|building|rhythmic|intense|surprise|mixed> scene for <n> min")
            appendLine("DO: wake me at <hh:mm> <every day|weekdays|weekend|monday ...>")
            appendLine("DO: start when it is noisy   or   DO: start when I walk")
            appendLine("DO: auto stop <n> min")
            appendLine("DO: rename mode <1-9> to <name>")
            appendLine("DO: open <live control|guide|video|games|wifi|automatic|records|ai model|settings|device|backup>")
            appendLine("BUILD   (they describe how something should feel or change over time)")
            appendLine("SAY: <one or two friendly sentences>   (they ask a question or just talk)")
            language?.let { appendLine("$it This is for SAY; the DO lines stay in English, with names as they are listed.") }
            appendLine()
            // One example per form, in no order a small model could mistake for "always answer the first".
            appendLine("Request: that is too much for me")
            appendLine("DO: less")
            appendLine("Request: slow waves that get stronger near the end")
            appendLine("BUILD")
            appendLine("Request: put on $example for a quarter of an hour")
            appendLine("DO: play $example for 15 min")
            appendLine("Request: how can I give a scene to a friend?")
            appendLine("SAY: Open the scene and tap Share. Your friend can scan the picture or paste the code.")
            appendLine("Request: alarm at half past six on saturday and sunday")
            appendLine("DO: wake me at 06:30 weekend")
            appendLine("Request: switch to seven for five minutes")
            appendLine("DO: mode 7 for 5 min")
            appendLine("Request: what did I do last week")
            appendLine("DO: open records")
            appendLine("Request: I can't sleep, something to calm down for half an hour")
            appendLine("DO: create a gentle scene for 30 min")
            appendLine("Request: let my partner use it from their phone")
            appendLine("DO: open wifi")
            appendLine("Request: short beats first and then long ones")
            appendLine("BUILD")
            appendLine()
            append("Request: ${request.trim().replace('\n', ' ').take(400)}")
        }

        sealed interface Routed {
            data class Do(val action: AssistantAction) : Routed
            data object Build : Routed
            data class Say(val text: String) : Routed
        }

        /** Reads a model's answer to [routePrompt]; null when it did not follow the form. */
        fun readRoute(answer: String, names: ModeNames, titles: List<String>): Routed? {
            for (raw in answer.lineSequence()) {
                val line = raw.trim().trim('*', '`', '"').trim()
                when {
                    line.startsWith("DO:", true) -> return read(line.substring(3).trim(), names, titles)?.let { Routed.Do(it) }
                    line.equals("BUILD", true) || line.startsWith("BUILD", true) && line.length < 12 -> return Routed.Build
                    line.startsWith("SAY:", true) -> return line.substring(4).trim().take(300).ifEmpty { null }?.let { Routed.Say(it) }
                }
            }
            return null
        }
    }
}

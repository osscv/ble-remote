package com.osscv.bleremote.core

/** Plain talk with a character: the prompt for a model, and tidying what it wrote. */
object ChatPrompt {

    /** [lines] is the conversation before [said]; [about] what may be known about the person; [facts] what the records show. */
    fun build(who: Persona, about: String?, facts: String?, lines: List<ChatLine>, said: String, short: Boolean = false, skills: List<Skill> = emptyList(), rules: List<Rule> = emptyList()): String {
        val language = Lang.answerIn
        return Lang.english { write(who, about, facts, lines, said, short, skills, rules, language) }
    }

    private fun write(who: Persona, about: String?, facts: String?, lines: List<ChatLine>, said: String, short: Boolean, skills: List<Skill>, rules: List<Rule>, language: String?): String = buildString {
        val room = if (short) 250 else 800
        appendLine(who.prompt().take(room))
        appendLine("You talk with a person inside an app that plays patterns with levels 1 (gentle) to ${Command.MODE_COUNT} (strong) on their remote.")
        appendLine("Stay in character. Answer in one to three short sentences, warm and natural, and often end with a small question.")
        appendLine("You cannot start or change anything yourself. If they want that, tell them to just say it, for example \"play mode 3\" or \"make me something calm\".")
        RuleBook.prompt(rules, short)?.let(::appendLine)
        SkillPicker.prompt(SkillPicker.pick(skills, said), short)?.let(::appendLine)
        language?.let(::appendLine)
        about?.let { appendLine("About the person: ${it.take(room)}") }
        facts?.let { appendLine("Their records: ${it.take(room)}") }
        appendLine()
        for (line in lines.takeLast(if (short) 4 else 12)) appendLine((if (line.mine) "Person: " else "${who.name}: ") + line.text.replace('\n', ' ').take(300))
        appendLine("Person: ${said.replace('\n', ' ').take(500)}")
        append("${who.name}:")
    }

    /** Only the character's own words: models like to go on and write the person's part too. */
    fun clean(answer: String, who: Persona): String? {
        var text = answer.trim()
        for (name in listOf(who.name, "Assistant", "Answer")) text = text.removePrefix("$name:").removePrefix("$name：").trim()
        val next = Regex("(?im)^\\s*(?:person|user|human|用户|${Regex.escape(who.name)})\\s*[:：]").find(text)
        if (next != null) text = text.substring(0, next.range.first)
        return text.trim().trim('"').replace(Regex("\\*{1,2}([^*]+)\\*{1,2}"), "$1").take(MAX).trim().ifEmpty { null }
    }

    private const val MAX = 900
}

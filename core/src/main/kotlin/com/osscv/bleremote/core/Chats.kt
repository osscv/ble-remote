package com.osscv.bleremote.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.Locale

@Serializable
data class ChatLine(
    val mine: Boolean,
    val text: String,
    /** Tokens, time and speed of an AI answer. */
    val stats: String = "",
)

/** One conversation: what was said, who with, and the program it was about, so it can go on later. */
@Serializable
data class Chat(
    val id: String,
    val title: String = "",
    val createdAt: Long,
    val changedAt: Long,
    /** A guided session rather than a talk with the assistant. */
    val guided: Boolean = false,
    /** Who the person talks to in this chat. */
    val persona: String = "",
    val lines: List<ChatLine> = emptyList(),
    /** The latest program in it, see [ProgramCodec]. */
    val program: String? = null,
    /** What the person asked for, for "another version". */
    val request: String? = null,
) {
    fun with(line: ChatLine, now: Long): Chat = copy(
        lines = (lines + line.copy(text = line.text.take(MAX_LINE))).takeLast(MAX_LINES),
        changedAt = now,
        title = title.ifEmpty { if (line.mine) titleFrom(line.text) else "" },
    )

    /** With sizes kept in bounds and no program that cannot be played; for chats from someone else. */
    fun tidy(): Chat = copy(
        title = title.filterNot { it.isISOControl() }.trim().take(80),
        lines = lines.takeLast(MAX_LINES).map { it.copy(text = it.text.take(MAX_LINE), stats = it.stats.take(80)) },
        program = program?.takeIf { ProgramCodec.decode(it)?.validate() == null && ProgramCodec.decode(it) != null },
        request = request?.take(MAX_LINE),
    )

    val preview: String get() = lines.lastOrNull()?.text.orEmpty()

    companion object {
        const val MAX_LINES = 300
        private const val MAX_LINE = 2_000

        fun titleFrom(text: String): String {
            val clean = text.trim().replace(Regex("\\s+"), " ")
            val most = if (Hears.isChinese(clean)) 20 else 40
            val short = if (clean.length <= most) clean else clean.take(most).substringBeforeLast(' ') + "…"
            return short.replaceFirstChar { it.titlecase(Locale.ROOT) }
        }
    }
}

object Chats {
    const val MAX = 200
    private val json = Json { ignoreUnknownKeys = true }

    fun encode(chats: List<Chat>): String = json.encodeToString(chats)

    fun decode(text: String?): List<Chat> =
        text?.let { runCatching { json.decodeFromString<List<Chat>>(it) }.getOrNull() }.orEmpty()

    /** [chat] new or changed; newest first, without ones nothing was said in. */
    fun put(chats: List<Chat>, chat: Chat): List<Chat> =
        (listOf(chat) + chats.filterNot { it.id == chat.id }).filter { it.lines.isNotEmpty() }.sortedByDescending { it.changedAt }.take(MAX)

    fun search(chats: List<Chat>, words: String): List<Chat> {
        val wanted = words.trim().lowercase(Locale.ROOT).split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (wanted.isEmpty()) return chats
        return chats.filter { c ->
            val text = (c.title + "\n" + c.lines.joinToString("\n") { it.text }).lowercase(Locale.ROOT)
            wanted.all { it in text }
        }
    }
}

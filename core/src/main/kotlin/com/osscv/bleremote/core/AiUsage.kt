package com.osscv.bleremote.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/** Where an AI answer was worked out. */
enum class AiPlace { PHONE, COMPUTER, SERVICE }

/** One answer from an AI: what it cost and how fast it was. */
@Serializable
data class AiCall(
    /** Wall clock, epoch ms. */
    val at: Long,
    val model: String,
    val place: AiPlace,
    val job: ModelJob,
    val tokensIn: Int,
    val tokensOut: Int,
    /** From asking to the finished answer. */
    val millis: Long,
    /** Tokens written per second, as measured by the engine; 0 when it does not say. */
    val measuredSpeed: Float = 0f,
    /** The engine or service gave no counts, so they are worked out from the length of the text. */
    val estimated: Boolean = false,
) {
    val tokens: Int get() = tokensIn + tokensOut

    /** Tokens written per second; without a measurement this includes reading the question. */
    val speed: Float get() = if (measuredSpeed > 0) measuredSpeed else if (millis > 0) tokensOut * 1000f / millis else 0f

    /** "412 tokens · 3.2 s · 18 tokens/s" */
    fun line(): String {
        val line = tr("{0} tokens · {1} · {2}", count(tokens), seconds(millis), speed(speed))
        return if (estimated) tr("about {0}", line) else line
    }

    companion object {
        /** A usual rule of thumb for English text. */
        fun estimate(text: String): Int = if (text.isBlank()) 0 else (text.length / 4).coerceAtLeast(1)

        /** "950", "12.4k", "1.2M" */
        fun count(tokens: Long): String = when {
            tokens < 10_000 -> String.format(Locale.ROOT, "%,d", tokens)
            tokens < 1_000_000 -> String.format(Locale.ROOT, "%.1fk", tokens / 1e3)
            else -> String.format(Locale.ROOT, "%.1fM", tokens / 1e6)
        }

        fun count(tokens: Int) = count(tokens.toLong())

        fun seconds(millis: Long): String =
            if (millis < 60_000) tr("{0} s", String.format(Locale.ROOT, "%.1f", millis / 1000.0)) else Durations.short((millis / 1000).toInt())

        fun speed(perSecond: Float): String =
            tr("{0} tokens/s", if (perSecond < 10) String.format(Locale.ROOT, "%.1f", perSecond) else Math.round(perSecond))
    }
}

/** Everything one model did for one job on one day. */
@Serializable
data class UsageDay(
    /** ISO date. */
    val day: String,
    val model: String,
    val place: AiPlace,
    val job: ModelJob,
    val calls: Int = 0,
    val tokensIn: Long = 0,
    val tokensOut: Long = 0,
    val millis: Long = 0,
    val estimated: Boolean = false,
    /** Which of the person's devices counted it, so the same day on two devices adds up. */
    val device: String = "",
    val changedAt: Long = 0,
) {
    val key: String get() = "$device|$day|$place|$job|$model"
}

/** What the AI was used for: totals per day for good, and the latest answers one by one. */
@Serializable
data class UsageLog(val days: List<UsageDay> = emptyList(), val recent: List<AiCall> = emptyList()) {

    fun add(call: AiCall, zone: ZoneId, device: String = ""): UsageLog {
        val day = Instant.ofEpochMilli(call.at).atZone(zone).toLocalDate().toString()
        val i = days.indexOfFirst { it.day == day && it.model == call.model && it.place == call.place && it.job == call.job && it.device == device }
        val old = days.getOrNull(i) ?: UsageDay(day, call.model, call.place, call.job, device = device)
        val new = old.copy(
            calls = old.calls + 1,
            tokensIn = old.tokensIn + call.tokensIn,
            tokensOut = old.tokensOut + call.tokensOut,
            millis = old.millis + call.millis,
            estimated = old.estimated || call.estimated,
            changedAt = maxOf(old.changedAt, call.at),
        )
        return UsageLog(
            days = (if (i >= 0) days.toMutableList().also { it[i] = new } else days + new).takeLast(MAX_DAYS),
            recent = (listOf(call) + recent).take(MAX_RECENT),
        )
    }

    /** Totals from [from] on; null for everything. */
    fun totals(from: LocalDate? = null): UsageTotals {
        val rows = if (from == null) days else days.filter { it.day >= from.toString() }
        fun sum(group: List<UsageDay>) = UsageSum(group.sumOf { it.calls }, group.sumOf { it.tokensIn }, group.sumOf { it.tokensOut }, group.sumOf { it.millis }, group.any { it.estimated })
        return UsageTotals(
            all = sum(rows),
            models = rows.groupBy { it.model to it.place }.map { (k, v) -> ModelUsage(k.first, k.second, sum(v)) }.sortedByDescending { it.sum.tokens },
            jobs = rows.groupBy { it.job }.map { (k, v) -> k to sum(v) }.sortedByDescending { it.second.tokens },
        )
    }

    /** Tokens for each of the last [count] days up to [today], oldest first. */
    fun perDay(today: LocalDate, count: Int): List<Pair<LocalDate, Long>> {
        val byDay = days.groupBy { it.day }.mapValues { (_, d) -> d.sumOf { it.tokensIn + it.tokensOut } }
        return (count - 1 downTo 0).map { today.minusDays(it.toLong()) }.map { it to (byDay[it.toString()] ?: 0L) }
    }

    fun encode(): String = json.encodeToString(serializer(), this)

    companion object {
        private val json = Json { ignoreUnknownKeys = true }
        private const val MAX_RECENT = 200
        private const val MAX_DAYS = 4_000

        fun decode(text: String?): UsageLog = text?.let { runCatching { json.decodeFromString(serializer(), it) }.getOrNull() } ?: UsageLog()
    }
}

data class UsageSum(val calls: Int, val tokensIn: Long, val tokensOut: Long, val millis: Long, val estimated: Boolean) {
    val tokens: Long get() = tokensIn + tokensOut
    val speed: Float get() = if (millis > 0) tokensOut * 1000f / millis else 0f
}

data class ModelUsage(val model: String, val place: AiPlace, val sum: UsageSum)

data class UsageTotals(val all: UsageSum, val models: List<ModelUsage>, val jobs: List<Pair<ModelJob, UsageSum>>)

package com.osscv.bleremote.core

import java.util.Locale

/** How the person seems to feel. Always a guess, never a reason to go stronger by itself. */
enum class Mood(val labelEn: String) {
    EXCITED("excited"),
    HAPPY("happy"),
    RELAXED("relaxed"),
    BORED("bored"),
    TIRED("tired"),
    STRESSED("tense"),
    TOO_MUCH("overwhelmed"),
    ;

    val label: String get() = tr(labelEn)

    val good: Boolean get() = this == EXCITED || this == HAPPY || this == RELAXED
}

/** Why the app thinks so. */
enum class MoodClue(val labelEn: String) {
    WORDS("your words"),
    LOUDER("you speak louder than before"),
    QUIETER("you speak quieter than before"),
    FASTER("you speak faster than before"),
    SLOWER("you speak slower than before"),
    SMILE("you are smiling"),
    EYES("your eyes are closed"),
    MOVING("you are moving a lot");

    val label: String get() = tr(labelEn)
}

data class MoodGuess(
    val mood: Mood,
    /** Said in words, not only heard in the voice or seen. */
    val sure: Boolean,
    val clues: List<MoodClue>,
)

/**
 * Guesses the mood from what is said, how it is said compared with how this person spoke
 * before (louder, faster, …), and what the camera sees. Words count most. Nothing is
 * recorded; only running averages are kept while a session lasts.
 */
class MoodReader {
    private var phrases = 0
    private var usualLoudness = 0f
    private var usualPace = 0f

    private var loudnessSum = 0L
    private var loudnessCount = 0
    private var speakingSince = 0L

    /** 0..100, many times a second while listening. */
    fun loudness(value: Int, nowMs: Long) {
        if (value < SPEAKING) return
        if (loudnessCount == 0) speakingSince = nowMs
        loudnessSum += value
        loudnessCount++
    }

    /** A finished phrase; null when nothing can be read from it. */
    fun heard(text: String, nowMs: Long, seen: Glimpse? = null): MoodGuess? {
        val loud = if (loudnessCount >= 3) loudnessSum.toFloat() / loudnessCount else 0f
        val lasted = if (loudnessCount >= 3) (nowMs - speakingSince) / 1000f else 0f
        loudnessSum = 0
        loudnessCount = 0
        val words = text.trim().split(Regex("\\s+")).count { it.isNotEmpty() }
        val pace = if (words >= 3 && lasted in 0.5f..20f) words / lasted else 0f

        val clues = mutableListOf<MoodClue>()
        // Only compare once it is known how this person usually sounds.
        if (phrases >= LEARN) {
            if (loud > 0 && usualLoudness > 0) {
                if (loud > usualLoudness + 10) clues += MoodClue.LOUDER else if (loud < usualLoudness - 10) clues += MoodClue.QUIETER
            }
            if (pace > 0 && usualPace > 0) {
                if (pace > usualPace * 1.3f) clues += MoodClue.FASTER else if (pace < usualPace * 0.7f) clues += MoodClue.SLOWER
            }
        }
        if (loud > 0) usualLoudness = if (usualLoudness == 0f) loud else usualLoudness * 0.8f + loud * 0.2f
        if (pace > 0) usualPace = if (usualPace == 0f) pace else usualPace * 0.8f + pace * 0.2f
        phrases++

        clues += look(seen)
        fromWords(text)?.let { return MoodGuess(it, sure = true, listOf(MoodClue.WORDS) + clues) }
        return fromClues(clues)
    }

    /** From the camera and movement alone, without anything said. */
    fun seen(glimpse: Glimpse): MoodGuess? = fromClues(look(glimpse))

    private fun look(seen: Glimpse?): List<MoodClue> = listOfNotNull(
        MoodClue.SMILE.takeIf { (seen?.smile ?: 0f) > Glimpse.SMILE },
        MoodClue.EYES.takeIf { seen?.eyesClosed == true && (seen.movement ?: 0f) < Glimpse.STILL },
        MoodClue.MOVING.takeIf { (seen?.movement ?: 0f) > Glimpse.MOVING },
    )

    private fun fromClues(clues: List<MoodClue>): MoodGuess? {
        val lively = listOf(MoodClue.LOUDER, MoodClue.FASTER, MoodClue.MOVING).count { it in clues }
        val flat = listOf(MoodClue.QUIETER, MoodClue.SLOWER).count { it in clues }
        val mood = when {
            lively >= 2 || lively == 1 && MoodClue.SMILE in clues -> Mood.EXCITED
            MoodClue.SMILE in clues -> Mood.HAPPY
            MoodClue.EYES in clues -> Mood.RELAXED
            flat >= 2 -> Mood.TIRED
            flat == 1 && lively == 0 -> Mood.BORED
            else -> return null
        }
        return MoodGuess(mood, sure = false, clues)
    }

    companion object {
        private const val SPEAKING = 25
        /** Phrases before "louder than before" means anything. */
        private const val LEARN = 2

        private val WORDS: List<Pair<Mood, Regex>> = listOf(
            Mood.TOO_MUCH to "too much|too strong|too intense|too hard|hurts?|ouch|painful|pain|uncomfortable|overwhelm\\w*",
            Mood.BORED to "bored|boring|bore|dull|meh|tedious|monotonous|same (?:old )?thing|too easy|nothing happens|not much happening",
            Mood.TIRED to "tired|sleepy|exhausted|worn out|drained|need sleep|sleep",
            Mood.STRESSED to "stress\\w*|anxious|nervous|worried|tense|frustrated|annoyed|angry|upset|sad|lonely|bad day|rough day|hard day|long day",
            Mood.EXCITED to "excit\\w*|thrilled|hyped|pumped|energetic|energized|amazing|awesome|incredible|wow|woo+|so good|can t wait|love (?:it|this)",
            Mood.RELAXED to "relax\\w*|calm|peaceful|chilled|chill|comfy|comfortable|cozy|at ease",
            Mood.HAPPY to "happy|great|good|nice|wonderful|fun|glad|cheerful|ha(?:ha)+|perfect|fine",
        ).map { (mood, words) -> mood to Regex("\\b(?:$words)\\b") }

        private val NOT = Regex("\\b(?:not|no|never|isn t|ain t|wasn t|don t feel|doesn t feel|don t|hardly|less)\\b(?: \\w+){0,2} $")
        private val OPPOSITE = mapOf(
            Mood.BORED to Mood.HAPPY, Mood.EXCITED to Mood.BORED, Mood.HAPPY to Mood.STRESSED,
            Mood.RELAXED to Mood.STRESSED, Mood.STRESSED to Mood.RELAXED, Mood.TOO_MUCH to Mood.HAPPY, Mood.TIRED to null,
        )

        /** The mood someone names, also turned around by a "not" just before it. */
        fun fromWords(text: String): Mood? {
            val s = Hears.english(text).lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
            for ((mood, words) in WORDS) {
                val found = words.find(s) ?: continue
                return if (NOT.containsMatchIn(s.substring(0, found.range.first))) OPPOSITE[mood] else mood
            }
            return null
        }
    }
}

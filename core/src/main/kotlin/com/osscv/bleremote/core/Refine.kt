package com.osscv.bleremote.core

import java.util.Locale
import kotlin.math.roundToInt

/** Changes to a proposed program, tapped or typed: "a bit stronger and 20 minutes". */
sealed interface Refinement {
    data object Stronger : Refinement
    data object Softer : Refinement
    data object Faster : Refinement
    data object Slower : Refinement
    data object Longer : Refinement
    data object Shorter : Refinement
    data class Length(val seconds: Int) : Refinement

    companion object {
        /** Reads the changes asked for; empty when the text is a new request instead. */
        fun read(text: String): List<Refinement> {
            val s = " " + Hears.english(text).lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{N}:. ]"), " ").replace(Regex("\\s+"), " ").trim() + " "
            // A long sentence or one naming modes is a new description, not a tweak.
            if (s.trim().split(' ').size > MAX_WORDS || Regex("\\b(mode|level)\\s*\\d").containsMatchIn(s)) return emptyList()
            fun has(pattern: String) = Regex("\\b(?:$pattern)\\b").containsMatchIn(s)
            val found = mutableListOf<Refinement>()
            val refused = refusesMore(s)
            if (!refused && has("stronger|much stronger|harder|more intense|more intensity|higher|more power|turn it up")) found += Stronger
            if (has("softer|gentler|weaker|lighter|calmer|lower|less intense|turn it down|too strong|too much")) found += Softer
            if (!refused && has("faster|quicker|speed it up|speed up")) found += Faster
            if (has("slower|slow it down|slow down")) found += Slower
            val length = Regex("(\\d+(?:\\.\\d+)?)\\s*(hours?|hrs?|h|minutes?|mins?|min|m|seconds?|secs?|sec|s)\\b").find(s)
            if (length != null && (found.isNotEmpty() || has("make it|for|last|lasting|length|long|only|instead|just|to") || s.trim() == length.value)) {
                val factor = when {
                    length.groupValues[2].startsWith("h") -> 3600
                    length.groupValues[2].startsWith("m") -> 60
                    else -> 1
                }
                val seconds = (length.groupValues[1].toDouble() * factor).roundToInt()
                if (seconds in 1..ProgramSpec.MAX_STEP_SECONDS) found += Length(seconds)
            } else {
                if (has("longer|extend it|more time")) found += Longer
                if (has("shorter|less time|too long")) found += Shorter
            }
            // "Too strong, slower" is fine; "stronger softer" makes no sense.
            if (Stronger in found && Softer in found || Faster in found && Slower in found) return emptyList()
            return found
        }

        /** Applies [changes] in order, keeping the program's name. */
        fun apply(spec: ProgramSpec, changes: List<Refinement>): ProgramSpec {
            var result = spec
            for (change in changes) {
                val seconds = ProgramLength.seconds(result)
                result = when (change) {
                    Stronger -> SceneTuning.tune(result, Strength.STRONGER, Pace.ORIGINAL)
                    Softer -> SceneTuning.tune(result, Strength.SOFTER, Pace.ORIGINAL)
                    // Speed changes how quickly it moves, not how long it lasts.
                    Faster -> SceneTuning.tune(result, Strength.ORIGINAL, Pace.SHORTER).let { if (seconds != null) ProgramLength.fill(it, seconds) else it }
                    Slower -> SceneTuning.tune(result, Strength.ORIGINAL, Pace.LONGER).let { if (seconds != null) ProgramLength.fill(it, seconds) else it }
                    Longer -> ProgramLength.fit(result, ((seconds ?: DEFAULT_SECONDS) * 1.5).roundToInt())
                    Shorter -> ProgramLength.fit(result, ((seconds ?: DEFAULT_SECONDS) / 1.5).roundToInt())
                    is Length -> ProgramLength.fit(result, change.seconds)
                }.withName(spec.name)
            }
            return if (result.validate() == null) result else spec
        }

        private const val MAX_WORDS = 9
        private const val DEFAULT_SECONDS = 15 * 60
    }
}

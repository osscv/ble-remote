package com.osscv.bleremote.core

import kotlin.math.ceil
import kotlin.math.roundToInt

enum class SceneCategory(val labelEn: String) {
    GENTLE("Gentle"),
    BUILD("Build-up¦style"),
    RHYTHM("Rhythm"),
    INTENSE("Intense"),
    SURPRISE("Surprise");

    val label: String get() = tr(labelEn)
}

/** A ready-made program for a common scenario. */
data class Scene(
    val id: String,
    val title: String,
    val description: String,
    val category: SceneCategory,
    val spec: ProgramSpec,
) {
    /** Time-weighted average mode, 1..9 (pauses ignored). */
    val averageMode: Double get() = SceneInfo.averageMode(spec)

    /** 1 = gentle, 2 = medium, 3 = strong. */
    val strength: Int get() = SceneInfo.strength(spec)
}

/** Built-in scenes. They start with one tap and can be adjusted or copied into programs. */
object Scenes {

    /** In the language that is on. */
    val all: List<Scene> get() = if (Lang.chinese) chinese else english

    private val chinese: List<Scene> by lazy {
        english.map { it.copy(title = tr(it.title), description = tr(it.description), spec = it.spec.withName(tr(it.title))) }
    }

    private val english: List<Scene> = listOf(
        // Gentle
        Scene(
            "warm_up", "Warm-up", "Starts gentle and settles in the middle.", SceneCategory.GENTLE,
            ProgramSpec.Ramp("Warm-up", fromMode = 1, toMode = 5, stepSeconds = 45, ending = RampEnding.HOLD),
        ),
        Scene(
            "steady", "Slow & steady", "Ten calm minutes in the low middle.", SceneCategory.GENTLE,
            ProgramSpec.Custom("Slow & steady", listOf(SeqStep(4, 300), SeqStep(5, 300)), repeat = 1),
        ),
        Scene(
            "drift", "Drift", "Slow, low waves that never get strong.", SceneCategory.GENTLE,
            ProgramSpec.Ramp("Drift", 2, 4, stepSeconds = 60, andBack = true, ending = RampEnding.REPEAT),
        ),
        Scene(
            "cool_down", "Cool-down", "Steps down from strong to gentle, then stops.", SceneCategory.GENTLE,
            ProgramSpec.Ramp("Cool-down", fromMode = 7, toMode = 1, stepSeconds = 30),
        ),
        // Build-up
        Scene(
            "build_up", "Build-up", "Climbs step by step to the top and stays there.", SceneCategory.BUILD,
            ProgramSpec.Ramp("Build-up", fromMode = 1, toMode = 9, stepSeconds = 30, ending = RampEnding.HOLD),
        ),
        Scene(
            "staircase", "Staircase", "Climbs with a short rest before each step.", SceneCategory.BUILD,
            ProgramSpec.Custom(
                "Staircase",
                listOf(SeqStep(3, 60), SeqStep(0, 10), SeqStep(5, 60), SeqStep(0, 10), SeqStep(7, 60), SeqStep(0, 10), SeqStep(9, 60)),
                repeat = 1,
            ),
        ),
        Scene(
            "pyramid", "Pyramid", "All the way up and all the way back down.", SceneCategory.BUILD,
            ProgramSpec.Ramp("Pyramid", 1, 9, stepSeconds = 20, andBack = true),
        ),
        Scene(
            "short", "Quick three", "Three minutes: low, middle, high.", SceneCategory.BUILD,
            ProgramSpec.Custom("Quick three", listOf(SeqStep(3, 60), SeqStep(6, 60), SeqStep(9, 60)), repeat = 1),
        ),
        // Rhythm
        Scene(
            "waves", "Waves", "Rises and falls again and again.", SceneCategory.RHYTHM,
            ProgramSpec.Ramp("Waves", 2, 8, stepSeconds = 15, andBack = true, ending = RampEnding.REPEAT),
        ),
        Scene(
            "long_waves", "Long waves", "Big, slow swells from middle to top.", SceneCategory.RHYTHM,
            ProgramSpec.Ramp("Long waves", 3, 9, stepSeconds = 45, andBack = true, ending = RampEnding.REPEAT),
        ),
        Scene(
            "pulses", "Pulses", "Short strong bursts with gentle gaps.", SceneCategory.RHYTHM,
            ProgramSpec.Custom("Pulses", listOf(SeqStep(7, 10), SeqStep(2, 5)), repeat = 0),
        ),
        Scene(
            "heartbeat", "Heartbeat", "A double beat, a short rest, again.", SceneCategory.RHYTHM,
            ProgramSpec.Custom("Heartbeat", listOf(SeqStep(6, 1), SeqStep(2, 1), SeqStep(7, 1), SeqStep(1, 3)), repeat = 0),
        ),
        Scene(
            "tease", "Stop & go", "Builds, pauses, and builds again higher.", SceneCategory.RHYTHM,
            ProgramSpec.Custom(
                "Stop & go",
                listOf(SeqStep(3, 20), SeqStep(0, 10), SeqStep(6, 15), SeqStep(0, 10), SeqStep(8, 10), SeqStep(0, 15)),
                repeat = 0,
            ),
        ),
        // Intense
        Scene(
            "intervals", "Intervals", "30 s strong, 30 s easy, five times.", SceneCategory.INTENSE,
            ProgramSpec.Custom("Intervals", listOf(SeqStep(8, 30), SeqStep(3, 30)), repeat = 5),
        ),
        Scene(
            "peak", "Peak", "Stays near the top with brief dips.", SceneCategory.INTENSE,
            ProgramSpec.Custom("Peak", listOf(SeqStep(9, 90), SeqStep(7, 20)), repeat = 0),
        ),
        Scene(
            "rush", "Rush", "Fast climb from middle to maximum, then holds.", SceneCategory.INTENSE,
            ProgramSpec.Ramp("Rush", 5, 9, stepSeconds = 10, ending = RampEnding.HOLD),
        ),
        // Surprise
        Scene(
            "surprise", "Surprise", "Any mode, changing every 5 to 30 seconds.", SceneCategory.SURPRISE,
            ProgramSpec.RandomMix("Surprise", minSeconds = 5, maxSeconds = 30),
        ),
        Scene(
            "gentle_surprise", "Soft surprise", "Gentle modes in a random order.", SceneCategory.SURPRISE,
            ProgramSpec.RandomMix("Soft surprise", modes = listOf(1, 2, 3, 4), minSeconds = 10, maxSeconds = 40),
        ),
        Scene(
            "wild_card", "Wild card", "Strong modes, changing quickly.", SceneCategory.SURPRISE,
            ProgramSpec.RandomMix("Wild card", modes = listOf(6, 7, 8, 9), minSeconds = 5, maxSeconds = 20),
        ),
    )

    fun byId(id: String): Scene? = all.firstOrNull { it.id == id }

    fun inCategory(category: SceneCategory?): List<Scene> =
        if (category == null) all else all.filter { it.category == category }
}

/** Derived facts about a program, for scene cards. */
object SceneInfo {

    fun averageMode(spec: ProgramSpec): Double {
        val active = spec.timeline().segments.filter { it.mode > 0 }
        val time = active.sumOf { it.seconds }
        return if (time == 0) 0.0 else active.sumOf { it.mode * it.seconds }.toDouble() / time
    }

    fun strength(spec: ProgramSpec): Int {
        val avg = averageMode(spec)
        return when {
            avg <= 3.5 -> 1
            avg < 6.5 -> 2
            else -> 3
        }
    }

    fun strengthLabel(spec: ProgramSpec): String = when (strength(spec)) {
        1 -> tr("Gentle")
        2 -> tr("Medium")
        else -> tr("Strong")
    }

    /** A short line about a sequence: "38 changes · 4 pauses · Mode 2–9". */
    fun shape(spec: ProgramSpec.Custom, names: ModeNames = ModeNames.DEFAULT): String {
        val modes = spec.steps.filter { !it.isPause }.map { it.mode }
        val pauses = spec.steps.count { it.isPause }
        val low = modes.min()
        val high = modes.max()
        val range = when {
            low == high -> names.mode(low)
            !names.own(low) && !names.own(high) -> tr("Mode {0}–{1}", low, high)
            else -> tr("{0} to {1}", names.mode(low), names.mode(high))
        }
        return listOfNotNull(
            if (spec.steps.size == 1) tr("1 step") else tr("{0} changes", spec.steps.size),
            when (pauses) {
                0 -> null
                1 -> tr("1 pause")
                else -> tr("{0} pauses", pauses)
            },
            range,
        ).joinToString(" · ")
    }

    /** As [lengthLabel], without how it ends, for small cards. */
    fun shortLength(spec: ProgramSpec): String = lengthLabel(spec).substringBefore(',').substringBefore('，')

    /** "4:30 min", "Loops", "Holds at the end" or "Until STOP". */
    fun lengthLabel(spec: ProgramSpec): String {
        val t = spec.timeline()
        return when {
            spec is ProgramSpec.Limited -> Durations.short(spec.seconds)
            spec is ProgramSpec.RandomMix && spec.totalMinutes == 0 -> tr("Until STOP")
            spec is ProgramSpec.RandomMix -> Durations.short(spec.totalMinutes * 60)
            t.ending == Timeline.Ending.LOOPS && spec is ProgramSpec.Custom && spec.repeat > 1 ->
                Durations.short(t.totalSeconds * spec.repeat)
            t.ending == Timeline.Ending.LOOPS -> tr("Loops")
            t.ending == Timeline.Ending.HOLDS -> tr("{0}, then holds", Durations.short(t.totalSeconds))
            else -> Durations.short(t.totalSeconds)
        }
    }
}

/** How a scene can be adjusted before starting it. */
enum class Strength(val shift: Int, val labelEn: String) {
    SOFTER(-2, "softer"),
    ORIGINAL(0, ""),
    STRONGER(2, "stronger");

    val label: String get() = tr(labelEn)
}

/** How quickly a scene moves: every step is halved or doubled. */
enum class Pace(val factor: Double, val labelEn: String) {
    SHORTER(0.5, "faster"),
    ORIGINAL(1.0, ""),
    LONGER(2.0, "slower");

    val label: String get() = tr(labelEn)
}

object SceneTuning {

    /** Shifts every mode by [strength] (kept within 1..9) and scales every time by [pace]. */
    fun tune(spec: ProgramSpec, strength: Strength, pace: Pace): ProgramSpec {
        if (strength == Strength.ORIGINAL && pace == Pace.ORIGINAL) return spec
        val suffix = listOf(strength.label, pace.label).filter { it.isNotEmpty() }.joinToString(comma)
        val name = (spec.name + tr(" ({0})", suffix)).take(ProgramSpec.MAX_NAME)
        fun mode(m: Int) = if (m == 0) 0 else (m + strength.shift).coerceIn(1, Command.MODE_COUNT)
        fun secs(s: Int, max: Int) = (s * pace.factor).roundToInt().coerceIn(1, max)
        return when (spec) {
            is ProgramSpec.Custom -> spec.copy(
                name = name,
                steps = spec.steps.map { SeqStep(mode(it.mode), secs(it.seconds, ProgramSpec.MAX_STEP_SECONDS)) },
            )
            is ProgramSpec.Ramp -> spec.copy(
                name = name,
                fromMode = mode(spec.fromMode),
                toMode = mode(spec.toMode),
                stepSeconds = secs(spec.stepSeconds, ProgramSpec.MAX_RAMP_STEP_SECONDS),
            )
            is ProgramSpec.RandomMix -> spec.copy(
                name = name,
                modes = spec.modes.map(::mode).distinct().sorted(),
                minSeconds = secs(spec.minSeconds, ProgramSpec.MAX_RANDOM_SECONDS),
                maxSeconds = secs(spec.maxSeconds, ProgramSpec.MAX_RANDOM_SECONDS),
                totalMinutes = if (spec.totalMinutes == 0) 0 else ceil(spec.totalMinutes * pace.factor).toInt().coerceIn(1, RunPlan.MAX_MINUTES),
            )
            is ProgramSpec.Limited -> spec.copy(program = tune(spec.program, strength, pace), name = name)
            is ProgramSpec.Timer -> spec
            is ProgramSpec.Live -> spec
        }
    }
}

package com.example.bleremote.core

/** A ready-made program for a common scenario. */
data class Scene(val id: String, val title: String, val description: String, val spec: ProgramSpec)

/** Built-in scenes. They start with one tap and can be copied into editable programs. */
object Scenes {

    val all: List<Scene> = listOf(
        Scene(
            "warm_up", "Warm-up", "Starts gentle and settles in the middle.",
            ProgramSpec.Ramp("Warm-up", fromMode = 1, toMode = 5, stepSeconds = 45, ending = RampEnding.HOLD),
        ),
        Scene(
            "build_up", "Build-up", "Climbs step by step to the top and stays there.",
            ProgramSpec.Ramp("Build-up", fromMode = 1, toMode = 9, stepSeconds = 30, ending = RampEnding.HOLD),
        ),
        Scene(
            "waves", "Waves", "Rises and falls again and again.",
            ProgramSpec.Ramp("Waves", 2, 8, stepSeconds = 15, andBack = true, ending = RampEnding.REPEAT),
        ),
        Scene(
            "pulses", "Pulses", "Short strong bursts with gentle gaps.",
            ProgramSpec.Custom("Pulses", listOf(SeqStep(7, 10), SeqStep(2, 5)), repeat = 0),
        ),
        Scene(
            "tease", "Stop & go", "Builds, pauses, and builds again higher.",
            ProgramSpec.Custom(
                "Stop & go",
                listOf(SeqStep(3, 20), SeqStep(0, 10), SeqStep(6, 15), SeqStep(0, 10), SeqStep(8, 10), SeqStep(0, 15)),
                repeat = 0,
            ),
        ),
        Scene(
            "steady", "Slow & steady", "Ten calm minutes in the low middle.",
            ProgramSpec.Custom("Slow & steady", listOf(SeqStep(4, 300), SeqStep(5, 300)), repeat = 1),
        ),
        Scene(
            "surprise", "Surprise", "Random modes every 5 to 30 seconds.",
            ProgramSpec.RandomMix("Surprise", minSeconds = 5, maxSeconds = 30),
        ),
        Scene(
            "short", "Quick three", "Three minutes: low, middle, high.",
            ProgramSpec.Custom("Quick three", listOf(SeqStep(3, 60), SeqStep(6, 60), SeqStep(9, 60)), repeat = 1),
        ),
        Scene(
            "cool_down", "Cool-down", "Steps down from strong to gentle, then stops.",
            ProgramSpec.Ramp("Cool-down", fromMode = 7, toMode = 1, stepSeconds = 30),
        ),
    )

    fun byId(id: String): Scene? = all.firstOrNull { it.id == id }
}

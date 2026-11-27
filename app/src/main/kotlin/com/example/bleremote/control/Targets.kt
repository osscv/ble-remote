package com.example.bleremote.control

import android.content.Context
import com.example.bleremote.core.Command
import com.example.bleremote.core.ProgramSpec
import com.example.bleremote.core.StartTarget
import com.example.bleremote.data.Prefs
import com.example.bleremote.data.ProgramStore

/** Resolves and labels [StartTarget]s (favourite, scheduled start). */
object Targets {

    fun resolve(context: Context, target: StartTarget): ProgramSpec? = when (target) {
        is StartTarget.Mode -> {
            val prefs = Prefs(context)
            ProgramSpec.Timer(Command.mode(target.mode).code, prefs.runMinutes, prefs.pauseMinutes)
        }
        is StartTarget.Program -> ProgramStore(context).get(target.presetId)?.spec
    }

    fun label(context: Context, target: StartTarget): String = when (target) {
        is StartTarget.Mode -> Prefs(context).modeNames.mode(target.mode)
        is StartTarget.Program -> ProgramStore(context).get(target.presetId)?.spec?.name ?: "(deleted program)"
    }

    /** All choices: Mode 1..9, then saved programs. */
    fun options(context: Context): List<Pair<StartTarget, String>> {
        val names = Prefs(context).modeNames
        val modes = (1..Command.MODE_COUNT).map { StartTarget.Mode(it) to names.mode(it) }
        val programs = ProgramStore(context).all().map { StartTarget.Program(it.id) to it.spec.name }
        return modes + programs
    }
}

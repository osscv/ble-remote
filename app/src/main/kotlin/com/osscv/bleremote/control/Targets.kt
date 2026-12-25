package com.osscv.bleremote.control

import android.content.Context
import com.osscv.bleremote.core.Command
import com.osscv.bleremote.core.ProgramSpec
import com.osscv.bleremote.core.Scenes
import com.osscv.bleremote.core.StartTarget
import com.osscv.bleremote.core.tr
import com.osscv.bleremote.data.Prefs
import com.osscv.bleremote.data.ProgramStore

/** Resolves and labels [StartTarget]s (favourite, scheduled start). */
object Targets {

    fun resolve(context: Context, target: StartTarget): ProgramSpec? = when (target) {
        is StartTarget.Mode -> {
            val prefs = Prefs(context)
            ProgramSpec.Timer(Command.mode(target.mode).code, prefs.runMinutes, prefs.pauseMinutes)
        }
        is StartTarget.Scene -> Scenes.byId(target.sceneId)?.spec
        is StartTarget.Program -> ProgramStore(context).get(target.presetId)?.spec
    }

    fun label(context: Context, target: StartTarget): String = when (target) {
        is StartTarget.Mode -> Prefs(context).modeNames.mode(target.mode)
        is StartTarget.Scene -> Scenes.byId(target.sceneId)?.title.orEmpty()
        is StartTarget.Program -> ProgramStore(context).get(target.presetId)?.spec?.name ?: tr("(deleted program)")
    }

    /** All choices: Mode 1..9, saved programs, then the ready-made scenes. */
    fun options(context: Context): List<Pair<StartTarget, String>> {
        val names = Prefs(context).modeNames
        val modes = (1..Command.MODE_COUNT).map { StartTarget.Mode(it) to names.mode(it) }
        val programs = ProgramStore(context).all().map { StartTarget.Program(it.id) to it.spec.name }
        return modes + programs + Scenes.all.map { StartTarget.Scene(it.id) to it.title }
    }
}

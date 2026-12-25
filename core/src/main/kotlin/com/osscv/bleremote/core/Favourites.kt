package com.osscv.bleremote.core

/** What the person put on Home to play with one tap, in their order. */
object Favourites {
    const val MAX = 12

    /** Puts [target] at the end, or takes it away if it is there. When full, nothing is added. */
    fun toggle(list: List<StartTarget>, target: StartTarget): List<StartTarget> = when {
        target in list -> list - target
        list.size >= MAX -> list
        else -> list + target
    }

    fun encode(list: List<StartTarget>): List<String> = list.map { it.encode() }

    /** Also for what comes from a file: unknown entries and doubles are left out. */
    fun decode(list: List<String>): List<StartTarget> = list.mapNotNull(StartTarget::decode).distinct().take(MAX)

    /** What a session with this title played, if it is a mode, a scene or one of the [programs]. */
    fun played(title: String, names: ModeNames, programs: List<Preset>): StartTarget? {
        val name = title.trim()
        if (name.isEmpty()) return null
        programs.firstOrNull { it.spec.name.equals(name, ignoreCase = true) }?.let { return StartTarget.Program(it.id) }
        Scenes.all.firstOrNull { it.title.equals(name, ignoreCase = true) }?.let { return StartTarget.Scene(it.id) }
        return (1..Command.MODE_COUNT).firstOrNull { names.mode(it).equals(name, ignoreCase = true) }?.let(StartTarget::Mode)
    }
}

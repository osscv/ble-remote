package com.example.bleremote.data

import android.content.Context
import com.example.bleremote.core.Preset
import com.example.bleremote.core.ProgramCodec
import com.example.bleremote.core.ProgramSpec
import java.util.UUID

/** Saved programs, kept as JSON in SharedPreferences. */
class ProgramStore(context: Context) {

    private val prefs = Prefs(context)

    fun all(): List<Preset> = ProgramCodec.decodePresets(prefs.presetsJson)

    fun get(id: String): Preset? = all().firstOrNull { it.id == id }

    /** Inserts or replaces; returns the saved preset. */
    fun save(id: String?, spec: ProgramSpec): Preset {
        val preset = Preset(id ?: UUID.randomUUID().toString(), spec)
        val list = all().toMutableList()
        val index = list.indexOfFirst { it.id == preset.id }
        if (index >= 0) list[index] = preset else list += preset
        prefs.presetsJson = ProgramCodec.encodePresets(list)
        return preset
    }

    fun delete(id: String) {
        prefs.presetsJson = ProgramCodec.encodePresets(all().filterNot { it.id == id })
    }
}

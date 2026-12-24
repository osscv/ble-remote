package com.osscv.bleremote.data

import android.content.Context
import com.osscv.bleremote.core.DataKind
import com.osscv.bleremote.core.Preset
import com.osscv.bleremote.core.ProgramCodec
import com.osscv.bleremote.core.ProgramSpec
import java.util.UUID

/** Saved programs, kept as JSON in SharedPreferences. */
class ProgramStore(private val context: Context) {

    private val prefs = Prefs(context)

    fun all(): List<Preset> = ProgramCodec.decodePresets(prefs.presetsJson)

    fun get(id: String): Preset? = all().firstOrNull { it.id == id }

    /** Inserts or replaces; returns the saved preset. */
    fun save(id: String?, spec: ProgramSpec): Preset {
        val preset = Preset(id ?: UUID.randomUUID().toString(), spec, System.currentTimeMillis())
        val list = all().toMutableList()
        val index = list.indexOfFirst { it.id == preset.id }
        if (index >= 0) list[index] = preset else list += preset
        replace(list)
        return preset
    }

    fun delete(id: String) {
        replace(all().filterNot { it.id == id })
        UserStore.get(context).forget(DataKind.PROGRAMS, listOf(id))
    }

    fun replace(all: List<Preset>) {
        prefs.presetsJson = ProgramCodec.encodePresets(all)
    }
}

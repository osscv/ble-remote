package com.osscv.bleremote.data

import android.content.Context
import com.osscv.bleremote.core.DataKind
import com.osscv.bleremote.core.RecordCodec
import com.osscv.bleremote.core.SessionRecord
import kotlinx.coroutines.flow.StateFlow

/** Past sessions, newest first. Main thread only. */
class RecordStore private constructor(private val context: Context) :
    FileStore<List<SessionRecord>>(context, "records.json", RecordCodec::decode, RecordCodec::encode) {

    val records: StateFlow<List<SessionRecord>> get() = flow

    /** Kept newest first, also when an older training is added later. */
    fun add(record: SessionRecord) = replace(listOf(record) + value)

    fun update(id: String, change: (SessionRecord) -> SessionRecord) {
        value = value.map { if (it.id == id) change(it).copy(changedAt = System.currentTimeMillis()) else it }
    }

    fun delete(id: String) {
        value = value.filterNot { it.id == id }
        UserStore.get(context).forget(DataKind.RECORDS, listOf(id))
    }

    fun replace(all: List<SessionRecord>) {
        value = all.sortedByDescending { it.startedAt }.take(MAX_RECORDS)
    }

    companion object {
        /** Several years, for the yearly report. */
        private const val MAX_RECORDS = 5_000

        @Volatile
        private var instance: RecordStore? = null

        /** After the language changed. */
        fun translate() = instance?.translate() ?: Unit

        fun get(context: Context): RecordStore =
            instance ?: synchronized(this) { instance ?: RecordStore(context.applicationContext).also { instance = it } }
    }
}

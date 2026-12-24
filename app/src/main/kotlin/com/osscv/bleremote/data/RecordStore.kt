package com.osscv.bleremote.data

import android.content.Context
import com.osscv.bleremote.core.RecordCodec
import com.osscv.bleremote.core.SessionRecord
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.concurrent.Executors

/** Past sessions, newest first, in a private file that is not backed up. Main thread only. */
class RecordStore private constructor(context: Context) {

    private val file = File(context.applicationContext.noBackupFilesDir, "records.json")
    private val writer = Executors.newSingleThreadExecutor()
    private val mutable = MutableStateFlow(load())

    val records: StateFlow<List<SessionRecord>> = mutable.asStateFlow()

    /** Kept newest first, also when an older training is added later. */
    fun add(record: SessionRecord) = save((listOf(record) + mutable.value).sortedByDescending { it.startedAt }.take(MAX_RECORDS))

    fun update(id: String, change: (SessionRecord) -> SessionRecord) = save(mutable.value.map { if (it.id == id) change(it) else it })

    fun delete(id: String) = save(mutable.value.filterNot { it.id == id })

    fun clear() = save(emptyList())

    private fun load(): List<SessionRecord> = runCatching { RecordCodec.decode(file.readText()) }.getOrDefault(emptyList())

    private fun save(list: List<SessionRecord>) {
        mutable.value = list
        writer.execute {
            // Written next to the old file and swapped in, so a crash cannot leave half a file.
            val temp = File(file.parentFile, file.name + ".new")
            runCatching {
                temp.writeText(RecordCodec.encode(list))
                if (!temp.renameTo(file)) temp.delete()
            }
        }
    }

    companion object {
        private const val MAX_RECORDS = 1_000

        @Volatile
        private var instance: RecordStore? = null

        fun get(context: Context): RecordStore =
            instance ?: synchronized(this) { instance ?: RecordStore(context).also { instance = it } }
    }
}

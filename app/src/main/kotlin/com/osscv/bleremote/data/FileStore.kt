package com.osscv.bleremote.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** One value kept in a private file that is not part of the phone's backups. Main thread only. */
open class FileStore<T>(context: Context, name: String, private val decode: (String?) -> T, private val encode: (T) -> String) {

    private val file = File(context.applicationContext.noBackupFilesDir, name)
    private val mutable = MutableStateFlow(decode(runCatching { file.readText() }.getOrNull()))

    val flow: StateFlow<T> = mutable.asStateFlow()

    var value: T
        get() = mutable.value
        set(value) {
            if (value == mutable.value) return
            mutable.value = value
            writer.execute {
                // Written next to the old file and swapped in, so a crash cannot leave half a file.
                val temp = File(file.parentFile, file.name + ".new")
                runCatching {
                    temp.writeText(encode(value))
                    if (!temp.renameTo(file)) temp.delete()
                }
            }
        }

    /** Reads the value anew: names of built-in things follow the language. Nothing is written. */
    fun translate() {
        mutable.value = decode(encode(mutable.value))
    }

    private companion object {
        val writer: ExecutorService = Executors.newSingleThreadExecutor()
    }
}

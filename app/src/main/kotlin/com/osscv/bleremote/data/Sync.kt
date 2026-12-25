package com.osscv.bleremote.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.annotation.StringRes
import com.osscv.bleremote.R
import com.osscv.bleremote.core.DataFile
import com.osscv.bleremote.core.DataKind
import com.osscv.bleremote.core.UserData
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Keeps several of the person's devices in step through one file they choose, in any
 * folder their devices share (a cloud drive's folder, a home server, a memory stick). The
 * app itself sends nothing anywhere: it reads and writes the file, locked with a password.
 */
object Sync {
    sealed interface Result {
        data object Done : Result
        data class Failed(@param:StringRes val reason: Int) : Result
    }

    private val lock = Mutex()

    fun isOn(context: Context) = Prefs(context).syncFile != null

    /** Starts using [uri]; the first [run] brings both sides together. */
    fun turnOn(context: Context, uri: Uri, password: String) {
        val rights = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching { context.contentResolver.takePersistableUriPermission(uri, rights) }
        SecretStore(context).write(SecretStore.SYNC_PASSWORD, password)
        Prefs(context).run {
            syncFile = uri.toString()
            syncedAt = 0
        }
    }

    /** The file stays where it is. */
    fun turnOff(context: Context) {
        val prefs = Prefs(context)
        prefs.syncFile?.let { saved ->
            val rights = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            runCatching { context.contentResolver.releasePersistableUriPermission(Uri.parse(saved), rights) }
        }
        prefs.syncFile = null
        prefs.syncedAt = 0
        SecretStore(context).write(SecretStore.SYNC_PASSWORD, null)
    }

    /** Reads the file, brings both sides together and writes the result back. Call on the main thread. */
    suspend fun run(context: Context): Result = lock.withLock {
        val app = context.applicationContext
        val prefs = Prefs(app)
        val uri = prefs.syncFile?.let(Uri::parse) ?: return Result.Failed(R.string.sync_off)
        val password = SecretStore(app).read(SecretStore.SYNC_PASSWORD) ?: return Result.Failed(R.string.sync_password_gone)
        val bytes = try {
            withContext(Dispatchers.IO) { app.contentResolver.openInputStream(uri)?.use { it.readBytes() } }
        } catch (_: Exception) {
            null
        } ?: return Result.Failed(R.string.sync_no_file)
        val theirs = if (bytes.isEmpty()) {
            UserData()
        } else {
            when (val opened = withContext(Dispatchers.Default) { DataFile.read(bytes, password) }) {
                is DataFile.Opened.Data -> opened.data
                DataFile.Opened.WrongPassword, DataFile.Opened.NeedsPassword -> return Result.Failed(R.string.data_wrong_password)
                DataFile.Opened.NotOurs -> return Result.Failed(R.string.data_not_ours)
            }
        }
        val store = UserStore.get(app)
        val both = UserData.synced(store.snapshot(), theirs)
        store.apply(both)
        // Where someone was stays on the phone, also with a password on the file.
        val out = both.only(DataKind.usual)
        // Nothing new for the file: leave it alone, so a cloud drive has nothing to upload.
        if (bytes.isEmpty() || out.copy(savedAt = 0) != UserData.merge(theirs, theirs).copy(savedAt = 0)) {
            val written = withContext(Dispatchers.IO) {
                runCatching {
                    val locked = DataFile.write(out, password)
                    checkNotNull(app.contentResolver.openOutputStream(uri, "wt")).use { it.write(locked) }
                }.isSuccess
            }
            if (!written) return Result.Failed(R.string.sync_cannot_write)
        }
        prefs.syncedAt = System.currentTimeMillis()
        Result.Done
    }
}

package com.osscv.bleremote.ai

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import android.os.Process
import android.os.storage.StorageManager
import android.provider.OpenableColumns
import androidx.annotation.WorkerThread
import com.osscv.bleremote.R
import com.osscv.bleremote.core.InstalledModel
import com.osscv.bleremote.core.ModelCatalog
import com.osscv.bleremote.core.ModelFormat
import com.osscv.bleremote.core.ModelJob
import com.osscv.bleremote.core.ModelOption
import com.osscv.bleremote.core.ModelShelf
import com.osscv.bleremote.core.tr
import com.osscv.bleremote.data.Prefs
import java.io.File

/** The model files on this phone: private to the app and kept out of backups. */
object ModelFiles {
    /** Up to version 1.0.9 there was one model, always in this file. */
    private const val OLD_FILE = "assistant-model.task"

    val is64Bit: Boolean get() = Process.is64Bit()

    private fun folder(context: Context) = File(context.noBackupFilesDir, "models").apply { mkdirs() }

    fun file(context: Context, model: InstalledModel) = File(folder(context), model.file)

    /** Where a download is collected before it is checked. */
    fun partFile(context: Context) = File(context.noBackupFilesDir, "$OLD_FILE.part")

    fun installed(context: Context): List<InstalledModel> {
        val prefs = Prefs(context)
        adoptOldFile(context, prefs)
        return ModelShelf.decode(prefs.aiModels).filter { file(context, it).exists() }
    }

    /** The model that does [job], or null when there is none on this phone. [loaded] is in memory already. */
    fun forJob(context: Context, job: ModelJob, loaded: InstalledModel? = null): InstalledModel? =
        ModelShelf.pick(job, installed(context), Prefs(context).modelFor(job), loaded)

    private fun adoptOldFile(context: Context, prefs: Prefs) {
        val old = File(context.noBackupFilesDir, OLD_FILE)
        val name = prefs.oldAiModelName
        if (name == null || !old.exists()) return
        val option = ModelCatalog.all.firstOrNull { it.title == name }
        val model = InstalledModel(option?.id ?: "own-first", name, option?.fileName ?: "own-first.task", old.length())
        if (old.renameTo(file(context, model))) {
            prefs.aiModels = ModelShelf.encode(ModelShelf.decode(prefs.aiModels) + model)
            prefs.oldAiModelName = null
        }
    }

    /**
     * Moves the finished [part] into place and checks that it loads; on failure it is
     * removed again and the reason thrown. Replaces an earlier copy of the same model.
     */
    @WorkerThread
    fun install(context: Context, part: File, option: ModelOption): InstalledModel =
        install(context, part, InstalledModel(option.id, option.title, option.fileName, option.sizeBytes, option.thinks))

    @WorkerThread
    private fun install(context: Context, part: File, model: InstalledModel): InstalledModel {
        val target = file(context, model)
        target.delete()
        check(part.renameTo(target)) { context.getString(R.string.ai_dl_cannot_store) }
        try {
            LocalAi(context, model).use { it.verify() }
        } catch (e: Exception) {
            target.delete()
            throw e
        }
        val prefs = Prefs(context)
        prefs.aiModels = ModelShelf.encode(installed(context).filterNot { it.id == model.id } + model)
        return model
    }

    /** Copies a model the person picked into the app. Reports progress in bytes. */
    @WorkerThread
    fun import(context: Context, uri: Uri, onProgress: (Long, Long) -> Unit, onChecking: () -> Unit): InstalledModel {
        val resolver = context.contentResolver
        var name = "model"
        var size = -1L
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                name = c.getString(0) ?: name
                size = if (c.isNull(1)) -1 else c.getLong(1)
            }
        }
        if (name.endsWith(".gguf", ignoreCase = true)) error(context.getString(R.string.ai_gguf))
        val format = checkNotNull(ModelFormat.of(name)) { context.getString(R.string.ai_wrong_file) }
        val id = "own-" + Integer.toHexString((name + size).hashCode())
        val temp = File(folder(context), "$id.part")
        try {
            resolver.openInputStream(uri).use { input ->
                checkNotNull(input) { tr("Cannot open the file") }
                temp.outputStream().use { output ->
                    val buffer = ByteArray(1 shl 20)
                    var copied = 0L
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        copied += n
                        onProgress(copied, size)
                    }
                }
            }
            onChecking()
            val thinks = Regex("(?i)deepseek-r1|thinking|reason|qwq").containsMatchIn(name)
            val title = name.substringBeforeLast('.').take(60)
            return install(context, temp, InstalledModel(id, title, "$id.${format.extension}", temp.length(), thinks))
        } finally {
            temp.delete()
        }
    }

    fun remove(context: Context, model: InstalledModel) {
        file(context, model).delete()
        val prefs = Prefs(context)
        prefs.aiModels = ModelShelf.encode(installed(context).filterNot { it.id == model.id })
        for (job in ModelJob.entries) if (prefs.modelFor(job) == model.id) prefs.setModelFor(job, null)
    }

    /** Bytes the app may still use for models, including cache space the system can free. */
    fun freeBytes(context: Context): Long {
        val dir = context.noBackupFilesDir
        return try {
            val storage = context.getSystemService(StorageManager::class.java)
            storage.getAllocatableBytes(storage.getUuidForPath(dir))
        } catch (_: Exception) {
            dir.usableSpace
        }
    }

    /** The phone's memory in GB, rounded up to what is printed on the box. */
    fun memoryGb(context: Context): Int {
        val info = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java)?.getMemoryInfo(info) ?: return 0
        return Math.ceil(info.totalMem / 1e9).toInt()
    }
}

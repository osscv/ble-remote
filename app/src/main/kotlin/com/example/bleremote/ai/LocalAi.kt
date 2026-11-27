@file:Suppress("DEPRECATION") // MediaPipe LLM Inference; its successor (LiteRT-LM) needs a newer Kotlin toolchain.

package com.example.bleremote.ai

import android.content.Context
import android.net.Uri
import android.os.storage.StorageManager
import android.provider.OpenableColumns
import androidx.annotation.WorkerThread
import com.example.bleremote.data.Prefs
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import com.google.mediapipe.tasks.genai.llminference.LlmInferenceSession
import java.io.Closeable
import java.io.File

/**
 * Runs a language model file that the user imported, entirely on the phone (MediaPipe
 * LLM Inference). The app has no internet permission; the model is never downloaded by
 * the app. All calls are blocking and must run off the main thread.
 */
class LocalAi(private val context: Context) : Closeable {

    private var engine: LlmInference? = null

    @WorkerThread
    fun generate(prompt: String): String {
        val llm = engine ?: load().also { engine = it }
        val options = LlmInferenceSession.LlmInferenceSessionOptions.builder()
            .setTemperature(TEMPERATURE)
            .setTopK(TOP_K)
            .build()
        LlmInferenceSession.createFromOptions(llm, options).use { session ->
            session.addQueryChunk(prompt)
            return session.generateResponse()
        }
    }

    /** Loads the model to check that it works. Throws with a reason if it does not. */
    @WorkerThread
    fun verify() {
        if (engine == null) engine = load()
    }

    private fun load(): LlmInference {
        val file = modelFile(context)
        check(file.exists()) { "No model file" }
        val options = LlmInference.LlmInferenceOptions.builder()
            .setModelPath(file.absolutePath)
            .setMaxTokens(MAX_TOKENS)
            .build()
        return LlmInference.createFromOptions(context, options)
    }

    override fun close() {
        engine?.close()
        engine = null
    }

    companion object {
        private const val MAX_TOKENS = 1024
        private const val TEMPERATURE = 0.2f
        private const val TOP_K = 20

        /** Where the imported model lives: private, excluded from backups. */
        fun modelFile(context: Context) = File(context.noBackupFilesDir, "assistant-model.task")

        fun isInstalled(context: Context) = modelFile(context).exists() && Prefs(context).aiModelName != null

        /** Copies a model the user picked into private storage. Reports progress in bytes. */
        @WorkerThread
        fun import(context: Context, uri: Uri, onProgress: (Long, Long) -> Unit): String {
            val resolver = context.contentResolver
            var name = "model"
            var size = -1L
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    name = c.getString(0) ?: name
                    size = if (c.isNull(1)) -1 else c.getLong(1)
                }
            }
            val target = modelFile(context)
            val temp = File(target.parentFile, target.name + ".part")
            resolver.openInputStream(uri).use { input ->
                checkNotNull(input) { "Cannot open the file" }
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
            target.delete()
            check(temp.renameTo(target)) { "Cannot store the model" }
            return name
        }

        /** Bytes the app may still use for the model, including cache space the system can free. */
        fun freeBytes(context: Context): Long {
            val dir = context.noBackupFilesDir
            return try {
                val storage = context.getSystemService(StorageManager::class.java)
                storage.getAllocatableBytes(storage.getUuidForPath(dir))
            } catch (_: Exception) {
                dir.usableSpace
            }
        }

        fun remove(context: Context) {
            modelFile(context).delete()
            Prefs(context).aiModelName = null
        }
    }
}

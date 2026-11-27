package com.example.bleremote.ai

import android.content.Context
import androidx.annotation.WorkerThread
import com.example.bleremote.core.AssistantPrompt
import com.example.bleremote.core.ModeNames
import com.example.bleremote.core.ProgramSpec
import com.example.bleremote.core.ProgramText
import java.io.Closeable

/**
 * Turns a description into a program: with the on-device model if one is installed,
 * otherwise (or if its answer cannot be used) with the built-in rules. The result is
 * only a proposal; nothing runs until the user starts it.
 */
class Assistant(private val context: Context) : Closeable {

    enum class Engine { AI, RULES, AI_FELL_BACK }

    data class Result(val spec: ProgramSpec?, val engine: Engine, val error: String? = null)

    private val ai = LocalAi(context)

    val hasModel: Boolean get() = LocalAi.isInstalled(context)

    @WorkerThread
    @Synchronized
    fun build(request: String, names: ModeNames): Result {
        val name = ProgramText.titleFrom(request)
        if (hasModel) {
            val aiError = try {
                val answer = ai.generate(AssistantPrompt.build(request, names))
                AssistantPrompt.parseAnswer(answer, names, name)?.let { return Result(it, Engine.AI) }
                null
            } catch (e: Exception) {
                e.message ?: e.javaClass.simpleName
            } catch (e: OutOfMemoryError) {
                "Not enough memory for the model"
            }
            val rules = ProgramText.parse(request, names, name)
            return Result(rules, Engine.AI_FELL_BACK, aiError)
        }
        return Result(ProgramText.parse(request, names, name), Engine.RULES)
    }

    @Synchronized
    override fun close() = ai.close()
}

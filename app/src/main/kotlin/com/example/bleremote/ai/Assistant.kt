package com.example.bleremote.ai

import android.content.Context
import androidx.annotation.WorkerThread
import com.example.bleremote.core.AssistantPrompt
import com.example.bleremote.core.GenStyle
import com.example.bleremote.core.ModeNames
import com.example.bleremote.core.ProgramSpec
import com.example.bleremote.core.ProgramText
import com.example.bleremote.core.SceneGenerator
import java.io.Closeable
import kotlin.random.Random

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

    /**
     * [varied] asks the model for a less predictable answer (a new seed and a higher
     * temperature), for "Another version".
     */
    @WorkerThread
    @Synchronized
    fun build(request: String, names: ModeNames, varied: Boolean = false): Result {
        val name = ProgramText.titleFrom(request)
        if (hasModel) {
            val aiError = try {
                val sampling = if (varied) LocalAi.Sampling.VARIED else LocalAi.Sampling.PRECISE
                val answer = ai.generate(AssistantPrompt.build(request, names), sampling)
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

    /**
     * A new scene of exactly [minutes]. With [useAi] and a model installed, the model
     * writes it (more creative the higher [variety]); otherwise, or if its answer cannot
     * be used, the built-in generator does, from [seed].
     */
    @WorkerThread
    @Synchronized
    fun scene(style: GenStyle, minutes: Int, variety: Float, seed: Long, useAi: Boolean, names: ModeNames): Result {
        val fallback = SceneGenerator.generate(style, minutes, variety, seed)
        if (!useAi || !hasModel) return Result(fallback, Engine.RULES)
        val error = try {
            val random = Random(seed)
            val inspiration = INSPIRATION.shuffled(random).take(2).joinToString(" and ")
            val prompt = AssistantPrompt.scene(style, minutes, variety, inspiration, names)
            val answer = ai.generate(prompt, LocalAi.Sampling.creative(variety).copy(seed = random.nextInt()))
            AssistantPrompt.parseScene(answer, minutes, fallback.name, names)?.let { return Result(it, Engine.AI) }
            null
        } catch (e: Exception) {
            e.message ?: e.javaClass.simpleName
        } catch (_: OutOfMemoryError) {
            "Not enough memory for the model"
        }
        return Result(fallback, Engine.AI_FELL_BACK, error)
    }

    @Synchronized
    override fun close() = ai.close()

    private companion object {
        /** Neutral images that nudge each request somewhere new. */
        val INSPIRATION = listOf(
            "ocean waves", "a thunderstorm", "a heartbeat", "city lights", "a mountain path", "falling rain",
            "a campfire", "the northern lights", "a train journey", "wind in the trees", "a drum circle",
            "a sunrise", "a river", "fireworks", "a slow dance", "a summer night", "a waterfall", "a carousel",
            "deep space", "a jazz club", "a desert wind", "rolling hills", "a pulse of neon", "the tide",
        )
    }
}

package com.osscv.bleremote.ai

import android.content.Context
import androidx.annotation.WorkerThread
import com.osscv.bleremote.core.AssistantAction
import com.osscv.bleremote.core.AssistantPrompt
import com.osscv.bleremote.core.Clarifier
import com.osscv.bleremote.core.GenStyle
import com.osscv.bleremote.core.GuidePrompt
import com.osscv.bleremote.core.ModeNames
import com.osscv.bleremote.core.ProgramLength
import com.osscv.bleremote.core.ProgramSpec
import com.osscv.bleremote.core.ProgramText
import com.osscv.bleremote.core.SceneGenerator
import java.io.Closeable
import kotlin.random.Random

/**
 * The thinking behind the Assistant tab, Create and the guide: with an AI (the model on
 * this phone, or a service with the person's own key) if one is set up, otherwise, or if
 * its answer cannot be used, with the built-in rules. Results are only proposals; nothing
 * runs until the person starts it.
 */
class Assistant(private val context: Context) : Closeable {

    enum class Engine { AI, RULES, AI_FELL_BACK }

    data class Result(val spec: ProgramSpec?, val engine: Engine, val error: String? = null)

    private var brain: Brain? = null
    private val ai: Brain
        get() = brain ?: checkNotNull(AiSetup.brain(context)) { "No AI is set up" }.also { brain = it }

    val hasModel: Boolean get() = AiSetup.ready(context)

    /** Loads an on-device model ahead of time, so the first answer comes sooner. */
    @WorkerThread
    @Synchronized
    fun warmUp() {
        if (AiSetup.kind(context) == AiSetup.Kind.ON_DEVICE) runCatching { (ai as? LocalAi)?.verify() }
    }

    /** What a free request is: something to do in the app, a program to build, or just talk. Null without AI. */
    @WorkerThread
    @Synchronized
    fun route(request: String, names: ModeNames, titles: List<String>): AssistantAction.Companion.Routed? {
        if (!hasModel) return null
        return try {
            AssistantAction.readRoute(ai.generate(AssistantAction.routePrompt(request, titles), LocalAi.Sampling.PRECISE), names, titles)
        } catch (_: Exception) {
            null
        } catch (_: OutOfMemoryError) {
            null
        }
    }

    /**
     * [varied] asks the model for a less predictable answer (a new seed and a higher
     * temperature), for "Another version". [facts] are the answers to the questions asked
     * about a vague description: the model gets them as extra details, and without a
     * model the program is built from them directly, at the chosen length.
     */
    @WorkerThread
    @Synchronized
    fun build(request: String, names: ModeNames, varied: Boolean = false, facts: Clarifier.Facts? = null): Result {
        val name = ProgramText.titleFrom(request)
        val details = facts?.let(Clarifier::details)?.takeIf { it.isNotEmpty() }
        val prompt = if (details != null) "${request.trim().trimEnd('.')}. Details: $details" else request
        val rules = { facts?.let { Clarifier.build(it, name) } ?: ProgramText.parse(request, names, name) }
        if (hasModel) {
            val aiError = try {
                val sampling = if (varied) LocalAi.Sampling.VARIED else LocalAi.Sampling.PRECISE
                val answer = ai.generate(AssistantPrompt.build(prompt, names), sampling)
                AssistantPrompt.parseAnswer(answer, names, name)?.let { spec ->
                    val length = facts?.lengthSeconds?.takeIf { it > 0 }
                    return Result(if (length != null) ProgramLength.fit(spec, length) else spec, Engine.AI)
                }
                null
            } catch (e: Exception) {
                e.message ?: e.javaClass.simpleName
            } catch (e: OutOfMemoryError) {
                "Not enough memory for the model"
            }
            return Result(rules(), Engine.AI_FELL_BACK, aiError)
        }
        return Result(rules(), Engine.RULES)
    }

    data class GuideResult(val reply: GuidePrompt.Reply?, val error: String? = null)

    /** Lets the model decide the guide's next step; a null reply means use the rules. */
    @WorkerThread
    @Synchronized
    fun guide(state: GuidePrompt.State, event: String): GuideResult {
        if (!hasModel) return GuideResult(null)
        return try {
            val answer = ai.generate(GuidePrompt.build(state, event), LocalAi.Sampling.CONVERSATIONAL)
            GuideResult(GuidePrompt.parse(answer), null)
        } catch (e: Exception) {
            GuideResult(null, e.message ?: e.javaClass.simpleName)
        } catch (_: OutOfMemoryError) {
            GuideResult(null, "Not enough memory for the model")
        }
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
    override fun close() {
        brain?.close()
        brain = null
    }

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

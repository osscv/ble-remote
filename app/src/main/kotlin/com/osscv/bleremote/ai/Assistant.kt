package com.osscv.bleremote.ai

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.annotation.WorkerThread
import com.osscv.bleremote.core.AiCall
import com.osscv.bleremote.core.AiPlace
import com.osscv.bleremote.core.AssistantAction
import com.osscv.bleremote.core.AssistantPrompt
import com.osscv.bleremote.core.ChatLine
import com.osscv.bleremote.core.ChatPrompt
import com.osscv.bleremote.core.Clarifier
import com.osscv.bleremote.core.GenStyle
import com.osscv.bleremote.core.GuidePrompt
import com.osscv.bleremote.core.ModeNames
import com.osscv.bleremote.core.ModelJob
import com.osscv.bleremote.core.Persona
import com.osscv.bleremote.core.ProgramLength
import com.osscv.bleremote.core.ProgramSpec
import com.osscv.bleremote.core.ProgramText
import com.osscv.bleremote.core.Rule
import com.osscv.bleremote.core.RuleBook
import com.osscv.bleremote.core.SceneGenerator
import com.osscv.bleremote.core.SessionBrief
import com.osscv.bleremote.core.Skill
import com.osscv.bleremote.core.capped
import com.osscv.bleremote.core.tr
import com.osscv.bleremote.data.UserStore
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
    private val calls = mutableListOf<AiCall>()

    val hasModel: Boolean get() = AiSetup.ready(context)

    /**
     * The AI for [job]. Of several models on the phone only one is kept in memory, and a
     * different one is only loaded when it is chosen for the job or clearly better at it.
     */
    private fun brain(job: ModelJob): Brain {
        val place = checkNotNull(AiSetup.place(context)) { tr("No AI is set up") }
        val now = brain
        if (place != AiPlace.PHONE) {
            if (now != null && now.place == place) return now
            now?.close()
            val config = checkNotNull(if (place == AiPlace.COMPUTER) AiSetup.computerConfig(context) else AiSetup.cloudConfig(context)) { tr("No AI is set up") }
            return CloudAi(config).also { brain = it }
        }
        val loaded = (now as? LocalAi)?.model
        val model = checkNotNull(ModelFiles.forJob(context, job, loaded)) { tr("No AI is set up") }
        if (loaded == model) return now
        now?.close()
        brain = null
        return LocalAi(context, model).also { brain = it }
    }

    /** Asks the AI and counts what it used. */
    private fun ask(job: ModelJob, sampling: LocalAi.Sampling, prompt: (short: Boolean) -> String): String {
        val ai = brain(job)
        val answer = ai.generate(prompt(ai.small), sampling)
        val call = AiCall(System.currentTimeMillis(), ai.name, ai.place, job, answer.tokensIn, answer.tokensOut, answer.millis, answer.speed, answer.estimated)
        calls += call
        main.post { UserStore.get(context).count(call) }
        return answer.text
    }

    /** Tokens, time and speed of everything asked since the last call of this, as one line; null when no AI was asked. */
    @Synchronized
    fun takeStats(): String? {
        val done = calls.toList().also { calls.clear() }
        if (done.isEmpty()) return null
        val decode = done.sumOf { if (it.speed > 0) (it.tokensOut * 1000.0 / it.speed) else 0.0 }
        return AiCall(
            at = done.last().at, model = done.last().model, place = done.last().place, job = done.last().job,
            tokensIn = done.sumOf { it.tokensIn }, tokensOut = done.sumOf { it.tokensOut }, millis = done.sumOf { it.millis },
            measuredSpeed = if (decode > 0) (done.sumOf { it.tokensOut } * 1000.0 / decode).toFloat() else 0f,
            estimated = done.any { it.estimated },
        ).line()
    }

    /** Loads an on-device model ahead of time, so the first answer comes sooner. */
    @WorkerThread
    @Synchronized
    fun warmUp(job: ModelJob) {
        if (AiSetup.place(context) == AiPlace.PHONE) runCatching { (brain(job) as? LocalAi)?.verify() }
    }

    /** What a free request is: something to do in the app, a program to build, or just talk. Null without AI. */
    @WorkerThread
    @Synchronized
    fun route(request: String, names: ModeNames, titles: List<String>): AssistantAction.Companion.Routed? {
        if (!hasModel) return null
        return try {
            AssistantAction.readRoute(ask(ModelJob.UNDERSTAND, LocalAi.Sampling.PRECISE) { AssistantAction.routePrompt(request, titles) }, names, titles)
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
    fun build(request: String, names: ModeNames, varied: Boolean = false, facts: Clarifier.Facts? = null, rules: List<Rule> = emptyList()): Result {
        val limits = RuleBook.limits(rules)
        val name = ProgramText.titleFrom(request)
        val details = facts?.let(Clarifier::details)?.takeIf { it.isNotEmpty() }
        val prompt = if (details != null) "${request.trim().trimEnd('.')}. Details: $details" else request
        val byRules = { (facts?.let { Clarifier.build(it, name) } ?: ProgramText.parse(request, names, name))?.let(limits::apply) }
        if (hasModel) {
            val aiError = try {
                val sampling = if (varied) LocalAi.Sampling.VARIED else LocalAi.Sampling.PRECISE
                val answer = ask(ModelJob.CREATE, sampling) { AssistantPrompt.build(prompt + limits.points(names).takeIf { it.isNotEmpty() }?.joinToString(", ", ". Important: ").orEmpty(), names) }
                AssistantPrompt.parseAnswer(answer, names, name)?.let { spec ->
                    val length = facts?.lengthSeconds?.takeIf { it > 0 }
                    val fitted = if (length != null) ProgramLength.fit(spec, length) else spec
                    // A limit said in words holds, whatever the model made of it.
                    return Result(limits.apply(SessionBrief.ceiling(request)?.let(fitted::capped) ?: fitted), Engine.AI)
                }
                null
            } catch (e: Exception) {
                e.message ?: e.javaClass.simpleName
            } catch (e: OutOfMemoryError) {
                tr("Not enough memory for the model")
            }
            return Result(byRules(), Engine.AI_FELL_BACK, aiError)
        }
        return Result(byRules(), Engine.RULES)
    }

    /** Plain talk with a character; null when there is no AI or it had nothing to say. */
    @WorkerThread
    @Synchronized
    fun chat(who: Persona, about: String?, facts: String?, lines: List<ChatLine>, said: String, skills: List<Skill> = emptyList(), rules: List<Rule> = emptyList()): String? {
        if (!hasModel) return null
        return try {
            ChatPrompt.clean(ask(ModelJob.TALK, LocalAi.Sampling.CONVERSATIONAL) { short -> ChatPrompt.build(who, about, facts, lines, said, short, skills, rules) }, who)
        } catch (_: Exception) {
            null
        } catch (_: OutOfMemoryError) {
            null
        }
    }

    data class GuideResult(val reply: GuidePrompt.Reply?, val error: String? = null)

    /** Lets the model decide the guide's next step; a null reply means use the rules. */
    @WorkerThread
    @Synchronized
    fun guide(state: GuidePrompt.State, event: String): GuideResult {
        if (!hasModel) return GuideResult(null)
        return try {
            val answer = ask(ModelJob.TALK, LocalAi.Sampling.CONVERSATIONAL) { short -> GuidePrompt.build(state, event, short) }
            GuideResult(GuidePrompt.parse(answer), null)
        } catch (e: Exception) {
            GuideResult(null, e.message ?: e.javaClass.simpleName)
        } catch (_: OutOfMemoryError) {
            GuideResult(null, tr("Not enough memory for the model"))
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
            val answer = ask(ModelJob.CREATE, LocalAi.Sampling.creative(variety).copy(seed = random.nextInt())) {
                AssistantPrompt.scene(style, minutes, variety, inspiration, names)
            }
            AssistantPrompt.parseScene(answer, minutes, fallback.name, names)?.let { return Result(it, Engine.AI) }
            null
        } catch (e: Exception) {
            e.message ?: e.javaClass.simpleName
        } catch (_: OutOfMemoryError) {
            tr("Not enough memory for the model")
        }
        return Result(fallback, Engine.AI_FELL_BACK, error)
    }

    @Synchronized
    override fun close() {
        brain?.close()
        brain = null
    }

    private companion object {
        val main = Handler(Looper.getMainLooper())

        /** Neutral images that nudge each request somewhere new. */
        val INSPIRATION = listOf(
            "ocean waves", "a thunderstorm", "a heartbeat", "city lights", "a mountain path", "falling rain",
            "a campfire", "the northern lights", "a train journey", "wind in the trees", "a drum circle",
            "a sunrise", "a river", "fireworks", "a slow dance", "a summer night", "a waterfall", "a carousel",
            "deep space", "a jazz club", "a desert wind", "rolling hills", "a pulse of neon", "the tide",
        )
    }
}

@file:Suppress("DEPRECATION") // MediaPipe LLM Inference still runs the .task files.

package com.osscv.bleremote.ai

import android.content.Context
import android.os.SystemClock
import androidx.annotation.WorkerThread
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.ExperimentalApi
import com.google.ai.edge.litertlm.ExperimentalFlags
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import com.google.mediapipe.tasks.genai.llminference.LlmInferenceSession
import com.osscv.bleremote.core.AiPlace
import com.osscv.bleremote.core.InstalledModel
import com.osscv.bleremote.core.ModelFormat
import com.osscv.bleremote.core.ModelText
import com.osscv.bleremote.core.tr
import java.io.Closeable
import java.io.File
import kotlin.random.Random

/**
 * Runs a language model file entirely on the phone. The file is downloaded or imported by
 * the person (see [ModelFiles]); prompts and answers never leave the phone. All calls are
 * blocking and must run off the main thread.
 */
class LocalAi(private val context: Context, val model: InstalledModel) : Brain {

    override val name: String get() = model.title
    override val place: AiPlace get() = AiPlace.PHONE
    /** The .task files hold little more than a thousand tokens, question and answer together. */
    override val small: Boolean get() = ModelFormat.of(model.file) == ModelFormat.TASK && !model.thinks

    /** How the model picks words: higher temperature and wider choices give less predictable answers. */
    data class Sampling(
        val temperature: Float = 0.2f,
        val topK: Int = 20,
        val topP: Float = 1f,
        /** Null picks a new seed every time, so the same prompt gives different answers. */
        val seed: Int? = null,
    ) {
        companion object {
            /** Steady answers, for turning a description into a program. */
            val PRECISE = Sampling()

            /** For the guide: natural, a little varied, still following the format. */
            val CONVERSATIONAL = Sampling(temperature = 0.7f, topK = 40, topP = 0.95f)

            /** For "another version": noticeably different from the last answer. */
            val VARIED = Sampling(temperature = 0.9f, topK = 64, topP = 0.95f)

            /** For new scenes: 0 (calm) → 1 (wild) maps to temperature 0.5 → 1.3. */
            fun creative(variety: Float) = Sampling(
                temperature = 0.5f + 0.8f * variety.coerceIn(0f, 1f),
                topK = 40 + (60 * variety.coerceIn(0f, 1f)).toInt(),
                topP = 0.95f,
            )
        }
    }

    /** One of the two engines that run model files. */
    private interface Runner : Closeable {
        fun generate(prompt: String, sampling: Sampling): Answer
    }

    private var runner: Runner? = null

    @WorkerThread
    override fun generate(prompt: String, sampling: Sampling): Answer {
        val engine = runner ?: load().also { runner = it }
        val answer = engine.generate(prompt, sampling)
        return answer.copy(text = ModelText.answer(answer.text))
    }

    /** Loads the model to check that it works. Throws with a reason if it does not. */
    @WorkerThread
    fun verify() {
        if (runner == null) runner = load()
    }

    private fun load(): Runner {
        val file = ModelFiles.file(context, model)
        check(file.exists()) { tr("No model file") }
        return try {
            when (ModelFormat.of(model.file)) {
                ModelFormat.LITERTLM -> LiteRtRunner(context, file, model.thinks)
                else -> TaskRunner(context, file, model.thinks)
            }
        } catch (e: LinkageError) {
            throw IllegalStateException(tr("This kind of model does not run on this phone"), e)
        }
    }

    override fun close() {
        runner?.close()
        runner = null
    }

    /** MediaPipe, for .task files. */
    private class TaskRunner(context: Context, file: File, thinks: Boolean) : Runner {
        private val llm: LlmInference = LlmInference.createFromOptions(
            context,
            LlmInference.LlmInferenceOptions.builder()
                .setModelPath(file.absolutePath)
                .setMaxTokens(if (thinks) THINKING_TOKENS else TASK_TOKENS)
                .build(),
        )

        override fun generate(prompt: String, sampling: Sampling): Answer {
            val options = LlmInferenceSession.LlmInferenceSessionOptions.builder()
                .setTemperature(sampling.temperature)
                .setTopK(sampling.topK)
                .setTopP(sampling.topP)
                .setRandomSeed(sampling.seed ?: Random.nextInt())
                .build()
            return LlmInferenceSession.createFromOptions(llm, options).use { session ->
                val tokensIn = session.sizeInTokens(prompt)
                session.addQueryChunk(prompt)
                val started = SystemClock.elapsedRealtime()
                val text = session.generateResponse()
                Answer(text, tokensIn, session.sizeInTokens(text), SystemClock.elapsedRealtime() - started)
            }
        }

        override fun close() = llm.close()
    }

    /** LiteRT-LM, for .litertlm files. */
    @OptIn(ExperimentalApi::class)
    private class LiteRtRunner(context: Context, file: File, private val thinks: Boolean) : Runner {
        private val engine = Engine(
            EngineConfig(
                modelPath = file.absolutePath,
                backend = Backend.CPU(),
                maxNumTokens = if (thinks) THINKING_TOKENS else CHAT_TOKENS,
                cacheDir = context.cacheDir.absolutePath,
            ),
        ).also {
            // Counts tokens and measures the speed of every answer.
            ExperimentalFlags.enableBenchmark = true
            it.initialize()
        }

        override fun generate(prompt: String, sampling: Sampling): Answer {
            val config = ConversationConfig(
                samplerConfig = SamplerConfig(
                    topK = sampling.topK,
                    topP = sampling.topP.toDouble(),
                    temperature = sampling.temperature.toDouble(),
                    seed = sampling.seed ?: Random.nextInt(),
                ),
                // Models that can do both answer at once instead of thinking aloud first.
                extraContext = if (thinks) emptyMap() else mapOf("enable_thinking" to false),
            )
            return engine.createConversation(config).use { conversation ->
                // Two parts on purpose: a single one is handed to the model's template as plain
                // text, which some models' templates silently drop, so they never see the prompt.
                val started = SystemClock.elapsedRealtime()
                val text = conversation.sendMessage(
                    Contents.of(Content.Text(prompt), Content.Text(" ")),
                    maxOutputToken = if (thinks) MAX_THOUGHTS else MAX_ANSWER,
                ).toString()
                val millis = SystemClock.elapsedRealtime() - started
                val measured = runCatching { conversation.getBenchmarkInfo() }.getOrNull()?.takeIf { it.lastDecodeTokenCount > 0 }
                if (measured == null) {
                    Answer.estimated(prompt, text, millis)
                } else {
                    Answer(text, measured.lastPrefillTokenCount, measured.lastDecodeTokenCount, millis, measured.lastDecodeTokensPerSecond.toFloat())
                }
            }
        }

        override fun close() = engine.close()
    }

    private companion object {
        /** Prompt and answer together; the .task files are built for 1,280. */
        const val TASK_TOKENS = 1_024
        const val CHAT_TOKENS = 2_048
        const val THINKING_TOKENS = 4_096
        const val MAX_ANSWER = 500
        const val MAX_THOUGHTS = 2_000
    }
}

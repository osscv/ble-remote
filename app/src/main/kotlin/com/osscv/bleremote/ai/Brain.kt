package com.osscv.bleremote.ai

import android.content.Context
import android.os.SystemClock
import androidx.annotation.WorkerThread
import com.osscv.bleremote.R
import com.osscv.bleremote.core.AiCall
import com.osscv.bleremote.core.AiPlace
import com.osscv.bleremote.core.CloudApi
import com.osscv.bleremote.core.CloudConfig
import com.osscv.bleremote.core.CloudProvider
import com.osscv.bleremote.core.HttpCall
import com.osscv.bleremote.core.ModelJob
import com.osscv.bleremote.core.ModelText
import com.osscv.bleremote.core.tr
import com.osscv.bleremote.data.Prefs
import com.osscv.bleremote.data.SecretStore
import java.io.Closeable
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** What an AI wrote, and what it cost. */
data class Answer(
    val text: String,
    val tokensIn: Int,
    val tokensOut: Int,
    val millis: Long,
    /** Tokens written per second as measured by the engine, or 0. */
    val speed: Float = 0f,
    /** Nobody counted the tokens, so they are worked out from the length. */
    val estimated: Boolean = false,
) {
    companion object {
        fun estimated(prompt: String, text: String, millis: Long) = Answer(text, AiCall.estimate(prompt), AiCall.estimate(text), millis, estimated = true)
    }
}

/** Something that can answer a prompt: a model on this phone or computer, or a service with the person's own key. */
interface Brain : Closeable {
    val name: String
    val place: AiPlace

    /** Only takes short prompts. */
    val small: Boolean get() = false

    /** Blocking; call off the main thread. Throws with a readable message when it fails. */
    @WorkerThread
    fun generate(prompt: String, sampling: LocalAi.Sampling = LocalAi.Sampling.PRECISE): Answer
}

/** Which AI the app uses. */
object AiSetup {

    /** Where answers come from right now, or null while nothing is set up. */
    fun place(context: Context): AiPlace? = Prefs(context).aiPlace.takeIf { ready(context, it) }

    fun ready(context: Context, place: AiPlace = Prefs(context).aiPlace): Boolean = when (place) {
        AiPlace.PHONE -> ModelFiles.installed(context).isNotEmpty()
        AiPlace.COMPUTER -> computerConfig(context) != null
        AiPlace.SERVICE -> cloudConfig(context) != null
    }

    /** Name to show: "Qwen3 1.7B", "gpt-… · OpenAI", or null. With several models on the phone, the one for [job]. */
    fun label(context: Context, job: ModelJob = ModelJob.TALK): String? = when (place(context)) {
        null -> null
        AiPlace.PHONE -> ModelFiles.forJob(context, job)?.title
        AiPlace.COMPUTER -> computerConfig(context)?.let { "${it.model.substringAfterLast('/')} · ${context.getString(R.string.ai_my_computer)}" }
        AiPlace.SERVICE -> cloudConfig(context)?.let { "${it.model.substringAfterLast('/')} · ${it.provider.label}" }
    }

    /** The saved service, or null while something is missing. */
    fun cloudConfig(context: Context): CloudConfig? {
        val prefs = Prefs(context)
        val provider = prefs.cloudProvider ?: return null
        val url = CloudApi.cleanUrl(if (provider == CloudProvider.CUSTOM) prefs.cloudUrl.orEmpty() else provider.baseUrl) ?: return null
        val key = SecretStore(context).read(SecretStore.CLOUD_KEY).orEmpty()
        val model = prefs.cloudModel?.takeIf { it.isNotBlank() } ?: return null
        if (provider.needsKey && key.isBlank()) return null
        return CloudConfig(provider, url, key, model)
    }

    /** The saved computer, or null while something is missing. */
    fun computerConfig(context: Context): CloudConfig? {
        val prefs = Prefs(context)
        val url = prefs.computerServer.address(prefs.computerAddress.orEmpty()) ?: return null
        val model = prefs.computerModel?.takeIf { it.isNotBlank() } ?: return null
        return CloudConfig(CloudProvider.COMPUTER, url, "", model)
    }

    /** What the person agreed to share with the AI in use: everything stays private except with a service. */
    fun mayKnow(context: Context): Boolean {
        val prefs = Prefs(context)
        return prefs.memoryOn && (place(context) != AiPlace.SERVICE || prefs.memoryToService)
    }
}

/** Talks to an AI service with the person's own key. Only the text of a request is sent. */
class CloudAi(private val config: CloudConfig) : Brain {

    override val name: String get() = config.model.substringAfterLast('/')
    override val place: AiPlace get() = if (config.provider == CloudProvider.COMPUTER) AiPlace.COMPUTER else AiPlace.SERVICE

    @WorkerThread
    override fun generate(prompt: String, sampling: LocalAi.Sampling): Answer {
        val started = SystemClock.elapsedRealtime()
        // Services accept 0..1 or 0..2; stay where all of them agree.
        val temperature = sampling.temperature.coerceIn(0f, 1f)
        var (status, answer) = send(CloudApi.chat(config, prompt, temperature, MAX_TOKENS), place == AiPlace.COMPUTER)
        if (CloudApi.refusesTemperature(status, answer)) {
            val again = send(CloudApi.chat(config, prompt, null, MAX_TOKENS), place == AiPlace.COMPUTER)
            status = again.first
            answer = again.second
        }
        if (status !in 200..299) throw IOException(CloudApi.problem(status, answer))
        val text = ModelText.answer(CloudApi.readReply(answer) ?: throw IOException(tr("The answer was empty")))
        val millis = SystemClock.elapsedRealtime() - started
        val counted = CloudApi.readUsage(answer) ?: return Answer.estimated(prompt, text, millis)
        return Answer(text, counted.first, counted.second, millis)
    }

    override fun close() {}

    companion object {
        private const val MAX_TOKENS = 2_000
        private const val MAX_ANSWER = 4_000_000

        /** Loads the models this key can use. */
        @WorkerThread
        fun models(config: CloudConfig): List<String> {
            val (status, answer) = send(CloudApi.models(config))
            if (status !in 200..299) throw IOException(CloudApi.problem(status, answer))
            return CloudApi.readModels(answer).ifEmpty { throw IOException(tr("No models were found there")) }
        }

        private fun send(call: HttpCall, local: Boolean = false): Pair<Int, String> {
            val connection = URL(call.url).openConnection() as HttpURLConnection
            try {
                connection.requestMethod = call.method
                connection.connectTimeout = 10_000
                // A computer may first have to load a big model.
                connection.readTimeout = if (local) 240_000 else 60_000
                // A redirect could carry the key somewhere else.
                connection.instanceFollowRedirects = false
                call.headers.forEach { (k, v) -> connection.setRequestProperty(k, v) }
                call.body?.let { body ->
                    connection.doOutput = true
                    connection.outputStream.use { it.write(body.toByteArray()) }
                }
                val status = connection.responseCode
                val stream = if (status in 200..299) connection.inputStream else connection.errorStream
                val text = stream?.bufferedReader()?.use { reader ->
                    val sb = StringBuilder()
                    val buffer = CharArray(8_192)
                    while (sb.length < MAX_ANSWER) {
                        val n = reader.read(buffer)
                        if (n < 0) break
                        sb.append(buffer, 0, n)
                    }
                    sb.toString()
                }.orEmpty()
                return status to text
            } catch (e: java.net.UnknownHostException) {
                throw IOException(tr("No connection to {0}", connection.url.host), e)
            } catch (e: java.net.ConnectException) {
                throw IOException(tr("{0} does not answer", connection.url.host), e)
            } catch (e: java.net.SocketTimeoutException) {
                throw IOException(tr("{0} took too long to answer", connection.url.host), e)
            } finally {
                connection.disconnect()
            }
        }
    }
}

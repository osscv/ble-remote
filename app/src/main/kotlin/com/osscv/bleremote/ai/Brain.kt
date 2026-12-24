package com.osscv.bleremote.ai

import android.content.Context
import androidx.annotation.WorkerThread
import com.osscv.bleremote.core.CloudApi
import com.osscv.bleremote.core.CloudConfig
import com.osscv.bleremote.core.CloudProvider
import com.osscv.bleremote.core.HttpCall
import com.osscv.bleremote.data.Prefs
import com.osscv.bleremote.data.SecretStore
import java.io.Closeable
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Something that can answer a prompt: the model on this phone, or a service with the person's own key. */
interface Brain : Closeable {
    /** Blocking; call off the main thread. Throws with a readable message when it fails. */
    @WorkerThread
    fun generate(prompt: String, sampling: LocalAi.Sampling = LocalAi.Sampling.PRECISE): String
}

/** Which AI the app uses. */
object AiSetup {
    enum class Kind { NONE, ON_DEVICE, CLOUD }

    fun kind(context: Context): Kind {
        val prefs = Prefs(context)
        return when {
            prefs.aiUseCloud && cloudConfig(context) != null -> Kind.CLOUD
            LocalAi.isInstalled(context) -> Kind.ON_DEVICE
            else -> Kind.NONE
        }
    }

    fun ready(context: Context) = kind(context) != Kind.NONE

    /** Name to show: "gpt-… (OpenAI)", the model file's name, or null. */
    fun label(context: Context): String? = when (kind(context)) {
        Kind.NONE -> null
        Kind.ON_DEVICE -> Prefs(context).aiModelName
        Kind.CLOUD -> cloudConfig(context)?.let { "${it.model.substringAfterLast('/')} · ${it.provider.label}" }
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

    fun brain(context: Context): Brain? = when (kind(context)) {
        Kind.NONE -> null
        Kind.ON_DEVICE -> LocalAi(context.applicationContext)
        Kind.CLOUD -> cloudConfig(context)?.let(::CloudAi)
    }
}

/** Talks to an AI service with the person's own key. Only the text of a request is sent. */
class CloudAi(private val config: CloudConfig) : Brain {

    @WorkerThread
    override fun generate(prompt: String, sampling: LocalAi.Sampling): String {
        // Services accept 0..1 or 0..2; stay where all of them agree.
        val temperature = sampling.temperature.coerceIn(0f, 1f)
        var (status, answer) = send(CloudApi.chat(config, prompt, temperature, MAX_TOKENS))
        if (CloudApi.refusesTemperature(status, answer)) {
            val again = send(CloudApi.chat(config, prompt, null, MAX_TOKENS))
            status = again.first
            answer = again.second
        }
        if (status !in 200..299) throw IOException(CloudApi.problem(status, answer))
        return CloudApi.readReply(answer) ?: throw IOException("The service sent an empty answer")
    }

    override fun close() {}

    companion object {
        private const val MAX_TOKENS = 1_500
        private const val MAX_ANSWER = 4_000_000

        /** Loads the models this key can use. */
        @WorkerThread
        fun models(config: CloudConfig): List<String> {
            val (status, answer) = send(CloudApi.models(config))
            if (status !in 200..299) throw IOException(CloudApi.problem(status, answer))
            return CloudApi.readModels(answer).ifEmpty { throw IOException("No models were found there") }
        }

        private fun send(call: HttpCall): Pair<Int, String> {
            val connection = URL(call.url).openConnection() as HttpURLConnection
            try {
                connection.requestMethod = call.method
                connection.connectTimeout = 10_000
                connection.readTimeout = 60_000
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
                throw IOException("No connection to ${connection.url.host}", e)
            } catch (e: java.net.SocketTimeoutException) {
                throw IOException("${connection.url.host} took too long to answer", e)
            } finally {
                connection.disconnect()
            }
        }
    }
}

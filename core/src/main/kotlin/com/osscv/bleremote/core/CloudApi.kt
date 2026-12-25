package com.osscv.bleremote.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.net.InetAddress
import java.net.URI

/** AI services that work with the person's own key. */
enum class CloudProvider(
    private val labelEn: String,
    val baseUrl: String,
    /** Where to get a key. */
    val keyPage: String,
    val needsKey: Boolean = true,
    val anthropicStyle: Boolean = false,
) {
    OPENAI("OpenAI", "https://api.openai.com/v1", "platform.openai.com/api-keys"),
    ANTHROPIC("Anthropic", "https://api.anthropic.com/v1", "console.anthropic.com/settings/keys", anthropicStyle = true),
    GEMINI("Google Gemini", "https://generativelanguage.googleapis.com/v1beta/openai", "aistudio.google.com/apikey"),
    OPENROUTER("OpenRouter", "https://openrouter.ai/api/v1", "openrouter.ai/keys"),
    GROQ("Groq", "https://api.groq.com/openai/v1", "console.groq.com/keys"),
    DEEPSEEK("DeepSeek", "https://api.deepseek.com", "platform.deepseek.com/api_keys"),
    ZAI("Z.ai (GLM)", "https://api.z.ai/api/paas/v4", "z.ai/manage-apikey/apikey-list"),
    QWEN("Alibaba Cloud (Qwen)", "https://dashscope-intl.aliyuncs.com/compatible-mode/v1", "modelstudio.console.alibabacloud.com"),
    MISTRAL("Mistral", "https://api.mistral.ai/v1", "console.mistral.ai/api-keys"),
    MOONSHOT("Moonshot (Kimi)", "https://api.moonshot.ai/v1", "platform.moonshot.ai/console/api-keys"),
    XAI("xAI (Grok)", "https://api.x.ai/v1", "console.x.ai"),
    TOGETHER("Together AI", "https://api.together.xyz/v1", "api.together.xyz/settings/api-keys"),
    CUSTOM("Other server", "", "", needsKey = false),

    /** The person's own computer on the same network; see [ComputerServer]. */
    COMPUTER("My computer", "", "", needsKey = false),
    ;

    val label: String get() = tr(labelEn)
}

data class CloudConfig(val provider: CloudProvider, val baseUrl: String, val key: String, val model: String)

/** Programs that run AI models on a computer and answer in the usual format. */
enum class ComputerServer(val label: String, val port: Int, /** The setting that lets the phone in. */ val openEn: String) {
    OLLAMA("Ollama", 11434, "Settings → Expose Ollama to the network, or start it with OLLAMA_HOST=0.0.0.0"),
    LM_STUDIO("LM Studio", 1234, "Developer → Start server, and switch on Serve on local network"),
    KOBOLDCPP("KoboldCpp", 5001, "Start it with a model; it accepts the local network by itself"),
    LLAMA_CPP("llama.cpp", 8080, "llama-server -m model.gguf --host 0.0.0.0"),
    ;

    val open: String get() = tr(openEn)

    /**
     * The full address from what was typed: "192.168.1.20", "my-pc", "192.168.1.20:5000" or
     * a whole address; null when it is not a computer on the local network or uses https wrongly.
     */
    fun address(typed: String): String? {
        val text = typed.trim().trimEnd('/')
        if (text.isEmpty() || text.any { it.isWhitespace() }) return null
        val withScheme = if ("://" in text) text else "http://$text"
        val uri = runCatching { URI(withScheme) }.getOrNull() ?: return null
        val host = uri.host ?: return null
        val at = if (uri.port > 0 || uri.scheme.equals("https", ignoreCase = true)) uri.port else port
        val path = uri.path.orEmpty().trimEnd('/').ifEmpty { "/v1" }
        return CloudApi.cleanUrl("${uri.scheme}://$host${if (at > 0) ":$at" else ""}$path")
    }
}

data class HttpCall(val method: String, val url: String, val headers: Map<String, String>, val body: String?)

/** Builds requests for, and reads answers from, the services in [CloudProvider]. No networking here. */
object CloudApi {
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * A usable base address, or null. Plain http is only accepted for this phone and the
     * local network (a PC running Ollama or LM Studio), so a key never travels unprotected
     * over the internet.
     */
    fun cleanUrl(typed: String): String? {
        val text = typed.trim().let { if ("://" in it) it else "https://$it" }.trimEnd('/')
        val uri = runCatching { URI(text) }.getOrNull() ?: return null
        val host = uri.host ?: return null
        if (uri.userInfo != null || uri.query != null || uri.fragment != null) return null
        return when (uri.scheme?.lowercase()) {
            "https" -> text
            "http" -> text.takeIf { isLocal(host) }
            else -> null
        }
    }

    internal fun isLocal(host: String): Boolean {
        // A name without a dot can only be a device on this network.
        if (Regex("[A-Za-z][A-Za-z0-9-]*").matches(host)) return true
        if (host.endsWith(".local") || host.endsWith(".lan") || host.endsWith(".home.arpa")) return true
        // Only literal addresses: a name could point anywhere.
        if (!Regex("[0-9.]+").matches(host) || host.count { it == '.' } != 3) return false
        val address = runCatching { InetAddress.getByName(host) }.getOrNull() ?: return false
        return address.isSiteLocalAddress || address.isLoopbackAddress
    }

    fun models(c: CloudConfig) = HttpCall("GET", "${c.baseUrl}/models" + if (c.provider.anthropicStyle) "?limit=1000" else "", headers(c), null)

    /** [temperature] null leaves it to the service; some models refuse to have it set. */
    fun chat(c: CloudConfig, prompt: String, temperature: Float?, maxTokens: Int): HttpCall {
        val messages = buildJsonArray { add(buildJsonObject { put("role", "user"); put("content", prompt) }) }
        val body = buildJsonObject {
            put("model", c.model)
            put("messages", messages)
            if (c.provider.anthropicStyle || c.provider == CloudProvider.COMPUTER) put("max_tokens", maxTokens)
            if (temperature != null) put("temperature", JsonPrimitive(Math.round(temperature * 100) / 100.0))
        }
        val path = if (c.provider.anthropicStyle) "/messages" else "/chat/completions"
        return HttpCall("POST", c.baseUrl + path, headers(c) + ("Content-Type" to "application/json"), body.toString())
    }

    private fun headers(c: CloudConfig): Map<String, String> = when {
        c.key.isBlank() -> emptyMap()
        c.provider.anthropicStyle -> mapOf("x-api-key" to c.key, "anthropic-version" to "2023-06-01")
        else -> mapOf("Authorization" to "Bearer ${c.key}")
    }

    /** Model ids that can chat, in a helpful order; empty when the answer makes no sense. */
    fun readModels(answer: String): List<String> {
        val root = runCatching { json.parseToJsonElement(answer) }.getOrNull() ?: return emptyList()
        val list = when (root) {
            is JsonArray -> root
            is JsonObject -> (root["data"] ?: root["models"]) as? JsonArray ?: return emptyList()
            else -> return emptyList()
        }
        return list.mapNotNull { m ->
            val o = m as? JsonObject
            ((o?.get("id") ?: o?.get("name")) as? JsonPrimitive)?.contentOrNull ?: (m as? JsonPrimitive)?.contentOrNull
        }
            .map { it.removePrefix("models/") }
            .filter { id -> NOT_CHAT.none { it in id.lowercase() } }
            .distinct()
            .sorted()
    }

    /** The text of a chat answer, or null. */
    fun readReply(answer: String): String? {
        val o = runCatching { json.parseToJsonElement(answer).jsonObject }.getOrNull() ?: return null
        // Anthropic: content is a list of blocks.
        (o["content"] as? JsonArray)?.let { blocks ->
            return blocks.mapNotNull { (it as? JsonObject)?.get("text")?.jsonPrimitive?.contentOrNull }.joinToString("").ifBlank { null }
        }
        val message = ((o["choices"] as? JsonArray)?.firstOrNull() as? JsonObject)?.get("message") as? JsonObject ?: return null
        return when (val content = message["content"]) {
            is JsonPrimitive -> content.contentOrNull
            is JsonArray -> content.mapNotNull { (it as? JsonObject)?.get("text")?.jsonPrimitive?.contentOrNull }.joinToString("")
            else -> null
        }?.ifBlank { null }
    }

    /** Tokens read and written, as the service counted them; null when it does not say. */
    fun readUsage(answer: String): Pair<Int, Int>? {
        val usage = runCatching { json.parseToJsonElement(answer).jsonObject["usage"] as? JsonObject }.getOrNull() ?: return null
        fun number(vararg names: String) = names.firstNotNullOfOrNull { (usage[it] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()?.toInt() }
        val into = number("prompt_tokens", "input_tokens") ?: return null
        return into to (number("completion_tokens", "output_tokens") ?: 0)
    }

    /** A plain explanation of a failed call. */
    fun problem(status: Int, answer: String): String {
        val detail = runCatching {
            val o = json.parseToJsonElement(answer).let { if (it is JsonArray) it.first() else it }.jsonObject
            when (val e = o["error"]) {
                is JsonObject -> e["message"]?.jsonPrimitive?.contentOrNull
                is JsonPrimitive -> e.contentOrNull
                else -> o["message"]?.jsonPrimitive?.contentOrNull
            }
        }.getOrNull()?.take(200)
        val meaning = when (status) {
            401, 403 -> tr("The key was not accepted")
            402 -> tr("This account has no credit")
            404 -> tr("That address or model was not found")
            429 -> tr("Too many requests, or the account's limit is reached")
            in 500..599 -> tr("The service has a problem right now")
            else -> tr("The service answered with an error ({0})", status)
        }
        return if (detail == null) meaning else "$meaning: $detail"
    }

    /** Whether to try once more without a temperature. */
    fun refusesTemperature(status: Int, answer: String) = status == 400 && "temperature" in answer.lowercase()

    private val NOT_CHAT = listOf(
        "embed", "whisper", "tts", "dall-e", "image", "moderation", "audio", "transcribe", "realtime",
        "rerank", "sora", "veo", "imagen", "speech", "davinci", "babbage", "guard", "computer-use", "aqa",
    )
}

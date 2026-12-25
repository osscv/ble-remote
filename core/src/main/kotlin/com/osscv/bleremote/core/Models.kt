package com.osscv.bleremote.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** What the app asks an AI model to do. Each job can have its own model. */
enum class ModelJob {
    /** Turning free wording into something the app can do. */
    UNDERSTAND,

    /** Writing programs and scenes. */
    CREATE,

    /** Leading a session as the guide. */
    TALK,

    /** Looking at records and explaining them. */
    ANALYSE,
}

/** How many of the app's own test requests a model answered in a usable way. */
data class TestScore(val passed: Int, val of: Int) {
    val share: Float get() = if (of == 0) 0f else passed.toFloat() / of
}

/** A model the app can download. Size and hash are checked after the download. */
data class ModelOption(
    val id: String,
    val title: String,
    private val descriptionEn: String,
    val url: String,
    val sizeBytes: Long,
    /** SHA-256 of the file. */
    val sha256: String,
    /** Who made it and its licence, e.g. "Alibaba · Apache 2.0". */
    val origin: String,
    /** Memory the phone should have in total, in GB. */
    val memoryGb: Int,
    /** The jobs it is best at, most fitting first. */
    val bestAt: List<ModelJob>,
    /** Results of the app's own test per job; empty when it was not tested. */
    val scores: Map<ModelJob, TestScore> = emptyMap(),
    /** It thinks aloud before it answers: slower, and the thinking is cut out. */
    val thinks: Boolean = false,
    /** True when Hugging Face requires an account token (licence-gated models). */
    val needsToken: Boolean = false,
) {
    val description: String get() = tr(descriptionEn)

    /** The page about the model. */
    val pageUrl: String get() = url.substringBefore("/resolve/")

    val fileName: String get() = "$id.${ModelFormat.of(url)?.extension ?: "task"}"

    val format: ModelFormat get() = checkNotNull(ModelFormat.of(url))

    /** Decimal megabytes, as download sites show them. */
    val sizeMb: Long get() = sizeBytes / 1_000_000

    /** "547 MB" or "1.6 GB". */
    val sizeLabel: String get() = sizeLabel(sizeBytes)

    companion object {
        fun sizeLabel(bytes: Long): String =
            if (bytes >= 1_000_000_000) String.format(java.util.Locale.ROOT, "%.1f GB", bytes / 1e9) else "${bytes / 1_000_000} MB"
    }
}

/** The kinds of model file the app can run on the phone. */
enum class ModelFormat(val extension: String, /** Its engine only exists for 64-bit phones. */ val only64Bit: Boolean) {
    TASK("task", false),
    LITERTLM("litertlm", true),
    ;

    companion object {
        fun of(name: String): ModelFormat? = entries.firstOrNull { name.endsWith("." + it.extension, ignoreCase = true) }
    }
}

/** A model file on this phone. */
@Serializable
data class InstalledModel(
    /** The catalogue's id, or "own-…" for a file the person brought. */
    val id: String,
    val title: String,
    val file: String,
    val sizeBytes: Long,
    val thinks: Boolean = false,
)

object ModelShelf {
    private val json = Json { ignoreUnknownKeys = true }

    fun encode(models: List<InstalledModel>): String = json.encodeToString(models)

    fun decode(text: String?): List<InstalledModel> =
        text?.let { runCatching { json.decodeFromString<List<InstalledModel>>(it) }.getOrNull() }.orEmpty().distinctBy { it.id }

    /**
     * The model for [job]: the one the person chose for it, otherwise the installed one
     * that did best at it in the app's test. A model the person brought is not known to
     * be good at anything in particular, so it comes after tested ones that did well.
     * Loading takes a while, so a [loaded] one stays unless another is clearly better.
     */
    fun pick(job: ModelJob, installed: List<InstalledModel>, chosen: String?, loaded: InstalledModel? = null): InstalledModel? {
        installed.firstOrNull { it.id == chosen }?.let { return it }
        val best = installed.maxWithOrNull(compareBy({ skill(it, job) }, { -it.sizeBytes })) ?: return null
        val current = installed.firstOrNull { it.id == loaded?.id } ?: return best
        return if (skill(best, job) - skill(current, job) > CLEARLY) best else current
    }

    private fun skill(model: InstalledModel, job: ModelJob): Float {
        val option = ModelCatalog.byId(model.id) ?: return UNKNOWN
        val place = option.bestAt.indexOf(job)
        val bonus = if (place >= 0) 0.1f - 0.02f * place else 0f
        return (option.scores[job]?.share ?: UNKNOWN) + bonus
    }

    private const val UNKNOWN = 0.5f
    private const val CLEARLY = 0.2f
}

/** Tidies what a model wrote before the app reads it. */
object ModelText {
    /**
     * Takes out thinking aloud: <think>…</think>, also without its beginning (some models
     * are started inside it) and also when it never ended, which leaves nothing.
     */
    fun answer(raw: String): String {
        var text = raw.replace(CLOSED, "")
        val end = text.lastIndexOf("</think>")
        if (end >= 0) text = text.substring(end + "</think>".length)
        val open = text.indexOf("<think>")
        if (open >= 0) text = text.substring(0, open)
        return text.replace(TOKENS, "").trim()
    }

    private val CLOSED = Regex("(?s)<think>.*?</think>")
    /** End marks that some engines leave in. */
    private val TOKENS = Regex("<\\|?(?:im_end|endoftext|end|eot_id|end_of_turn)\\|?>")
}

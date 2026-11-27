package com.example.bleremote.ai

/** A model the app can download for Describe it. Sizes and hashes are checked after download. */
data class ModelOption(
    val id: String,
    val title: String,
    val description: String,
    val url: String,
    val sizeBytes: Long,
    /** SHA-256 of the file, or null when the host does not publish it. */
    val sha256: String?,
    /** True when Hugging Face requires an account token (licence-gated models). */
    val needsToken: Boolean,
    val pageUrl: String,
) {
    /** Decimal megabytes, as download sites show them. */
    val sizeMb: Long get() = sizeBytes / 1_000_000

    /** "547 MB" or "1.6 GB". */
    val sizeLabel: String
        get() = if (sizeMb >= 1000) String.format(java.util.Locale.ROOT, "%.1f GB", sizeBytes / 1e9) else "$sizeMb MB"
}

/**
 * Phone-ready MediaPipe models from the LiteRT community on Hugging Face. All fit the
 * app's 1024-token budget (KV cache 1280).
 */
object ModelCatalog {

    val all: List<ModelOption> = listOf(
        ModelOption(
            id = "qwen25_05b",
            title = "Qwen 2.5 · 0.5B",
            description = "Recommended. Small and quick, works on most phones. No account needed.",
            url = "https://huggingface.co/litert-community/Qwen2.5-0.5B-Instruct/resolve/main/" +
                "Qwen2.5-0.5B-Instruct_multi-prefill-seq_q8_ekv1280.task",
            sizeBytes = 546_660_344L,
            sha256 = "e608953f169aeb1bd7b9155fec2559825e08453fc209b84eda3a781ed0452fd2",
            needsToken = false,
            pageUrl = "https://huggingface.co/litert-community/Qwen2.5-0.5B-Instruct",
        ),
        ModelOption(
            id = "qwen25_15b",
            title = "Qwen 2.5 · 1.5B",
            description = "Understands more, but slower and needs about 2 GB of free memory. No account needed.",
            url = "https://huggingface.co/litert-community/Qwen2.5-1.5B-Instruct/resolve/main/" +
                "Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv1280.task",
            sizeBytes = 1_597_913_616L,
            sha256 = "8d867a7c93a6acf2892f08e0174e2f6f351ad256b7e3cfb6d6cd9c89794b42e0",
            needsToken = false,
            pageUrl = "https://huggingface.co/litert-community/Qwen2.5-1.5B-Instruct",
        ),
        ModelOption(
            id = "gemma3_1b",
            title = "Gemma 3 · 1B",
            description = "Good quality. Needs a free Hugging Face account: accept the Gemma licence on the " +
                "model page, then create an access token.",
            url = "https://huggingface.co/litert-community/Gemma3-1B-IT/resolve/main/gemma3-1b-it-int4.task",
            sizeBytes = 554_661_243L,
            sha256 = null,
            needsToken = true,
            pageUrl = "https://huggingface.co/litert-community/Gemma3-1B-IT",
        ),
    )

    fun byId(id: String?): ModelOption? = all.firstOrNull { it.id == id }
}

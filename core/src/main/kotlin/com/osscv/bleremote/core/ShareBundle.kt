package com.osscv.bleremote.core

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.DeflaterOutputStream
import java.util.zip.InflaterInputStream

/** Settings that make sense in a backup. Never includes tokens, the app lock or records. */
@Serializable
data class SharedSettings(
    val runMinutes: Int = 0,
    val pauseMinutes: Int = 0,
    val maxSessionMinutes: Int = 60,
    val shakeToStop: Boolean = true,
    val stopOnScreenOff: Boolean = false,
)

/** Programs, waves, characters, chats, mode names and settings, to give to someone or keep as a file. */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class ShareBundle(
    @EncodeDefault val format: String = FORMAT,
    @EncodeDefault val version: Int = VERSION,
    val programs: List<ProgramSpec> = emptyList(),
    val modeNames: Map<Int, String> = emptyMap(),
    val settings: SharedSettings? = null,
    /** Only when the sender chose to include it. */
    val deviceId: String? = null,
    val personas: List<Persona> = emptyList(),
    val chats: List<Chat> = emptyList(),
    val wheels: List<OwnWheel> = emptyList(),
) {
    companion object {
        const val FORMAT = "ble-remote"
        const val VERSION = 1
    }
}

/**
 * Files (readable JSON) and short text codes ("BLR1.…") for chat apps. Anything read is
 * checked: invalid programs are dropped, sizes are limited, and nothing is ever started.
 */
object ShareCodec {

    data class Imported(val bundle: ShareBundle, val skipped: Int)

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
        classDiscriminator = "type"
        prettyPrint = true
    }
    private val compact = Json(json) { prettyPrint = false }

    fun toFile(bundle: ShareBundle): String = json.encodeToString(ShareBundle.serializer(), bundle)

    fun toCode(bundle: ShareBundle): String {
        val raw = compact.encodeToString(ShareBundle.serializer(), bundle).toByteArray()
        val out = ByteArrayOutputStream()
        DeflaterOutputStream(out).use { it.write(raw) }
        return PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(out.toByteArray())
    }

    /** Reads a file or a code (also inside a longer message); null when there is nothing usable. */
    fun read(text: String): Imported? {
        if (text.length > MAX_INPUT) return null
        val code = Regex("BLR1\\.([A-Za-z0-9_-]+)").find(text)
        val body = if (code != null) inflate(code.groupValues[1]) ?: return null else text.trim()
        val bundle = runCatching { compact.decodeFromString(ShareBundle.serializer(), body) }.getOrNull()
            // A single program on its own is fine too.
            ?: ProgramCodec.decode(body)?.let { ShareBundle(programs = listOf(it)) }
            ?: return null
        if (bundle.format != ShareBundle.FORMAT) return null
        val good = bundle.programs.take(MAX_PROGRAMS).filter { it !is ProgramSpec.Live && it.validate() == null && it.title != null }
        val clean = bundle.copy(
            programs = good,
            modeNames = bundle.modeNames
                .filterKeys { it in 1..Command.MODE_COUNT }
                .mapValues { it.value.trim().take(ModeNames.MAX_LENGTH) }
                .filterValues { it.isNotEmpty() },
            settings = bundle.settings?.let {
                it.copy(
                    runMinutes = it.runMinutes.coerceIn(0, RunPlan.MAX_MINUTES),
                    pauseMinutes = it.pauseMinutes.coerceIn(0, RunPlan.MAX_MINUTES),
                    maxSessionMinutes = it.maxSessionMinutes.coerceIn(0, RunPlan.MAX_MINUTES),
                )
            },
            deviceId = DeviceId.parse(bundle.deviceId)?.hex,
            personas = bundle.personas.take(MAX_PERSONAS).map { it.tidy().copy(builtIn = false, changedAt = 0) },
            wheels = bundle.wheels.take(OwnWheel.MAX).map { w -> w.tidy().refilled().let { t -> t.copy(playNow = false, fields = t.fields.map { it.copy(target = it.target?.takeIf { x -> StartTarget.decode(x) !is StartTarget.Program }) }) } }.filter { it.fields.size >= 2 },
            chats = bundle.chats.take(MAX_CHATS).filter { it.lines.isNotEmpty() }.map(Chat::tidy),
        )
        if (clean.programs.isEmpty() && clean.modeNames.isEmpty() && clean.settings == null && clean.personas.isEmpty() && clean.chats.isEmpty() && clean.wheels.isEmpty()) return null
        return Imported(clean, bundle.programs.size - good.size)
    }

    private fun inflate(code: String): String? = runCatching {
        val out = ByteArrayOutputStream()
        InflaterInputStream(ByteArrayInputStream(Base64.getUrlDecoder().decode(code))).use { input ->
            val buffer = ByteArray(8_192)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                out.write(buffer, 0, n)
                if (out.size() > MAX_INPUT) return null // Refuse data that unpacks to something huge.
            }
        }
        out.toString(Charsets.UTF_8.name())
    }.getOrNull()

    private const val PREFIX = "BLR1."
    private const val MAX_INPUT = 1_000_000
    private const val MAX_PROGRAMS = 200
    private const val MAX_PERSONAS = 20
    private const val MAX_CHATS = 5
}

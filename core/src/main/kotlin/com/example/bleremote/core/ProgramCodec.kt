package com.example.bleremote.core

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.serializer

/** JSON encoding for programs and saved presets. */
object ProgramCodec {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        classDiscriminator = "type"
    }

    private val specSerializer = serializer<ProgramSpec>()
    private val presetsSerializer = ListSerializer(Preset.serializer())

    fun encode(spec: ProgramSpec): String = json.encodeToString(specSerializer, spec)

    /** Returns null for missing or malformed JSON. */
    fun decode(text: String?): ProgramSpec? {
        if (text.isNullOrBlank()) return null
        return runCatching { json.decodeFromString(specSerializer, text) }.getOrNull()
    }

    fun encodePresets(presets: List<Preset>): String = json.encodeToString(presetsSerializer, presets)

    fun decodePresets(text: String?): List<Preset> {
        if (text.isNullOrBlank()) return emptyList()
        return runCatching { json.decodeFromString(presetsSerializer, text) }.getOrDefault(emptyList())
    }
}

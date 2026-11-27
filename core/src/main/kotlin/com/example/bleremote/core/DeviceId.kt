package com.example.bleremote.core

/** A 5-byte device ID. All packets are derived from it. */
class DeviceId private constructor(private val raw: ByteArray) {

    /** A copy of the 5 ID bytes, in the order they are written in hex. */
    val bytes: ByteArray get() = raw.copyOf()

    /** Upper-case hex, 10 characters. */
    val hex: String get() = Hex.encode(raw)

    override fun equals(other: Any?): Boolean = other is DeviceId && raw.contentEquals(other.raw)

    override fun hashCode(): Int = raw.contentHashCode()

    override fun toString(): String = hex

    companion object {
        const val LENGTH = 5
        const val DEFAULT_HEX = "77628BA512"

        val DEFAULT: DeviceId = requireNotNull(parse(DEFAULT_HEX))

        /**
         * Parses 10 hex digits. Case-insensitive; spaces, ':' and '-' separators are ignored.
         * Returns null if the text is not exactly 5 bytes of hex.
         */
        fun parse(text: String?): DeviceId? {
            if (text == null) return null
            val cleaned = text.filterNot { it.isWhitespace() || it == ':' || it == '-' }
            if (cleaned.length != LENGTH * 2) return null
            val bytes = Hex.decode(cleaned) ?: return null
            return DeviceId(bytes)
        }

        fun of(bytes: ByteArray): DeviceId {
            require(bytes.size == LENGTH) { "device ID must be $LENGTH bytes" }
            return DeviceId(bytes.copyOf())
        }
    }
}

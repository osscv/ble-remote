package com.example.bleremote.core

/** Reverses the bit order of the low 8 bits of [value] (MSB <-> LSB). */
internal fun bitReverse8(value: Int): Int {
    var x = value and 0xFF
    var r = 0
    repeat(8) {
        r = (r shl 1) or (x and 1)
        x = x ushr 1
    }
    return r
}

/** Reverses the bit order of the low 16 bits of [value]. */
internal fun bitReverse16(value: Int): Int {
    var x = value and 0xFFFF
    var r = 0
    repeat(16) {
        r = (r shl 1) or (x and 1)
        x = x ushr 1
    }
    return r
}

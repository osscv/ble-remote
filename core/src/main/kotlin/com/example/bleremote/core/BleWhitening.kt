package com.example.bleremote.core

/**
 * Bluetooth LE data whitening: 7-bit LFSR with polynomial x^7 + x^4 + 1.
 *
 * Register init: position 0 = 1, positions 1..6 = seed bits 5..0.
 * Each step outputs position 6; keystream bits are applied LSB-first within each byte.
 * Shift: p0' = p6, p1' = p0, p2' = p1, p3' = p2, p4' = p3 xor p6, p5' = p4, p6' = p5.
 */
object BleWhitening {

    /** XORs [length] bytes of [buf], starting at [offset], with the keystream for [seed]. */
    fun apply(buf: ByteArray, offset: Int, length: Int, seed: Int) {
        require(seed in 0..0x3F) { "seed must be 6 bits, was $seed" }
        require(offset >= 0 && length >= 0 && offset + length <= buf.size) { "range out of bounds" }

        val p = IntArray(7)
        p[0] = 1
        for (i in 1..6) p[i] = (seed shr (6 - i)) and 1

        for (k in offset until offset + length) {
            var key = 0
            for (bit in 0 until 8) {
                val p6 = p[6]
                key = key or (p6 shl bit)
                p[6] = p[5]
                p[5] = p[4]
                p[4] = p[3] xor p6
                p[3] = p[2]
                p[2] = p[1]
                p[1] = p[0]
                p[0] = p6
            }
            buf[k] = (buf[k].toInt() xor key).toByte()
        }
    }

    /** Returns the first [length] keystream bytes for [seed]. */
    fun keystream(seed: Int, length: Int): ByteArray =
        ByteArray(length).also { apply(it, 0, length, seed) }
}

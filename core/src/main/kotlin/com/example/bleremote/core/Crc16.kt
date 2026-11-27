package com.example.bleremote.core

/** CRC-16, init 0xFFFF, poly 0x1021, MSB-first, no reflection, no final XOR. */
object Crc16 {

    fun compute(data: IntArray): Int {
        var crc = 0xFFFF
        for (d in data) {
            crc = crc xor ((d and 0xFF) shl 8)
            repeat(8) {
                crc = if (crc and 0x8000 != 0) (crc shl 1) xor 0x1021 else crc shl 1
                crc = crc and 0xFFFF
            }
        }
        return crc
    }

    fun compute(data: ByteArray): Int = compute(IntArray(data.size) { data[it].toInt() and 0xFF })
}

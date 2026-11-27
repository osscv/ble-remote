package com.example.bleremote.core

/**
 * Builds the 11-byte manufacturer-data payload for a device ID and command
 * (get_rf_payload(addr[5], cmd)).
 */
object RfPayload {

    const val LENGTH = 11

    private const val BUF_SIZE = 26
    private const val OUT_START = 15
    private const val ADDR_START = 18
    private const val CMD_INDEX = 23
    private const val CRC_LO = 24
    private const val CRC_HI = 25
    private const val SEED_INNER = 0x3F
    private const val SEED_OUTER = 0x25

    fun generate(deviceId: DeviceId, command: Command): ByteArray =
        generate(deviceId.bytes, command.code)

    fun generate(addr: ByteArray, cmd: Int): ByteArray {
        require(addr.size == DeviceId.LENGTH) { "address must be ${DeviceId.LENGTH} bytes" }
        require(cmd in 0..0xFF) { "command must fit in one byte" }
        val a = IntArray(addr.size) { addr[it].toInt() and 0xFF }

        // 1. 26 zero bytes with the fixed prefix at 15..17.
        val buf = ByteArray(BUF_SIZE)
        buf[15] = 0x71
        buf[16] = 0x0F
        buf[17] = 0x55

        // 2. Address stored reversed at 18..22.
        for (j in 0 until 5) buf[ADDR_START + 4 - j] = a[j].toByte()

        // 3. Command byte.
        buf[CMD_INDEX] = cmd.toByte()

        // 4. Bit-reverse 15..22 (the command byte is left as-is).
        for (i in OUT_START until CMD_INDEX) buf[i] = bitReverse8(buf[i].toInt()).toByte()

        // 5. CRC over addr[4..0] then the bit-reversed command.
        val crc = Crc16.compute(intArrayOf(a[4], a[3], a[2], a[1], a[0], bitReverse8(cmd)))
        val r = bitReverse16(crc).inv() and 0xFFFF
        buf[CRC_LO] = (r and 0xFF).toByte()
        buf[CRC_HI] = (r ushr 8).toByte()

        // 6. Inner whitening over 18..25.
        BleWhitening.apply(buf, ADDR_START, BUF_SIZE - ADDR_START, SEED_INNER)

        // 7. Outer whitening over the whole buffer from index 0.
        BleWhitening.apply(buf, 0, BUF_SIZE, SEED_OUTER)

        // 8. Bytes 15..25.
        return buf.copyOfRange(OUT_START, BUF_SIZE)
    }
}

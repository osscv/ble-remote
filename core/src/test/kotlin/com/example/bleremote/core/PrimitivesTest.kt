package com.example.bleremote.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class PrimitivesTest {

    @Test
    fun whiteningKeystream_seed25() {
        assertEquals("8DD257A13DA766B0", Hex.encode(BleWhitening.keystream(0x25, 8)))
    }

    @Test
    fun whiteningKeystream_seed3F() {
        assertEquals("C78DD257", Hex.encode(BleWhitening.keystream(0x3F, 4)))
    }

    @Test
    fun whiteningTwiceRestoresData() {
        val data = Hex.decode("00112233445566778899AABBCCDDEEFF")!!
        val buf = data.copyOf()
        BleWhitening.apply(buf, 3, 10, 0x25)
        BleWhitening.apply(buf, 3, 10, 0x25)
        assertArrayEquals(data, buf)
    }

    @Test
    fun crc16_standardCheckValue() {
        // CRC-16/CCITT-FALSE of "123456789" is 0x29B1.
        assertEquals(0x29B1, Crc16.compute("123456789".toByteArray(Charsets.US_ASCII)))
    }

    @Test
    fun bitReverse() {
        assertEquals(0x80, bitReverse8(0x01))
        assertEquals(0x8E, bitReverse8(0x71))
        assertEquals(0xF0, bitReverse8(0x0F))
        assertEquals(0x8000, bitReverse16(0x0001))
        assertEquals(0x1234, bitReverse16(bitReverse16(0x1234)))
    }

    @Test
    fun hexRoundTrip() {
        val bytes = byteArrayOf(0x00, 0x7F, 0x80.toByte(), 0xFF.toByte())
        assertEquals("007F80FF", Hex.encode(bytes))
        assertArrayEquals(bytes, Hex.decode("007f80ff"))
        assertEquals(null, Hex.decode("0G"))
        assertEquals(null, Hex.decode("ABC"))
    }
}

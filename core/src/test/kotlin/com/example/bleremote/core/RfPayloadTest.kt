package com.example.bleremote.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class RfPayloadTest {

    private fun check(idHex: String, cmd: Int, expected: String) {
        val id = requireNotNull(DeviceId.parse(idHex))
        val actual = Hex.encode(RfPayload.generate(id, Command(cmd)))
        assertEquals("ID $idHex cmd %02X".format(cmd), expected, actual)
    }

    @Test
    fun defaultDeviceId_modesAndStop() {
        val id = "77628BA512"
        check(id, 0x00, "6DB64324F89D427CE56EA1")
        check(id, 0x01, "6DB64324F89D427CE4E7B0")
        check(id, 0x02, "6DB64324F89D427CE77C82")
        check(id, 0x03, "6DB64324F89D427CE6F593")
        check(id, 0x04, "6DB64324F89D427CE14AE7")
        check(id, 0x05, "6DB64324F89D427CE0C3F6")
        check(id, 0x06, "6DB64324F89D427CE358C4")
        check(id, 0x07, "6DB64324F89D427CE2D1D5")
        check(id, 0x08, "6DB64324F89D427CED262D")
        check(id, 0x09, "6DB64324F89D427CECAF3C")
    }

    @Test
    fun secondDeviceId_publishedVectors() {
        val id = "77624D5345"
        check(id, 0x00, "6DB643CE97FE427CE5157D")
        check(id, 0x01, "6DB643CE97FE427CE49C6C")
        check(id, 0x02, "6DB643CE97FE427CE7075E")
        check(id, 0x03, "6DB643CE97FE427CE68E4F")
        check(id, 0x30, "6DB643CE97FE427CD5964C")
        check(id, 0x31, "6DB643CE97FE427CD41F5D")
        check(id, 0x40, "6DB643CE97FE427CA5113F")
        check(id, 0x41, "6DB643CE97FE427CA4982E")
    }

    @Test
    fun commandHelpersProduceSamePackets() {
        val id = requireNotNull(DeviceId.parse("77624D5345"))
        assertEquals("6DB643CE97FE427CD5964C", Hex.encode(RfPayload.generate(id, Command.stop(Channel.CH1))))
        assertEquals("6DB643CE97FE427CA4982E", Hex.encode(RfPayload.generate(id, Command.mode(1, Channel.CH2))))
        assertEquals("6DB64324F89D427CE4E7B0", Hex.encode(RfPayload.generate(DeviceId.DEFAULT, Command.mode(1))))
    }

    @Test
    fun payloadIsElevenBytes_andInputUntouched() {
        val addr = Hex.decode("77628BA512")!!
        val copy = addr.copyOf()
        val out = RfPayload.generate(addr, 0x05)
        assertEquals(RfPayload.LENGTH, out.size)
        assertArrayEquals(copy, addr)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsWrongAddressLength() {
        RfPayload.generate(ByteArray(4), 1)
    }
}

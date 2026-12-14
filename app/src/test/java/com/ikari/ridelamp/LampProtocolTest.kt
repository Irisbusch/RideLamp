package com.ikari.ridelamp

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class LampProtocolTest {
    @Test
    fun guidance_mapsLeftTurnAndDistance() {
        // AMap icon 2 = 左转 → lamp icon 1; meters 300; flags = 1
        val bytes = LampProtocol.guidance(2, 300)
        assertEquals(4, bytes.size)
        assertEquals(1, bytes[0].toInt() and 0xFF)
        assertEquals(0x01, bytes[1].toInt() and 0xFF)
        assertEquals(0x2C, bytes[2].toInt() and 0xFF)
        assertEquals(1, bytes[3].toInt() and 0xFF)
    }

    @Test
    fun arrivedPacket_setsArrivedFlag() {
        val bytes = LampProtocol.arrivedPacket()
        assertEquals(3, bytes[3].toInt() and 0xFF) // flags = 2|1
        assertEquals(4, bytes[0].toInt() and 0xFF) // icon for type 16
    }

    @Test
    fun toHex_formatsBytes() {
        assertEquals("01 00 64 01", LampProtocol.toHex(byteArrayOf(1, 0, 100, 1)))
    }
}
package com.ikari.ridelamp

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LampProtocolTest {
    @Test
    fun commandBytes_areAsciiNames() {
        assertArrayEquals("ON".toByteArray(Charsets.US_ASCII), LampProtocol.Command.ON.bytes())
        assertArrayEquals("OFF".toByteArray(Charsets.US_ASCII), LampProtocol.Command.OFF.bytes())
        assertArrayEquals("LEFT".toByteArray(Charsets.US_ASCII), LampProtocol.Command.LEFT.bytes())
        assertArrayEquals("RIGHT".toByteArray(Charsets.US_ASCII), LampProtocol.Command.RIGHT.bytes())
        assertArrayEquals("HAZARD".toByteArray(Charsets.US_ASCII), LampProtocol.Command.HAZARD.bytes())
        assertArrayEquals("STOP".toByteArray(Charsets.US_ASCII), LampProtocol.Command.STOP.bytes())
        assertArrayEquals("LIGHT1".toByteArray(Charsets.US_ASCII), LampProtocol.Command.LIGHT1.bytes())
        assertArrayEquals("LIGHT0".toByteArray(Charsets.US_ASCII), LampProtocol.Command.LIGHT0.bytes())
        assertArrayEquals("RED1".toByteArray(Charsets.US_ASCII), LampProtocol.Command.RED1.bytes())
        assertArrayEquals("RED2".toByteArray(Charsets.US_ASCII), LampProtocol.Command.RED2.bytes())
        assertArrayEquals("RED0".toByteArray(Charsets.US_ASCII), LampProtocol.Command.RED0.bytes())
    }

    @Test
    fun parse_readsHeadTurnAndTail() {
        val status = LampProtocol.parse("C1 L1 R0 M2".toByteArray(Charsets.US_ASCII))
        requireNotNull(status)
        assertTrue(status.head)
        assertTrue(status.left)
        assertFalse(status.right)
        assertEquals(2, status.red)
        assertEquals("左转", status.turnLabel())
        assertEquals("闪烁", status.redLabel())
    }

    @Test
    fun parse_hazardWhenBothTurnsOn() {
        val status = LampProtocol.parse("C0 L1 R1 M1".toByteArray(Charsets.US_ASCII))
        requireNotNull(status)
        assertEquals("双闪", status.turnLabel())
        assertEquals("常亮", status.redLabel())
    }

    @Test
    fun parse_rejectsWrongLengthOrPattern() {
        assertNull(LampProtocol.parse(null))
        assertNull(LampProtocol.parse("C1 L1 R0 M2 extra".toByteArray(Charsets.US_ASCII)))
        assertNull(LampProtocol.parse("C1L1R0M2xxx".toByteArray(Charsets.US_ASCII)))
        assertNull(LampProtocol.parse("X1 L1 R0 M2".toByteArray(Charsets.US_ASCII)))
    }

    @Test
    fun toHex_formatsBytes() {
        assertEquals("4C 45 46 54", LampProtocol.toHex("LEFT".toByteArray(Charsets.US_ASCII)))
    }
}

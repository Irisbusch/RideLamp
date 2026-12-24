package com.ikari.ridelamp

import org.junit.Assert.assertEquals
import org.junit.Test

class LampTurnMapperTest {
    @Test
    fun leftFamily_mapsToLeft() {
        assertEquals(LampProtocol.Command.LEFT, LampTurnMapper.commandFor(2, arrived = false))
        assertEquals(LampProtocol.Command.LEFT, LampTurnMapper.commandFor(4, arrived = false))
        assertEquals(LampProtocol.Command.LEFT, LampTurnMapper.commandFor(6, arrived = false))
        assertEquals(LampProtocol.Command.LEFT, LampTurnMapper.commandFor(8, arrived = false))
    }

    @Test
    fun rightFamily_mapsToRight() {
        assertEquals(LampProtocol.Command.RIGHT, LampTurnMapper.commandFor(3, arrived = false))
        assertEquals(LampProtocol.Command.RIGHT, LampTurnMapper.commandFor(5, arrived = false))
        assertEquals(LampProtocol.Command.RIGHT, LampTurnMapper.commandFor(7, arrived = false))
        assertEquals(LampProtocol.Command.RIGHT, LampTurnMapper.commandFor(13, arrived = false))
    }

    @Test
    fun straightArriveAndStop_mapToStop() {
        assertEquals(LampProtocol.Command.STOP, LampTurnMapper.commandFor(9, arrived = false))
        assertEquals(LampProtocol.Command.STOP, LampTurnMapper.commandFor(16, arrived = false))
        assertEquals(LampProtocol.Command.STOP, LampTurnMapper.commandFor(2, arrived = true))
        assertEquals(LampProtocol.Command.STOP, LampTurnMapper.commandFor(11, arrived = false))
    }
}

package com.ikari.ridelamp

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LampSendGateTest {
    private val gate = LampSendGate()

    @Test
    fun firstCommand_sends() {
        assertTrue(gate.shouldSend(0, LampProtocol.Command.LEFT))
    }

    @Test
    fun sameStop_doesNotResend() {
        gate.markSent(0, LampProtocol.Command.STOP)
        assertFalse(gate.shouldSend(5_000, LampProtocol.Command.STOP))
    }

    @Test
    fun commandChange_sendsImmediately() {
        gate.markSent(0, LampProtocol.Command.LEFT)
        assertTrue(gate.shouldSend(100, LampProtocol.Command.RIGHT))
        gate.markSent(100, LampProtocol.Command.RIGHT)
        assertTrue(gate.shouldSend(200, LampProtocol.Command.STOP))
    }

    @Test
    fun sameTurn_resendsBeforeFirmwareTimeout() {
        gate.markSent(0, LampProtocol.Command.LEFT)
        assertFalse(gate.shouldSend(10_000, LampProtocol.Command.LEFT))
        assertTrue(gate.shouldSend(25_000, LampProtocol.Command.LEFT))
    }

    @Test
    fun force_bypassesThrottle() {
        gate.markSent(0, LampProtocol.Command.LEFT)
        assertTrue(gate.shouldSend(100, LampProtocol.Command.STOP, force = true))
    }

    @Test
    fun unackedTurn_canRetryImmediately() {
        assertTrue(gate.shouldSend(0, LampProtocol.Command.LEFT))
        assertTrue(gate.shouldSend(100, LampProtocol.Command.LEFT))
    }

    @Test
    fun unackedStop_canRetryImmediately() {
        assertTrue(gate.shouldSend(0, LampProtocol.Command.STOP))
        assertTrue(gate.shouldSend(100, LampProtocol.Command.STOP))
    }

    @Test
    fun ackedTurn_isSuppressedUntilRefresh() {
        assertTrue(gate.shouldSend(0, LampProtocol.Command.LEFT))
        gate.markSent(0, LampProtocol.Command.LEFT)
        assertFalse(gate.shouldSend(10_000, LampProtocol.Command.LEFT))
        assertTrue(gate.shouldSend(25_000, LampProtocol.Command.LEFT))
    }
}

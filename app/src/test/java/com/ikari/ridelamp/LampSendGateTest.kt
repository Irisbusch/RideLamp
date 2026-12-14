package com.ikari.ridelamp

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LampSendGateTest {
    private val gate = LampSendGate()

    @Test
    fun firstUpdate_sends() {
        assertTrue(gate.shouldSend(0, LampSendGate.Candidate(2, 100, false)))
    }

    @Test
    fun sameIcon_smallDistance_withinOneSecond_drops() {
        gate.shouldSend(0, LampSendGate.Candidate(2, 100, false))
        assertFalse(gate.shouldSend(500, LampSendGate.Candidate(2, 105, false)))
    }

    @Test
    fun sameIcon_largeDistance_afterOneSecond_sends() {
        gate.shouldSend(0, LampSendGate.Candidate(2, 100, false))
        assertTrue(gate.shouldSend(1000, LampSendGate.Candidate(2, 120, false)))
    }

    @Test
    fun iconChange_sendsImmediately() {
        gate.shouldSend(0, LampSendGate.Candidate(2, 100, false))
        assertTrue(gate.shouldSend(100, LampSendGate.Candidate(3, 100, false)))
    }

    @Test
    fun forceArrived_bypassesThrottle() {
        gate.shouldSend(0, LampSendGate.Candidate(2, 100, false))
        assertTrue(
            gate.shouldSend(
                100,
                LampSendGate.Candidate(16, 0, arrived = true, force = true)
            )
        )
    }
}
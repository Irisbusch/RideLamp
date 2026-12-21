package com.ikari.ridelamp

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LampPickPolicyTest {
    @Test
    fun noMemory_doesNotConnectRemembered() {
        assertFalse(LampPickPolicy.shouldConnectRemembered(null))
        assertFalse(LampPickPolicy.shouldConnectRemembered("  "))
    }

    @Test
    fun memory_connectsRemembered() {
        assertTrue(LampPickPolicy.shouldConnectRemembered("AA:BB:CC:DD:EE:01"))
    }

    @Test
    fun startScanMiss_asksPick() {
        assertTrue(LampPickPolicy.shouldAskPickAfterStartScan(foundRemembered = false))
        assertFalse(LampPickPolicy.shouldAskPickAfterStartScan(foundRemembered = true))
    }

    @Test
    fun threeReconnectMisses_asksPick() {
        assertFalse(LampPickPolicy.shouldAskPickAfterReconnectMisses(2))
        assertTrue(LampPickPolicy.shouldAskPickAfterReconnectMisses(3))
    }
}

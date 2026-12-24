package com.ikari.ridelamp

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LampScanGuardTest {
    private val guard = LampScanGuard()

    @Test
    fun firstMatchingResult_isAccepted() {
        val generation = guard.beginScan()
        assertTrue(guard.tryAcceptScanResult(generation))
    }

    @Test
    fun secondResultFromSameScan_isRejected() {
        val generation = guard.beginScan()
        assertTrue(guard.tryAcceptScanResult(generation))
        assertFalse(guard.tryAcceptScanResult(generation))
    }

    @Test
    fun staleGeneration_isRejected() {
        val generation = guard.beginScan()
        guard.invalidateScan()
        assertFalse(guard.tryAcceptScanResult(generation))
    }

    @Test
    fun connectWhileAlreadyConnecting_isRejected() {
        assertTrue(guard.tryBeginConnect())
        assertFalse(guard.tryBeginConnect())
    }

    @Test
    fun scanResultWhileConnecting_isRejected() {
        val generation = guard.beginScan()
        assertTrue(guard.tryBeginConnect())
        assertFalse(guard.tryAcceptScanResult(generation))
    }
}

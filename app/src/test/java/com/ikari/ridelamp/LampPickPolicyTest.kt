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

    @Test
    fun autoConnect_whenRememberedScanIdle() {
        assertTrue(
            LampPickPolicy.shouldAutoConnectOnScan(
                pickerOpen = false,
                connected = false,
                connectInFlight = false,
                rememberedAddress = "AA:BB:CC:DD:EE:01",
                scannedAddress = "aa:bb:cc:dd:ee:01",
            )
        )
    }

    @Test
    fun autoConnect_skipsWhenConnectInFlight() {
        assertFalse(
            LampPickPolicy.shouldAutoConnectOnScan(
                pickerOpen = false,
                connected = false,
                connectInFlight = true,
                rememberedAddress = "AA:BB:CC:DD:EE:01",
                scannedAddress = "AA:BB:CC:DD:EE:01",
            )
        )
    }

    @Test
    fun autoConnect_skipsWhenPickerOpenOrAlreadyConnected() {
        assertFalse(
            LampPickPolicy.shouldAutoConnectOnScan(
                pickerOpen = true,
                connected = false,
                connectInFlight = false,
                rememberedAddress = "AA:BB:CC:DD:EE:01",
                scannedAddress = "AA:BB:CC:DD:EE:01",
            )
        )
        assertFalse(
            LampPickPolicy.shouldAutoConnectOnScan(
                pickerOpen = false,
                connected = true,
                connectInFlight = false,
                rememberedAddress = "AA:BB:CC:DD:EE:01",
                scannedAddress = "AA:BB:CC:DD:EE:01",
            )
        )
    }

    @Test
    fun publishPickList_whenPickerOpenAfterConnectionChange() {
        assertTrue(LampPickPolicy.shouldPublishPickList(pickerOpen = true))
        assertFalse(LampPickPolicy.shouldPublishPickList(pickerOpen = false))
    }
}

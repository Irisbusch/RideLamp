package com.ikari.ridelamp

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class LampScanMatchTest {
    @Test
    fun matchesBikeFrontAndBikeFNames() {
        assertTrue(LampBleConfig.matchesAdvertisement("BikeFront", emptyList()))
        assertTrue(LampBleConfig.matchesAdvertisement("BikeF", emptyList()))
    }

    @Test
    fun matchesServiceUuidEvenWithoutName() {
        assertTrue(
            LampBleConfig.matchesAdvertisement(
                null,
                listOf(LampBleConfig.SERVICE_UUID)
            )
        )
    }

    @Test
    fun rejectsUnrelatedDevices() {
        assertFalse(LampBleConfig.matchesAdvertisement("RideLamp", emptyList()))
        assertFalse(
            LampBleConfig.matchesAdvertisement(
                "Other",
                listOf(UUID.fromString("0000fff0-0000-1000-8000-00805f9b34fb"))
            )
        )
    }
}

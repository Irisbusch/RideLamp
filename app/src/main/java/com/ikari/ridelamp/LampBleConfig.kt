package com.ikari.ridelamp

import java.util.UUID

object LampBleConfig {
    const val DEVICE_NAME_FRONT = "BikeFront"
    const val DEVICE_NAME_SHORT = "BikeF"
    val SERVICE_UUID: UUID = UUID.fromString("7a96e100-6e12-4c82-95d0-efcaefe042c1")
    val CONTROL_UUID: UUID = UUID.fromString("7a96e101-6e12-4c82-95d0-efcaefe042c1")
    val STATUS_UUID: UUID = UUID.fromString("7a96e102-6e12-4c82-95d0-efcaefe042c1")
    val CCC_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    fun matchesAdvertisement(name: String?, serviceUuids: Collection<UUID>): Boolean {
        if (name == DEVICE_NAME_FRONT || name == DEVICE_NAME_SHORT) return true
        return serviceUuids.contains(SERVICE_UUID)
    }
}

package com.ikari.ridelamp

import java.util.UUID

object LampBleConfig {
    const val DEVICE_NAME_PREFIX = "RideLamp"
    val SERVICE_UUID: UUID = UUID.fromString("0000fff0-0000-1000-8000-00805f9b34fb")
    val WRITE_CHAR_UUID: UUID = UUID.fromString("0000fff1-0000-1000-8000-00805f9b34fb")
}
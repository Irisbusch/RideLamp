package com.ikari.ridelamp

object LampPickPolicy {
    const val START_SCAN_TIMEOUT_MS = 11_000L
    const val RECONNECT_MISS_LIMIT = 3

    fun shouldConnectRemembered(savedAddress: String?): Boolean {
        return !savedAddress.isNullOrBlank()
    }

    fun shouldAskPickAfterStartScan(foundRemembered: Boolean): Boolean {
        return !foundRemembered
    }

    fun shouldAskPickAfterReconnectMisses(misses: Int): Boolean {
        return misses >= RECONNECT_MISS_LIMIT
    }

    fun shouldAutoConnectOnScan(
        pickerOpen: Boolean,
        connected: Boolean,
        connectInFlight: Boolean,
        rememberedAddress: String?,
        scannedAddress: String,
    ): Boolean {
        if (pickerOpen || connected || connectInFlight) return false
        if (!shouldConnectRemembered(rememberedAddress) || rememberedAddress == null) return false
        return scannedAddress.equals(rememberedAddress, ignoreCase = true)
    }

    fun shouldPublishPickList(pickerOpen: Boolean): Boolean {
        return pickerOpen
    }
}

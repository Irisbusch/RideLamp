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
}

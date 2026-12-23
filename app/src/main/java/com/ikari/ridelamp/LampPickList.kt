package com.ikari.ridelamp

object LampPickList {
    fun shouldRefresh(
        current: List<LampScanItem>,
        next: List<LampScanItem>,
        currentConnected: String?,
        nextConnected: String?,
    ): Boolean {
        return current != next || currentConnected != nextConnected
    }
}

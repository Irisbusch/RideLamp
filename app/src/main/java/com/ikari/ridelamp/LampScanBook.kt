package com.ikari.ridelamp

class LampScanBook {
    private val items = LinkedHashMap<String, LampScanItem>()

    @Synchronized
    fun upsert(address: String, name: String?): List<LampScanItem> {
        val trimmed = name?.trim().orEmpty()
        if (address.isBlank() || trimmed.isEmpty()) return snapshotLocked()
        items[address] = LampScanItem(address, trimmed)
        return snapshotLocked()
    }

    @Synchronized
    fun snapshot(): List<LampScanItem> = snapshotLocked()

    @Synchronized
    fun clear() {
        items.clear()
    }

    private fun snapshotLocked(): List<LampScanItem> = items.values.toList()
}

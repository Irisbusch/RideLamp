package com.ikari.ridelamp

data class LampScanUpsert(
    val items: List<LampScanItem>,
    val changed: Boolean,
)

class LampScanBook {
    private val items = LinkedHashMap<String, LampScanItem>()

    @Synchronized
    fun upsert(address: String, name: String?): List<LampScanItem> {
        return upsertDetailed(address, name).items
    }

    @Synchronized
    fun upsertDetailed(address: String, name: String?): LampScanUpsert {
        val trimmed = name?.trim().orEmpty()
        if (address.isBlank() || trimmed.isEmpty()) {
            return LampScanUpsert(snapshotLocked(), changed = false)
        }
        val existing = items[address]
        if (existing != null && existing.name == trimmed) {
            return LampScanUpsert(snapshotLocked(), changed = false)
        }
        items[address] = LampScanItem(address, trimmed)
        return LampScanUpsert(snapshotLocked(), changed = true)
    }

    @Synchronized
    fun snapshot(): List<LampScanItem> = snapshotLocked()

    @Synchronized
    fun clear() {
        items.clear()
    }

    private fun snapshotLocked(): List<LampScanItem> = items.values.toList()
}

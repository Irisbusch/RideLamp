package com.ikari.ridelamp

data class LampScanItem(
    val address: String,
    val name: String
) {
    fun displayLabel(among: List<LampScanItem>): String {
        val collide = among.count { it.name.equals(name, ignoreCase = true) } > 1
        if (!collide) return name
        val tail = address.takeLast(5)
        return "$name · $tail"
    }
}

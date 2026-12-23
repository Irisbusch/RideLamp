package com.ikari.ridelamp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LampScanBookTest {
    @Test
    fun upsert_ignoresBlankName() {
        val book = LampScanBook()
        val items = book.upsert("AA:BB:CC:DD:EE:01", "  ")
        assertTrue(items.isEmpty())
    }

    @Test
    fun upsert_dedupsByAddressAndKeepsLatestName() {
        val book = LampScanBook()
        book.upsert("AA:BB:CC:DD:EE:01", "Lamp A")
        val items = book.upsert("AA:BB:CC:DD:EE:01", "Lamp A2")
        assertEquals(1, items.size)
        assertEquals("Lamp A2", items[0].name)
    }

    @Test
    fun upsert_sameAddressAndName_reportsUnchanged() {
        val book = LampScanBook()
        val first = book.upsertDetailed("AA:BB:CC:DD:EE:01", "Lamp A")
        val second = book.upsertDetailed("AA:BB:CC:DD:EE:01", "Lamp A")
        assertTrue(first.changed)
        assertFalse(second.changed)
        assertEquals(first.items, second.items)
    }

    @Test
    fun pickList_skipsRefreshWhenItemsAndConnectionUnchanged() {
        val items = listOf(LampScanItem("AA:BB:CC:DD:EE:01", "Lamp A"))
        assertFalse(
            LampPickList.shouldRefresh(
                current = items,
                next = items.toList(),
                currentConnected = "AA:BB:CC:DD:EE:01",
                nextConnected = "AA:BB:CC:DD:EE:01",
            )
        )
        assertTrue(
            LampPickList.shouldRefresh(
                current = items,
                next = items + LampScanItem("AA:BB:CC:DD:EE:02", "Lamp B"),
                currentConnected = null,
                nextConnected = null,
            )
        )
        assertTrue(
            LampPickList.shouldRefresh(
                current = items,
                next = items,
                currentConnected = null,
                nextConnected = "AA:BB:CC:DD:EE:01",
            )
        )
        assertTrue(
            LampPickList.shouldRefresh(
                current = items,
                next = items,
                currentConnected = "AA:BB:CC:DD:EE:01",
                nextConnected = null,
            )
        )
    }

    @Test
    fun displayLabel_appendsAddressTailWhenNamesCollide() {
        val a = LampScanItem("AA:BB:CC:DD:EE:01", "Ride")
        val b = LampScanItem("AA:BB:CC:DD:EE:99", "Ride")
        val all = listOf(a, b)
        assertEquals("Ride · EE:01", a.displayLabel(all))
        assertEquals("Ride", a.displayLabel(listOf(a)))
    }
}

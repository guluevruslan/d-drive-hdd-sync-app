package photosync.app.ui

import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import photosync.core.ItemState
import photosync.core.MediaItem
import photosync.core.Overview

class PickerLogicTest {

    private fun item(
        id: Long,
        state: ItemState,
        folder: String = " DCIM/Camera/",
        takenMillis: Long? = null,
        modifiedMillis: Long = 1_700_000_000_000,
    ) = LibraryItem(
        MediaItem(
            id = id,
            name = "file$id.jpg",
            folder = folder,
            size = 100,
            modifiedMillis = modifiedMillis,
            takenMillis = takenMillis,
            addedMillis = modifiedMillis,
            mimeType = "image/jpeg",
        ),
        state,
    )

    private fun library(vararg items: LibraryItem) =
        Library(items.toList(), Overview(0, 0, 0, 0, 0, 0))

    private fun millis(zone: ZoneId, date: LocalDate, hour: Int, minute: Int = 0): Long =
        ZonedDateTime.of(date.year, date.monthValue, date.dayOfMonth, hour, minute, 0, 0, zone)
            .toInstant()
            .toEpochMilli()

    @Test
    fun filterPendingKeepsOnlyPending() {
        val items = listOf(
            item(1, ItemState.PENDING),
            item(2, ItemState.SENT),
            item(3, ItemState.EXCLUDED),
            item(4, ItemState.OTHER),
            item(5, ItemState.PENDING),
        )
        val result = filterItems(items, PickerTab.PENDING, null)
        assertEquals(listOf(1L, 5L), result.map { it.item.id })
    }

    @Test
    fun filterExcludedKeepsOnlyExcluded() {
        val items = listOf(
            item(1, ItemState.PENDING),
            item(2, ItemState.EXCLUDED),
            item(3, ItemState.OTHER),
            item(4, ItemState.EXCLUDED),
        )
        val result = filterItems(items, PickerTab.EXCLUDED, null)
        assertEquals(listOf(2L, 4L), result.map { it.item.id })
    }

    @Test
    fun filterAllKeepsEverythingInOrder() {
        val items = listOf(
            item(1, ItemState.SENT),
            item(2, ItemState.EXCLUDED),
            item(3, ItemState.PENDING),
            item(4, ItemState.OTHER),
        )
        val result = filterItems(items, PickerTab.ALL, null)
        assertEquals(listOf(1L, 2L, 3L, 4L), result.map { it.item.id })
    }

    @Test
    fun filterByFolderKeepsOrder() {
        val items = listOf(
            item(1, ItemState.PENDING, folder = "DCIM/Camera/"),
            item(2, ItemState.PENDING, folder = "Pictures/"),
            item(3, ItemState.SENT, folder = "DCIM/Camera/"),
            item(4, ItemState.EXCLUDED, folder = "DCIM/Camera/"),
        )
        val result = filterItems(items, PickerTab.ALL, "DCIM/Camera/")
        assertEquals(listOf(1L, 3L, 4L), result.map { it.item.id })

        val pendingInFolder = filterItems(items, PickerTab.PENDING, "DCIM/Camera/")
        assertEquals(listOf(1L), pendingInFolder.map { it.item.id })
    }

    @Test
    fun dayGroupsSplitsOnMidnightInGivenZone() {
        val utc = ZoneId.of("UTC")
        val day1 = LocalDate.of(2026, 3, 10)
        val day2 = LocalDate.of(2026, 3, 11)
        // 23:30 10 марта UTC — это уже 11 марта в Москве (UTC+3).
        val items = listOf(
            item(1, ItemState.PENDING, takenMillis = millis(utc, day1, 10)),
            item(2, ItemState.PENDING, takenMillis = millis(utc, day1, 23, 30)),
            item(3, ItemState.PENDING, takenMillis = millis(utc, day2, 0, 30)),
            item(4, ItemState.PENDING, takenMillis = millis(utc, day1, 12)),
        )
        val utcGroups = dayGroups(items, utc)
        assertEquals(
            listOf(day1 to listOf(1L, 2L), day2 to listOf(3L), day1 to listOf(4L)),
            utcGroups.map { (date, list) -> date to list.map { it.item.id } },
        )

        val moscow = ZoneId.of("Europe/Moscow")
        val moscowGroups = dayGroups(items, moscow)
        assertEquals(
            listOf(day1 to listOf(1L), day2 to listOf(2L, 3L), day1 to listOf(4L)),
            moscowGroups.map { (date, list) -> date to list.map { it.item.id } },
        )
    }

    @Test
    fun dayGroupsUsesModifiedWhenTakenMissing() {
        val utc = ZoneId.of("UTC")
        val day = LocalDate.of(2026, 1, 5)
        val items = listOf(
            item(1, ItemState.PENDING, takenMillis = null, modifiedMillis = millis(utc, day, 8)),
            item(2, ItemState.PENDING, takenMillis = 0L, modifiedMillis = millis(utc, day, 9)),
        )
        val groups = dayGroups(items, utc)
        assertEquals(1, groups.size)
        assertEquals(day, groups[0].first)
        assertEquals(listOf(1L, 2L), groups[0].second.map { it.item.id })
    }

    @Test
    fun selectableIsTrueExceptSent() {
        assertFalse(selectable(item(1, ItemState.SENT)))
        assertTrue(selectable(item(2, ItemState.PENDING)))
        assertTrue(selectable(item(3, ItemState.EXCLUDED)))
        assertTrue(selectable(item(4, ItemState.OTHER)))
    }
}

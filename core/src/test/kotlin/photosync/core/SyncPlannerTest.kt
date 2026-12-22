package photosync.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.ZoneId

class SyncPlannerTest {

    private val camera = "DCIM/Camera"
    private val other = "Pictures/Other"
    private val now = 1_700_000_000_000L
    private val start = now - 30 * DAY
    private val settings = SyncSettings(
        target = SyncSettings.Target.AUTO,
        driveAfterDays = 1,
        folders = setOf(camera),
        startFromMillis = start,
    )

    private fun item(
        id: Long = 1,
        folder: String = camera,
        size: Long = 100,
        modifiedMillis: Long = now - DAY,
        addedMillis: Long = start,
    ) = MediaItem(
        id = id,
        name = "IMG_$id.jpg",
        folder = folder,
        size = size,
        modifiedMillis = modifiedMillis,
        takenMillis = null,
        addedMillis = addedMillis,
        mimeType = "image/jpeg",
    )

    private fun record(
        mediaId: Long = 1,
        size: Long = 100,
        modifiedMillis: Long = now - DAY,
        firstSeenMillis: Long = start,
        sha256: String? = "hash",
        piUploaded: Boolean = false,
        driveUploaded: Boolean = false,
        excluded: Boolean = false,
        forced: Boolean = false,
    ) = SyncRecord(mediaId, size, modifiedMillis, firstSeenMillis, sha256, piUploaded, driveUploaded, excluded, forced)

    private fun reconcile(items: List<MediaItem>, records: List<SyncRecord>, at: Long = now) =
        SyncPlanner.reconcile(items, records, settings, at)

    // --- reconcile ---

    @Test
    fun `new suitable file gets a record`() {
        val result = reconcile(listOf(item()), emptyList())
        assertEquals(listOf<Long>(), result.delete)
        assertEquals(1, result.put.size)
        val created = result.put.single()
        assertEquals(1L, created.mediaId)
        assertEquals(100L, created.size)
        assertEquals(now - DAY, created.modifiedMillis)
        assertEquals(now, created.firstSeenMillis, "firstSeen — момент сверки")
        assertEquals(null, created.sha256)
        assertFalse(created.piUploaded)
        assertFalse(created.driveUploaded)
    }

    @Test
    fun `changed size resets the record`() {
        val result = reconcile(listOf(item(size = 200)), listOf(record(size = 100)))
        assertEquals(emptyList<Long>(), result.delete)
        val reset = result.put.single()
        assertEquals(200L, reset.size, "размер берётся из файла")
        assertEquals(now - DAY, reset.modifiedMillis)
        assertEquals(now, reset.firstSeenMillis, "firstSeen новый")
        assertEquals(null, reset.sha256, "хеш обнулён")
        assertFalse(reset.piUploaded, "статусы обнулены")
        assertFalse(reset.driveUploaded, "статусы обнулены")
    }

    @Test
    fun `changed modification time resets the record`() {
        val result = reconcile(listOf(item(modifiedMillis = now)), listOf(record(modifiedMillis = now - DAY)))
        val reset = result.put.single()
        assertEquals(now, reset.modifiedMillis)
        assertEquals(now, reset.firstSeenMillis)
        assertEquals(null, reset.sha256)
    }

    @Test
    fun `record of a vanished file is deleted even from an unselected folder`() {
        val result = reconcile(emptyList(), listOf(record(mediaId = 7)))
        assertEquals(listOf(7L), result.delete)
        assertEquals(emptyList<SyncRecord>(), result.put)
    }

    @Test
    fun `file from an unselected folder gets no record`() {
        val result = reconcile(listOf(item(folder = other)), emptyList())
        assertEquals(Reconciliation(emptyList(), emptyList()), result)
    }

    @Test
    fun `record of an unselected folder is kept when file matches`() {
        val kept = record()
        val result = reconcile(listOf(item(folder = other)), listOf(kept))
        assertEquals(Reconciliation(emptyList(), emptyList()), result)
    }

    @Test
    fun `file before the start date gets no record and one on the start date gets it`() {
        val before = item(id = 1, addedMillis = start - 1)
        val exact = item(id = 2, addedMillis = start)
        val result = reconcile(listOf(before, exact), emptyList())
        assertEquals(1, result.put.size, "только файл, добавленный ровно в дату начала")
        assertEquals(2L, result.put.single().mediaId)
    }

    @Test
    fun `record before the start date is kept when file matches`() {
        val kept = record(mediaId = 1)
        val result = reconcile(listOf(item(addedMillis = start - 1)), listOf(kept))
        assertEquals(Reconciliation(emptyList(), emptyList()), result)
    }

    @Test
    fun `unchanged state gives an empty reconciliation`() {
        val kept = record()
        val result = reconcile(listOf(item()), listOf(kept))
        assertEquals(Reconciliation(emptyList(), emptyList()), result)
    }

    @Test
    fun `changed file in an unselected folder is still reset`() {
        val result = reconcile(listOf(item(folder = other, size = 999)), listOf(record(size = 100)))
        val reset = result.put.single()
        assertEquals(999L, reset.size)
        assertEquals(now, reset.firstSeenMillis)
    }

    // --- waiting ---

    @Test
    fun `waiting is ordered by added time then id`() {
        val old = item(id = 10, addedMillis = start)
        val middleA = item(id = 3, addedMillis = start + DAY)
        val middleB = item(id = 2, addedMillis = start + DAY)
        val fresh = item(id = 7, addedMillis = start + 2 * DAY)
        val records = listOf(old, middleA, middleB, fresh).map { record(mediaId = it.id) }

        val result = SyncPlanner.waiting(listOf(fresh, middleB, old, middleA), records, settings)

        assertEquals(listOf(10L, 2L, 3L, 7L), result.map { it.first.id })
    }

    @Test
    fun `files uploaded to pi or drive are not waiting`() {
        val items = listOf(item(id = 1), item(id = 2), item(id = 3))
        val records = listOf(
            record(mediaId = 1, piUploaded = true),
            record(mediaId = 2, driveUploaded = true),
            record(mediaId = 3),
        )
        assertEquals(listOf(3L), SyncPlanner.waiting(items, records, settings).map { it.first.id })
    }

    @Test
    fun `removing and restoring a folder hides and shows the file without losing the record`() {
        val items = listOf(item(folder = camera))
        val records = listOf(record())

        val hidden = SyncPlanner.waiting(items.map { it.copy(folder = other) }, records, settings)
        assertEquals(emptyList<Pair<MediaItem, SyncRecord>>(), hidden, "папку сняли — не ждёт")

        val shown = SyncPlanner.waiting(items, records, settings)
        assertEquals(listOf(1L), shown.map { it.first.id }, "вернули — ждёт, запись цела")
        assertEquals(
            Reconciliation(emptyList(), emptyList()),
            SyncPlanner.reconcile(items, records, settings, now),
            "сверка запись не трогала",
        )
    }

    @Test
    fun `file without a record is not waiting`() {
        assertEquals(emptyList<Pair<MediaItem, SyncRecord>>(), SyncPlanner.waiting(listOf(item()), emptyList(), settings))
    }

    @Test
    fun `excluded file is not waiting`() {
        val items = listOf(item(id = 1), item(id = 2))
        val records = listOf(
            record(mediaId = 1, excluded = true),
            record(mediaId = 2),
        )
        assertEquals(listOf(2L), SyncPlanner.waiting(items, records, settings).map { it.first.id })
    }

    @Test
    fun `forced file outside folders and older than start date is waiting`() {
        val outside = item(id = 1, folder = other)
        val old = item(id = 2, addedMillis = start - DAY)
        val records = listOf(
            record(mediaId = 1, forced = true),
            record(mediaId = 2, forced = true),
        )
        val result = SyncPlanner.waiting(listOf(outside, old), records, settings)
        assertEquals(setOf(1L, 2L), result.map { it.first.id }.toSet())
    }

    @Test
    fun `reset keeps excluded and forced and clears uploadedAtMillis`() {
        val kept = record(excluded = true, forced = true).copy(mediaId = 1, uploadedAtMillis = now)
        val result = reconcile(listOf(item(id = 1, size = 200)), listOf(kept))
        val reset = result.put.single()
        assertTrue(reset.excluded, "excluded сохраняется")
        assertTrue(reset.forced, "forced сохраняется")
        assertEquals(null, reset.uploadedAtMillis, "uploadedAtMillis обнулён")
    }

    // --- isDueForDrive ---

    @Test
    fun `calendar day boundary counts as a whole day`() {
        // вчера 23:50 и сейчас 00:10 следующего дня — разница местных дат 1 день
        val zone = ZoneId.of("Europe/Moscow")
        val firstSeen = local(zone, 2025, 1, 10, 23, 50)
        val nowTime = local(zone, 2025, 1, 11, 0, 10)
        val rec = record(firstSeenMillis = firstSeen)
        assertTrue(SyncPlanner.isDueForDrive(rec, 1, nowTime, zone), "сутки по календарю прошли")
    }

    @Test
    fun `not due when both timestamps fall on the same local date`() {
        val zone = ZoneId.of("Europe/Moscow")
        val firstSeen = local(zone, 2025, 1, 10, 8, 0)
        val nowTime = local(zone, 2025, 1, 10, 22, 0)
        assertFalse(SyncPlanner.isDueForDrive(record(firstSeenMillis = firstSeen), 1, nowTime, zone))
    }

    @Test
    fun `zero days is always due`() {
        val zone = ZoneId.of("UTC")
        val firstSeen = local(zone, 2025, 1, 10, 23, 0)
        val nowTime = local(zone, 2025, 1, 10, 23, 30)
        assertTrue(SyncPlanner.isDueForDrive(record(firstSeenMillis = firstSeen), 0, nowTime, zone))
    }

    @Test
    fun `dates are taken in the given zone not utc`() {
        val tokyo = ZoneId.of("Asia/Tokyo")
        // 00:30 по Токио = 15:30 предыдущего дня UTC
        val firstSeen = local(ZoneId.of("UTC"), 2025, 1, 9, 15, 30)
        val nowTime = local(ZoneId.of("UTC"), 2025, 1, 10, 15, 30)
        assertTrue(
            SyncPlanner.isDueForDrive(record(firstSeenMillis = firstSeen), 1, nowTime, tokyo),
            "по Токио это уже 10-е и 11-е",
        )
        val lateFirstSeen = local(ZoneId.of("UTC"), 2025, 1, 9, 20, 0) // в Токио ещё 10-е 05:00
        val earlyNow = local(ZoneId.of("UTC"), 2025, 1, 10, 10, 0) // в Токио ещё 10-е 19:00
        assertFalse(
            SyncPlanner.isDueForDrive(record(firstSeenMillis = lateFirstSeen), 1, earlyNow, tokyo),
            "в Токио обе даты — 10-е",
        )
    }

    private fun local(zone: ZoneId, year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
        java.time.LocalDateTime.of(year, month, day, hour, minute).atZone(zone).toInstant().toEpochMilli()

    private companion object {
        const val DAY = 24 * 60 * 60 * 1000L
    }
}

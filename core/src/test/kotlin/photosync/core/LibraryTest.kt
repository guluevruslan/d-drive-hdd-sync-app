package photosync.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LibraryTest {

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
        uploadedAtMillis: Long? = null,
    ) = SyncRecord(
        mediaId, size, modifiedMillis, firstSeenMillis, sha256,
        piUploaded, driveUploaded, excluded, forced, uploadedAtMillis,
    )

    // --- state ---

    @Test
    fun `state covers all four states`() {
        assertEquals(
            ItemState.SENT,
            SyncPlanner.state(item(1), record(mediaId = 1, piUploaded = true), settings),
        )
        assertEquals(
            ItemState.SENT,
            SyncPlanner.state(item(2), record(mediaId = 2, driveUploaded = true), settings),
        )
        assertEquals(
            ItemState.PENDING,
            SyncPlanner.state(item(3), record(mediaId = 3), settings),
        )
        assertEquals(
            ItemState.OTHER,
            SyncPlanner.state(item(4, folder = other), record(mediaId = 4), settings),
        )
        assertEquals(
            ItemState.EXCLUDED,
            SyncPlanner.state(item(5), record(mediaId = 5, excluded = true), settings),
        )
    }

    @Test
    fun `stale record with different size or modification time is not sent`() {
        assertEquals(
            ItemState.PENDING,
            SyncPlanner.state(
                item(size = 200),
                record(piUploaded = true, size = 100),
                settings,
            ),
        )
        assertEquals(
            ItemState.PENDING,
            SyncPlanner.state(
                item(modifiedMillis = now),
                record(piUploaded = true, modifiedMillis = now - DAY),
                settings,
            ),
        )
    }

    @Test
    fun `forced makes pending a file outside folders and older than start date`() {
        val outside = item(id = 1, folder = other, addedMillis = start)
        assertEquals(
            ItemState.PENDING,
            SyncPlanner.state(outside, record(mediaId = 1, forced = true), settings),
        )
        val old = item(id = 2, folder = camera, addedMillis = start - DAY)
        assertEquals(
            ItemState.PENDING,
            SyncPlanner.state(old, record(mediaId = 2, forced = true), settings),
        )
    }

    @Test
    fun `excluded wins over forced and suitable`() {
        assertEquals(
            ItemState.EXCLUDED,
            SyncPlanner.state(item(), record(excluded = true, forced = true), settings),
        )
    }

    @Test
    fun `file without record in an unselected folder is other`() {
        assertEquals(
            ItemState.OTHER,
            SyncPlanner.state(item(folder = other), null, settings),
        )
        assertEquals(ItemState.PENDING, SyncPlanner.state(item(), null, settings))
    }

    // --- overview ---

    @Test
    fun `overview counts every state and ignores records without files`() {
        val week = 7L * 24 * 3600 * 1000
        val items = listOf(
            item(id = 1, size = 10),
            item(id = 2, size = 20),
            item(id = 3, size = 30, folder = other, addedMillis = start - DAY),
            item(id = 4, size = 40),
            item(id = 5, size = 50),
            item(id = 6, size = 60),
            item(id = 7, size = 70),
        )
        val records = listOf(
            record(mediaId = 1, size = 10),
            record(mediaId = 2, size = 20),
            record(mediaId = 3, size = 30),
            record(mediaId = 4, size = 40, excluded = true),
            record(mediaId = 5, size = 50, piUploaded = true, uploadedAtMillis = now - week),
            record(mediaId = 6, size = 60, piUploaded = true, driveUploaded = true, uploadedAtMillis = now - 1),
            record(mediaId = 7, size = 70, driveUploaded = true, uploadedAtMillis = now - week - 1),
            record(mediaId = 99, piUploaded = true, uploadedAtMillis = now),
        )

        val overview = SyncPlanner.overview(items, records, settings, now)

        assertEquals(2, overview.pendingCount)
        assertEquals(30L, overview.pendingBytes)
        assertEquals(2, overview.onPi, "файлы 5 и 6, файл 99 без файла не считается")
        assertEquals(1, overview.viaDrive, "файл 7; файл 6 уже на Pi")
        assertEquals(2, overview.lastWeek, "файл 5 на границе 7 суток включительно, файл 7 на 1 мс старше")
        assertEquals(1, overview.excluded)
    }

    // --- mark ---

    @Test
    fun `send marks record and creates one for file without record`() {
        val withRecord = SyncPlanner.mark(
            listOf(item(1)),
            listOf(record(mediaId = 1, excluded = true)),
            setOf(1L),
            Mark.SEND,
            now,
        ).single()
        assertFalse(withRecord.excluded)
        assertTrue(withRecord.forced)

        val created = SyncPlanner.mark(listOf(item(2)), emptyList(), setOf(2L), Mark.SEND, now).single()
        assertEquals(2L, created.mediaId)
        assertEquals(100L, created.size)
        assertEquals(now - DAY, created.modifiedMillis)
        assertEquals(now, created.firstSeenMillis)
        assertEquals(null, created.sha256)
        assertFalse(created.piUploaded)
        assertFalse(created.driveUploaded)
        assertFalse(created.excluded)
        assertTrue(created.forced)
    }

    @Test
    fun `exclude marks record and creates one for file without record`() {
        val withRecord = SyncPlanner.mark(
            listOf(item(1)),
            listOf(record(mediaId = 1, forced = true)),
            setOf(1L),
            Mark.EXCLUDE,
            now,
        ).single()
        assertTrue(withRecord.excluded)
        assertFalse(withRecord.forced)

        val created = SyncPlanner.mark(listOf(item(2)), emptyList(), setOf(2L), Mark.EXCLUDE, now).single()
        assertTrue(created.excluded)
        assertFalse(created.forced)
    }

    @Test
    fun `include only works for excluded record`() {
        val included = SyncPlanner.mark(
            listOf(item(1)),
            listOf(record(mediaId = 1, excluded = true)),
            setOf(1L),
            Mark.INCLUDE,
            now,
        ).single()
        assertFalse(included.excluded)

        assertEquals(
            emptyList<SyncRecord>(),
            SyncPlanner.mark(listOf(item(2)), emptyList(), setOf(2L), Mark.INCLUDE, now),
            "без записи — ничего",
        )
        assertEquals(
            emptyList<SyncRecord>(),
            SyncPlanner.mark(listOf(item(3)), listOf(record(mediaId = 3)), setOf(3L), Mark.INCLUDE, now),
            "запись без excluded — ничего",
        )
    }

    @Test
    fun `sent file is not changed by any mark`() {
        val records = listOf(record(mediaId = 1, piUploaded = true))
        for (mark in Mark.values()) {
            assertEquals(
                emptyList<SyncRecord>(),
                SyncPlanner.mark(listOf(item(1)), records, setOf(1L), mark, now),
                "SENT не меняется пометкой $mark",
            )
        }
    }

    @Test
    fun `unknown id is skipped and unchanged records are not returned`() {
        val items = listOf(item(1), item(2))
        val records = listOf(record(mediaId = 1, forced = true), record(mediaId = 2))
        val result = SyncPlanner.mark(items, records, setOf(1L, 2L, 3L), Mark.SEND, now)
        assertEquals(listOf(2L), result.map { it.mediaId }, "id 3 нет в items, запись 1 уже forced")

        assertEquals(
            emptyList<SyncRecord>(),
            SyncPlanner.mark(listOf(item(3)), emptyList(), setOf(99L), Mark.EXCLUDE, now),
        )
    }

    private companion object {
        const val DAY = 24 * 60 * 60 * 1000L
    }
}

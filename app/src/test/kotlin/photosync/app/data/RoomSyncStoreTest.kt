package photosync.app.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import photosync.core.SyncRecord

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class RoomSyncStoreTest {
    private lateinit var db: SyncDatabase
    private lateinit var store: RoomSyncStore

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            SyncDatabase::class.java,
        )
            .allowMainThreadQueries()
            .build()
        store = RoomSyncStore(db.recordDao())
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun record(
        mediaId: Long = 1L,
        size: Long = 42L,
        modifiedMillis: Long = 1_700_000_000_000L,
        firstSeenMillis: Long = 1_700_000_100_000L,
        sha256: String? = "abc123",
        piUploaded: Boolean = false,
        driveUploaded: Boolean = false,
    ) = SyncRecord(mediaId, size, modifiedMillis, firstSeenMillis, sha256, piUploaded, driveUploaded)

    @Test
    fun putAndReadAllFields() {
        store.put(record(sha256 = null, piUploaded = true))
        store.put(
            record(
                mediaId = 2L,
                size = 1_000_000L,
                modifiedMillis = 1_600_000_000_000L,
                firstSeenMillis = 1_600_000_001_000L,
                sha256 = "deadbeef",
                driveUploaded = true,
            )
        )

        val all = store.all().sortedBy { it.mediaId }
        assertEquals(2, all.size)

        assertEquals(record(sha256 = null, piUploaded = true), all[0])
        assertNull(all[0].sha256)
        assertTrue(all[0].piUploaded)
        assertFalse(all[0].driveUploaded)

        assertEquals(
            record(
                mediaId = 2L,
                size = 1_000_000L,
                modifiedMillis = 1_600_000_000_000L,
                firstSeenMillis = 1_600_000_001_000L,
                sha256 = "deadbeef",
                driveUploaded = true,
            ),
            all[1],
        )
        assertEquals("deadbeef", all[1].sha256)
    }

    @Test
    fun putAgainReplacesRecord() {
        store.put(record(piUploaded = true))
        store.put(record(sha256 = "newhash", piUploaded = false, driveUploaded = true))

        val all = store.all()
        assertEquals(1, all.size)
        assertEquals(record(sha256 = "newhash", driveUploaded = true), all[0])
    }

    @Test
    fun deleteRemovesRecord() {
        store.put(record(mediaId = 1L))
        store.put(record(mediaId = 2L))

        store.delete(1L)

        val all = store.all()
        assertEquals(1, all.size)
        assertEquals(2L, all[0].mediaId)
    }

    @Test
    fun deleteMissingIdIsNoOp() {
        store.put(record(mediaId = 1L))

        store.delete(999L)

        assertEquals(1, store.all().size)
    }
}

package photosync.app.data

import android.database.sqlite.SQLiteDatabase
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
        excluded: Boolean = false,
        forced: Boolean = false,
        uploadedAtMillis: Long? = null,
    ) = SyncRecord(
        mediaId, size, modifiedMillis, firstSeenMillis, sha256, piUploaded, driveUploaded,
        excluded, forced, uploadedAtMillis,
    )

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

    @Test
    fun putAndReadNewFields() {
        store.put(record(excluded = true, forced = true, uploadedAtMillis = 42L))

        val all = store.all()
        assertEquals(1, all.size)
        assertEquals(record(excluded = true, forced = true, uploadedAtMillis = 42L), all[0])
        assertTrue(all[0].excluded)
        assertTrue(all[0].forced)
        assertEquals(42L, all[0].uploadedAtMillis)
    }

    @Test
    fun migration1To2KeepsRowAndDefaults() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val file = context.getDatabasePath("migrate.db")
        file.parentFile?.mkdirs()
        file.delete()

        val v1 = SQLiteDatabase.openOrCreateDatabase(file, null)
        v1.execSQL(
            "CREATE TABLE IF NOT EXISTS `sync_records` (" +
                "`mediaId` INTEGER NOT NULL, `size` INTEGER NOT NULL, " +
                "`modifiedMillis` INTEGER NOT NULL, `firstSeenMillis` INTEGER NOT NULL, " +
                "`sha256` TEXT, `piUploaded` INTEGER NOT NULL, " +
                "`driveUploaded` INTEGER NOT NULL, PRIMARY KEY(`mediaId`))"
        )
        v1.execSQL(
            "INSERT INTO `sync_records` " +
                "(mediaId, size, modifiedMillis, firstSeenMillis, sha256, piUploaded, driveUploaded) " +
                "VALUES (7, 100, 5, 6, 'ab', 1, 0)"
        )
        v1.version = 1
        v1.close()

        val migrated = Room.databaseBuilder(context, SyncDatabase::class.java, "migrate.db")
            .addMigrations(SyncDatabase.MIGRATION_1_2)
            .allowMainThreadQueries()
            .build()
        try {
            val all = migrated.recordDao().all()
            assertEquals(1, all.size)
            assertEquals(
                SyncRecord(
                    mediaId = 7L,
                    size = 100L,
                    modifiedMillis = 5L,
                    firstSeenMillis = 6L,
                    sha256 = "ab",
                    piUploaded = true,
                    driveUploaded = false,
                ),
                all[0].toRecord(),
            )
            assertFalse(all[0].excluded)
            assertFalse(all[0].forced)
            assertNull(all[0].uploadedAtMillis)
        } finally {
            migrated.close()
        }
    }
}

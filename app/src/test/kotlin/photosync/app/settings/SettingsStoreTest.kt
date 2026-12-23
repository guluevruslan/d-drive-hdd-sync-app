package photosync.app.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import photosync.app.media.CAMERA_FOLDER
import photosync.core.PiConfig
import photosync.core.SyncSettings

class SettingsStoreTest {
    private companion object {
        const val PI_URL = "http://192.168.1.10:8080"
        const val ARCHIVE_ID = "archive-1"
        const val TOKEN = "secret-token-value"
        const val CLOCK_MILLIS = 1_700_000_000_000L
        const val LATER_MILLIS = CLOCK_MILLIS + 86_400_000L
    }

    /** Часы, которые можно переводить между savePi. */
    private class MutableClock(var millis: Long) : Clock() {
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId?): Clock = this
        override fun instant(): Instant = Instant.ofEpochMilli(millis)
    }

    private class FakeCipher : TokenCipher {
        var failDecrypt = false
        override fun encrypt(text: String): String = "enc:" + text.reversed()
        override fun decrypt(data: String): String? {
            if (failDecrypt || !data.startsWith("enc:")) return null
            return data.removePrefix("enc:").reversed()
        }
    }

    private lateinit var file: File
    private lateinit var scope: CoroutineScope
    private lateinit var dataStore: DataStore<Preferences>
    private lateinit var cipher: FakeCipher
    private lateinit var clock: MutableClock
    private lateinit var store: SettingsStore

    @Before
    fun setUp() {
        file = File.createTempFile("settings", ".preferences_pb")
        file.deleteOnExit()
        scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        dataStore = PreferenceDataStoreFactory.create(scope = scope) { file }
        cipher = FakeCipher()
        clock = MutableClock(CLOCK_MILLIS)
        store = SettingsStore(dataStore, cipher, clock)
    }

    @After
    fun tearDown() {
        scope.cancel()
        file.delete()
    }

    private fun piConfig(archiveId: String = ARCHIVE_ID) =
        PiConfig(PI_URL.toHttpUrl(), TOKEN, archiveId)

    @Test
    fun defaults() = runBlocking {
        val s = store.settings.first()

        assertEquals(AppSettings(), s)
        assertEquals(SyncSettings.Target.AUTO, s.target)
        assertEquals(1, s.driveAfterDays)
        assertEquals(setOf(CAMERA_FOLDER), s.folders)
        assertFalse(s.requireCharging)
        assertFalse(s.driveEnabled)
        assertFalse(s.driveNeedsSignIn)
        assertNull(s.startFromMillis)
        assertFalse(s.isPiConfigured)
        assertNull(s.toSyncSettings())
        assertNull(s.knownFolders)
        assertNull(store.piConfig())
    }

    @Test
    fun driveFlagsStoredAndReadBack() = runBlocking {
        store.update { it.copy(driveEnabled = true, driveNeedsSignIn = true) }

        val s = store.settings.first()
        assertTrue(s.driveEnabled)
        assertTrue(s.driveNeedsSignIn)

        store.update { it.copy(driveEnabled = false, driveNeedsSignIn = false) }
        val reset = store.settings.first()
        assertFalse(reset.driveEnabled)
        assertFalse(reset.driveNeedsSignIn)
    }

    @Test
    fun debugLogStoredAndReadBack() = runBlocking {
        assertFalse(store.settings.first().debugLog)

        store.update { it.copy(debugLog = true) }
        assertTrue(store.settings.first().debugLog)

        store.update { it.copy(debugLog = false) }
        assertFalse(store.settings.first().debugLog)
    }

    @Test
    fun knownFoldersStoredAndReadBack() = runBlocking {
        store.update { it.copy(knownFolders = setOf("DCIM/Camera/", "DCIM/Other/")) }

        val expected = setOf("DCIM/Camera/", "DCIM/Other/")
        assertEquals(expected, store.settings.first().knownFolders)

        // null — ключа нет, а не пустое множество.
        store.update { it.copy(knownFolders = null) }
        assertNull(store.settings.first().knownFolders)
    }

    @Test
    fun emptyKnownFoldersIsNotEmptyNull() = runBlocking {
        store.update { it.copy(knownFolders = emptySet()) }
        assertEquals(emptySet<String>(), store.settings.first().knownFolders)
    }

    @Test
    fun savePiAndReadAllFields() = runBlocking {
        store.savePi(piConfig())
        store.update {
            it.copy(
                target = SyncSettings.Target.PI_ONLY,
                driveAfterDays = 5,
                folders = setOf("DCIM/Other/"),
                requireCharging = true,
            )
        }

        val s = store.settings.first()
        assertEquals(SyncSettings.Target.PI_ONLY, s.target)
        assertEquals(5, s.driveAfterDays)
        assertEquals(setOf("DCIM/Other/"), s.folders)
        assertTrue(s.requireCharging)
        assertEquals(CLOCK_MILLIS, s.startFromMillis)
        assertEquals(PI_URL.toHttpUrl().toString(), s.piUrl)
        assertEquals(ARCHIVE_ID, s.archiveId)
        assertTrue(s.isPiConfigured)

        val expected = SyncSettings(
            SyncSettings.Target.PI_ONLY,
            5,
            setOf("DCIM/Other/"),
            CLOCK_MILLIS,
        )
        assertEquals(expected, s.toSyncSettings())

        val pi = store.piConfig()
        assertNotNull(pi)
        assertEquals(PI_URL.toHttpUrl(), pi!!.baseUrl)
        assertEquals(ARCHIVE_ID, pi.archiveId)
        assertEquals(TOKEN, pi.token)
    }

    @Test
    fun savePiSetsStartFromOnceAndKeepsIt() = runBlocking {
        store.savePi(piConfig(archiveId = "first"))
        clock.millis = LATER_MILLIS
        store.savePi(piConfig(archiveId = "second"))

        val s = store.settings.first()
        assertEquals(CLOCK_MILLIS, s.startFromMillis)
        assertEquals("second", s.archiveId)
        assertEquals(TOKEN, store.piConfig()!!.token)
    }

    @Test
    fun updateDoesNotChangePiAndClampsDriveAfterDays() = runBlocking {
        store.savePi(piConfig())
        store.update {
            it.copy(
                target = SyncSettings.Target.DRIVE_ONLY,
                driveAfterDays = 999,
                piUrl = "http://evil.example",
                archiveId = "evil",
            )
        }

        val s = store.settings.first()
        assertEquals(PI_URL.toHttpUrl().toString(), s.piUrl)
        assertEquals(ARCHIVE_ID, s.archiveId)
        assertEquals(SyncSettings.Target.DRIVE_ONLY, s.target)
        assertEquals(365, s.driveAfterDays)
        assertEquals(TOKEN, store.piConfig()!!.token)

        store.update { it.copy(driveAfterDays = -5) }
        assertEquals(0, store.settings.first().driveAfterDays)
    }

    @Test
    fun decryptFailureMeansNoPiConfig() = runBlocking {
        store.savePi(piConfig())
        cipher.failDecrypt = true

        assertNull(store.piConfig())
        // Адрес Pi при этом виден — не настроен только токен.
        assertTrue(store.settings.first().isPiConfigured)
    }

    @Test
    fun corruptTokenMeansNoPiConfig() = runBlocking {
        store.savePi(piConfig())
        dataStore.edit { it[stringPreferencesKey("token")] = "not-a-ciphertext" }

        assertNull(store.piConfig())
    }

    @Test
    fun tokenNotStoredInPlainText() = runBlocking {
        store.savePi(piConfig())

        val content = String(file.readBytes(), Charsets.ISO_8859_1)
        assertFalse(content.contains(TOKEN))
        assertNotNull(store.piConfig())
        assertEquals(TOKEN, store.piConfig()!!.token)
    }

    @Test
    fun forgetPiForgetsConnectionButKeepsSettings() = runBlocking {
        store.savePi(piConfig())
        store.update { it.copy(target = SyncSettings.Target.PI_ONLY) }

        store.forgetPi()

        val s = store.settings.first()
        assertNull(s.piUrl)
        assertNull(s.archiveId)
        assertFalse(s.isPiConfigured)
        assertNull(store.piConfig())
        assertEquals(SyncSettings.Target.PI_ONLY, s.target)
        assertEquals(CLOCK_MILLIS, s.startFromMillis)
    }

    @Test
    fun unknownTargetReadsAsAuto() = runBlocking {
        store.update { it.copy(target = SyncSettings.Target.DRIVE_ONLY) }
        dataStore.edit { it[stringPreferencesKey("target")] = "SOMETHING_ELSE" }

        assertEquals(SyncSettings.Target.AUTO, store.settings.first().target)
    }
}

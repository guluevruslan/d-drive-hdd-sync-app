package photosync.app.sync

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import photosync.core.PingResult
import photosync.core.StopReason
import photosync.core.SyncReport

class SyncStatusStoreTest {
    private companion object {
        const val FINISHED_AT = 1_700_000_000_000L
        const val EARLIER = 1_690_000_000_000L
    }

    private lateinit var file: File
    private lateinit var scope: CoroutineScope
    private lateinit var dataStore: DataStore<Preferences>
    private lateinit var store: SyncStatusStore

    @Before
    fun setUp() {
        file = File.createTempFile("status", ".preferences_pb")
        file.deleteOnExit()
        scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        dataStore = PreferenceDataStoreFactory.create(scope = scope) { file }
        store = SyncStatusStore(dataStore)
    }

    @After
    fun tearDown() {
        scope.cancel()
        file.delete()
    }

    private fun okStatus(
        finishedAtMillis: Long = FINISHED_AT,
        lastSuccessMillis: Long? = null,
    ) = SyncStatus(
        finishedAtMillis = finishedAtMillis,
        result = RunResult.OK,
        sentToPi = 3,
        sentToDrive = 2,
        alreadyThere = 5,
        failed = 0,
        waiting = 0,
        ping = PingResult.HOME,
        stop = null,
        lastSuccessMillis = lastSuccessMillis,
    )

    @Test
    fun emptyStorageIsNull() = runBlocking {
        assertNull(store.status.first())
    }

    @Test
    fun saveAndReadAllFields() = runBlocking {
        store.save(
            SyncStatus(
                finishedAtMillis = FINISHED_AT,
                result = RunResult.MEDIA_UNAVAILABLE,
                sentToPi = 1,
                sentToDrive = 2,
                alreadyThere = 3,
                failed = 4,
                waiting = 5,
                ping = PingResult.UNREACHABLE,
                stop = StopReason.NO_SPACE,
            )
        )

        assertEquals(
            SyncStatus(
                finishedAtMillis = FINISHED_AT,
                result = RunResult.MEDIA_UNAVAILABLE,
                sentToPi = 1,
                sentToDrive = 2,
                alreadyThere = 3,
                failed = 4,
                waiting = 5,
                ping = PingResult.UNREACHABLE,
                stop = StopReason.NO_SPACE,
                lastSuccessMillis = null,
            ),
            store.status.first(),
        )
    }

    @Test
    fun toStatusMapsReportAsOk() = runBlocking {
        val report = SyncReport(
            sentToPi = 7,
            sentToDrive = 1,
            alreadyThere = 2,
            failed = 0,
            waiting = 0,
            ping = PingResult.HOME,
            stop = null,
        )

        val status = report.toStatus(FINISHED_AT)

        assertEquals(RunResult.OK, status.result)
        assertEquals(FINISHED_AT, status.finishedAtMillis)
        assertEquals(7, status.sentToPi)
        assertEquals(1, status.sentToDrive)
        assertEquals(2, status.alreadyThere)
        assertEquals(PingResult.HOME, status.ping)
        assertNull(status.stop)

        // Хранилище само выставляет lastSuccessMillis для успешного прохода.
        store.save(status)
        assertEquals(status.copy(lastSuccessMillis = FINISHED_AT), store.status.first())
    }

    @Test
    fun lastSuccessSetOnFullySuccessfulRun() = runBlocking {
        store.save(okStatus())
        val saved = store.status.first()!!
        assertEquals(FINISHED_AT, saved.lastSuccessMillis)
    }

    @Test
    fun lastSuccessKeptOnFailedAndWaitingRuns() = runBlocking {
        store.save(okStatus())

        store.save(okStatus(finishedAtMillis = FINISHED_AT + 1).copy(result = RunResult.FAILED))
        assertEquals(FINISHED_AT, store.status.first()!!.lastSuccessMillis)

        store.save(okStatus(finishedAtMillis = FINISHED_AT + 2).copy(failed = 1))
        assertEquals(FINISHED_AT, store.status.first()!!.lastSuccessMillis)

        store.save(okStatus(finishedAtMillis = FINISHED_AT + 3).copy(waiting = 2))
        assertEquals(FINISHED_AT, store.status.first()!!.lastSuccessMillis)

        store.save(okStatus(finishedAtMillis = FINISHED_AT + 4).copy(stop = StopReason.CANCELLED))
        assertEquals(FINISHED_AT, store.status.first()!!.lastSuccessMillis)

        store.save(okStatus(finishedAtMillis = FINISHED_AT + 5))
        assertEquals(FINISHED_AT + 5, store.status.first()!!.lastSuccessMillis)
    }

    @Test
    fun lastSuccessNullUntilFirstSuccess() = runBlocking {
        store.save(okStatus().copy(result = RunResult.NOT_CONFIGURED))
        assertNull(store.status.first()!!.lastSuccessMillis)

        store.save(okStatus(finishedAtMillis = EARLIER))
        assertEquals(EARLIER, store.status.first()!!.lastSuccessMillis)
    }

    @Test
    fun lastSuccessArgumentIgnored() = runBlocking {
        store.save(okStatus())
        store.save(okStatus(finishedAtMillis = FINISHED_AT + 1).copy(result = RunResult.FAILED, lastSuccessMillis = 999L))

        assertEquals(FINISHED_AT, store.status.first()!!.lastSuccessMillis)
    }

    @Test
    fun unknownEnumNamesReadAsFailedAndNull() = runBlocking {
        store.save(okStatus())
        dataStore.edit { prefs ->
            prefs[stringPreferencesKey("result")] = "SOMETHING_ELSE"
            prefs[stringPreferencesKey("ping")] = "ALSO_WRONG"
            prefs[stringPreferencesKey("stop")] = "WRONG_TOO"
        }

        val s = store.status.first()!!
        assertEquals(RunResult.FAILED, s.result)
        assertNull(s.ping)
        assertNull(s.stop)
        assertEquals(FINISHED_AT, s.finishedAtMillis)
        assertEquals(FINISHED_AT, s.lastSuccessMillis)
    }

    @Test
    fun absentOptionalFieldsReadAsDefaults() = runBlocking {
        dataStore.edit { prefs ->
            prefs[longPreferencesKey("finishedAtMillis")] = FINISHED_AT
        }

        val s = store.status.first()!!
        assertEquals(RunResult.FAILED, s.result)
        assertEquals(0, s.sentToPi)
        assertEquals(0, s.sentToDrive)
        assertEquals(0, s.alreadyThere)
        assertEquals(0, s.failed)
        assertEquals(0, s.waiting)
        assertNull(s.ping)
        assertNull(s.stop)
        assertNull(s.lastSuccessMillis)
    }
}

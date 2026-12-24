package photosync.app.sync

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.Configuration
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import java.time.ZonedDateTime
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Планировщик против тестового WorkManager: ограничения и уникальность задач. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class SyncSchedulerTest {
    private lateinit var workManager: WorkManager
    private lateinit var scheduler: SyncScheduler

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder().build(),
        )
        workManager = WorkManager.getInstance(context)
        scheduler = SyncScheduler(workManager) {
            ZonedDateTime.parse("2026-01-10T15:00:00+01:00[Europe/Berlin]")
        }
    }

    @Test
    fun nightlyRequiresUnmeteredAndChargingWhenAsked() {
        scheduler.scheduleNightly(requireCharging = true)

        val info = workManager.getWorkInfosForUniqueWork(SyncScheduler.NIGHTLY_WORK).get().single()
        assertEquals(NetworkType.UNMETERED, info.constraints.requiredNetworkType)
        assertTrue(info.constraints.requiresCharging())
    }

    @Test
    fun nightlyWithoutChargingSetting() {
        scheduler.scheduleNightly(requireCharging = false)

        val info = workManager.getWorkInfosForUniqueWork(SyncScheduler.NIGHTLY_WORK).get().single()
        assertEquals(NetworkType.UNMETERED, info.constraints.requiredNetworkType)
        assertFalse(info.constraints.requiresCharging())
    }

    @Test
    fun reschedulingKeepsSingleNightlyWork() {
        scheduler.scheduleNightly(requireCharging = true)
        scheduler.scheduleNightly(requireCharging = false)

        val infos = workManager.getWorkInfosForUniqueWork(SyncScheduler.NIGHTLY_WORK).get()
        assertEquals(1, infos.size)
        // UPDATE переписал ограничения последним вызовом.
        assertFalse(infos.single().constraints.requiresCharging())
    }

    @Test
    fun nightlyScheduledForNextNight() {
        scheduler.scheduleNightly(requireCharging = true)

        val info = workManager.getWorkInfosForUniqueWork(SyncScheduler.NIGHTLY_WORK).get().single()
        val expected =
            ZonedDateTime.parse("2026-01-11T02:00:00+01:00[Europe/Berlin]").toInstant().toEpochMilli()
        assertEquals(expected, info.nextScheduleTimeMillis)
    }

    @Test
    fun reschedulingFromOtherNowMovesNight() {
        val other = SyncScheduler(workManager) {
            ZonedDateTime.parse("2026-01-11T15:00:00+01:00[Europe/Berlin]")
        }
        scheduler.scheduleNightly(requireCharging = true)
        other.scheduleNightly(requireCharging = true)

        val info = workManager.getWorkInfosForUniqueWork(SyncScheduler.NIGHTLY_WORK).get().single()
        val expected =
            ZonedDateTime.parse("2026-01-12T02:00:00+01:00[Europe/Berlin]").toInstant().toEpochMilli()
        assertEquals(expected, info.nextScheduleTimeMillis)
    }

    @Test
    fun syncNowTwiceEnqueuesSingleWork() {
        scheduler.syncNow()
        scheduler.syncNow()

        val infos = workManager.getWorkInfosForUniqueWork(SyncScheduler.SYNC_NOW_WORK).get()
        assertEquals(1, infos.size)
        assertEquals(NetworkType.UNMETERED, infos.single().constraints.requiredNetworkType)
    }

    @Test
    fun scheduleRescheduleEnqueuesSingleWork() {
        scheduler.scheduleReschedule()

        val infos = workManager.getWorkInfosForUniqueWork(SyncScheduler.RESCHEDULE_WORK).get()
        assertEquals(1, infos.size)
        assertEquals(WorkInfo.State.ENQUEUED, infos.single().state)
    }

    @Test
    fun scheduleRescheduleTwiceKeepsSingleUnfinished() {
        scheduler.scheduleReschedule()
        scheduler.scheduleReschedule()

        val active = workManager.getWorkInfosForUniqueWork(SyncScheduler.RESCHEDULE_WORK).get()
            .filter { it.state != WorkInfo.State.CANCELLED }
        assertEquals(1, active.size)
        assertEquals(WorkInfo.State.ENQUEUED, active.single().state)
    }

    @Test
    fun ensureNightlyWithoutWorkSchedulesNextNight() {
        runBlocking { scheduler.ensureNightly(requireCharging = true) }

        val info = workManager.getWorkInfosForUniqueWork(SyncScheduler.NIGHTLY_WORK).get().single()
        val expected =
            ZonedDateTime.parse("2026-01-11T02:00:00+01:00[Europe/Berlin]").toInstant().toEpochMilli()
        assertEquals(expected, info.nextScheduleTimeMillis)
        assertEquals(WorkInfo.State.ENQUEUED, info.state)
    }

    @Test
    fun ensureNightlyKeepsWorkAlreadyOnNight() {
        scheduler.scheduleNightly(requireCharging = true)
        val before = workManager.getWorkInfosForUniqueWork(SyncScheduler.NIGHTLY_WORK).get().single()

        runBlocking { scheduler.ensureNightly(requireCharging = false) }

        val after = workManager.getWorkInfosForUniqueWork(SyncScheduler.NIGHTLY_WORK).get().single()
        assertEquals(before.id, after.id)
        assertEquals(before.nextScheduleTimeMillis, after.nextScheduleTimeMillis)
        assertTrue(after.constraints.requiresCharging())
    }
}

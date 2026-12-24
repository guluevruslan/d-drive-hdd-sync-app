package photosync.app.sync

import androidx.work.WorkInfo
import java.time.Duration
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NightScheduleTest {
    private fun at(iso: String): ZonedDateTime = ZonedDateTime.parse(iso)

    @Test
    fun beforeTwoInMorningWaitsUntilSameDay() {
        // Суббота 23:00 → воскресенье 2:00.
        val delay = delayUntilNight(at("2026-01-10T23:00:00+01:00[Europe/Berlin]"))
        assertEquals(Duration.ofHours(3), delay)
    }

    @Test
    fun exactlyTwoWaitsTwentyFourHours() {
        val delay = delayUntilNight(at("2026-01-11T02:00:00+01:00[Europe/Berlin]"))
        assertEquals(Duration.ofHours(24), delay)
    }

    @Test
    fun afterTwoWaitsUntilNextDay() {
        // 15:00 → следующие сутки 2:00 = 11 часов.
        val delay = delayUntilNight(at("2026-01-10T15:00:00+01:00[Europe/Berlin]"))
        assertEquals(Duration.ofHours(11), delay)
    }

    @Test
    fun justBeforeTwoWaitsMinutes() {
        val delay = delayUntilNight(at("2026-01-10T01:59:00+01:00[Europe/Berlin]"))
        assertEquals(Duration.ofMinutes(1), delay)
    }

    @Test
    fun springForwardGapAtNightTarget() {
        // 29 марта 2026 в Europe/Berlin 02:00→03:00 не существует:
        // ближайшие «2:00» превращаются в 03:00+02:00, от 01:30+01:00 это 30 минут.
        val delay = delayUntilNight(at("2026-03-29T01:30:00+01:00[Europe/Berlin]"))
        assertEquals(Duration.ofMinutes(30), delay)
    }

    @Test
    fun springForwardNightEndsAtThreeLocal() {
        // Суббота 23:00 до «2:00» воскресенья (фактически 03:00+02:00): 3 часа.
        val now = at("2026-03-28T23:00:00+01:00[Europe/Berlin]")
        val delay = delayUntilNight(now)
        assertEquals(Duration.ofHours(3), delay)
        assertEquals(3, now.plus(delay).hour)
    }

    @Test
    fun springForwardShortensWaitAcrossGap() {
        // В ночь перевода ожидание до 4:00 местного короче на час:
        // 23:00 → 04:00+02:00 = 4 часа (зимой было бы 5).
        val now = at("2026-03-28T23:00:00+01:00[Europe/Berlin]")
        assertEquals(Duration.ofHours(4), delayUntilNight(now, hour = 4))
    }

    @Test
    fun fallBackRepeatedTwo() {
        // 25 октября 2026 03:00→02:00: 02:00 встречается дважды.
        // Первое 02:00+02:00 от 01:30+02:00 — 30 минут.
        val first = delayUntilNight(at("2026-10-25T01:30:00+02:00[Europe/Berlin]"))
        assertEquals(Duration.ofMinutes(30), first)

        // Второе 02:00+01:00 (после перевода) от 02:30+01:00 — до завтрашних 2:00 23,5 часа.
        val second = delayUntilNight(at("2026-10-25T02:30:00+01:00[Europe/Berlin]"))
        assertEquals(Duration.ofHours(23).plusMinutes(30), second)
    }

    @Test
    fun fallBackLengthensWaitAcrossRepeatedHour() {
        // В ночь перевода ожидание до 4:00 местного длиннее на час:
        // 23:00 → 04:00+01:00 = 6 часов (зимой было бы 5).
        val now = at("2026-10-24T23:00:00+02:00[Europe/Berlin]")
        assertEquals(Duration.ofHours(6), delayUntilNight(now, hour = 4))
    }

    @Test
    fun fallBackDayIsTwentyFiveHours() {
        // С воскресенья полночь до полуночи — 25 часов, но цель в 2:00 не пересекает переход.
        val now = at("2026-10-24T23:00:00+02:00[Europe/Berlin]")
        val delay = delayUntilNight(now)
        assertEquals(Duration.ofHours(3), delay)
        val target = now.plus(delay)
        assertEquals(2, target.hour)
        assertTrue(target.isAfter(now))
    }

    @Test
    fun delayAlwaysStrictlyInFuture() {
        val samples = listOf(
            "2026-01-10T01:59:59.999+01:00[Europe/Berlin]",
            "2026-01-10T02:00:00+01:00[Europe/Berlin]",
            "2026-06-15T12:00:00+02:00[Europe/Berlin]",
            "2026-03-29T01:30:00+01:00[Europe/Berlin]",
            "2026-03-29T03:30:00+02:00[Europe/Berlin]",
            "2026-10-25T01:30:00+02:00[Europe/Berlin]",
            "2026-10-25T02:30:00+01:00[Europe/Berlin]",
        )
        for (iso in samples) {
            val delay = delayUntilNight(at(iso))
            assertTrue("$iso → $delay", delay > Duration.ZERO)
        }
    }

    @Test
    fun customHour() {
        // 20:00 → 22:00.
        val delay = delayUntilNight(at("2026-01-10T20:00:00+01:00[Europe/Berlin]"), hour = 22)
        assertEquals(Duration.ofHours(2), delay)
    }

    @Test
    fun usesLocalTimeOfGivenZone() {
        val now = at("2026-01-10T23:30:00+01:00[Europe/Berlin]")
        val delay = delayUntilNight(now)
        val target = now.plus(delay)
        assertEquals(2, target.hour)
        assertEquals(0, target.minute)
        assertTrue(target.isAfter(now))
    }

    private val now = at("2026-01-10T15:00:00+01:00[Europe/Berlin]")

    private fun millis(iso: String): Long = at(iso).toInstant().toEpochMilli()

    @Test
    fun noWorkNeedsReschedule() {
        assertTrue(nightlyNeedsReschedule(null, Long.MAX_VALUE, now))
    }

    @Test
    fun runningOrBlockedDoesNotNeedReschedule() {
        val next = millis("2026-01-11T02:00:00+01:00[Europe/Berlin]")
        assertFalse(nightlyNeedsReschedule(WorkInfo.State.RUNNING, next, now))
        assertFalse(nightlyNeedsReschedule(WorkInfo.State.BLOCKED, next, now))
    }

    @Test
    fun finishedWorkNeedsReschedule() {
        val next = millis("2026-01-11T02:00:00+01:00[Europe/Berlin]")
        assertTrue(nightlyNeedsReschedule(WorkInfo.State.SUCCEEDED, next, now))
        assertTrue(nightlyNeedsReschedule(WorkInfo.State.FAILED, next, now))
        assertTrue(nightlyNeedsReschedule(WorkInfo.State.CANCELLED, next, now))
    }

    @Test
    fun enqueuedOnNextNightIsFine() {
        val next = millis("2026-01-11T02:00:00+01:00[Europe/Berlin]")
        assertFalse(nightlyNeedsReschedule(WorkInfo.State.ENQUEUED, next, now))
    }

    @Test
    fun enqueuedInMorningNeedsReschedule() {
        val next = millis("2026-01-11T06:42:00+01:00[Europe/Berlin]")
        assertTrue(nightlyNeedsReschedule(WorkInfo.State.ENQUEUED, next, now))
    }

    @Test
    fun enqueuedAtWindowEdges() {
        val fourFiftyNine = millis("2026-01-11T04:59:00+01:00[Europe/Berlin]")
        assertFalse(nightlyNeedsReschedule(WorkInfo.State.ENQUEUED, fourFiftyNine, now))
        val five = millis("2026-01-11T05:00:00+01:00[Europe/Berlin]")
        assertTrue(nightlyNeedsReschedule(WorkInfo.State.ENQUEUED, five, now))
        val one = millis("2026-01-11T01:00:00+01:00[Europe/Berlin]")
        assertFalse(nightlyNeedsReschedule(WorkInfo.State.ENQUEUED, one, now))
        val midnight = millis("2026-01-11T00:59:00+01:00[Europe/Berlin]")
        assertTrue(nightlyNeedsReschedule(WorkInfo.State.ENQUEUED, midnight, now))
    }

    @Test
    fun enqueuedWithoutTimeNeedsReschedule() {
        assertTrue(nightlyNeedsReschedule(WorkInfo.State.ENQUEUED, Long.MAX_VALUE, now))
    }

    @Test
    fun enqueuedTooFarAheadNeedsReschedule() {
        val next = millis("2026-01-12T02:00:00+01:00[Europe/Berlin]")
        assertTrue(nightlyNeedsReschedule(WorkInfo.State.ENQUEUED, next, now))
    }
}

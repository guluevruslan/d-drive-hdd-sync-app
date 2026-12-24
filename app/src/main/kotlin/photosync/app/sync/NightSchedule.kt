package photosync.app.sync

import androidx.work.WorkInfo
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZonedDateTime

/**
 * Сколько ждать до ближайших [hour]:00 местного времени строго в будущем.
 * Если сейчас ровно [hour]:00 — ждать сутки (24 часа без перевода часов).
 * Переводы часов берутся из [ZonedDateTime]: локальное время [hour]:00 сохраняется,
 * длительность считается по фактическому сдвигу (23 или 25 часов у границы).
 */
fun delayUntilNight(now: ZonedDateTime, hour: Int = 2): Duration {
    var target = now.with(LocalTime.of(hour, 0))
    if (!target.isAfter(now)) {
        target = target.plusDays(1)
    }
    return Duration.between(now, target)
}

/**
 * Нужно ли переставить ночную периодическую задачу: она не на ночь, просрочена
 * больше чем на сутки или завершилась. Работающая и ожидающая блокировки задачи
 * не трогаются. Время прошлого проверяется только по окну часов: WorkManager
 * может показывать прошлое время у просроченной задачи.
 */
fun nightlyNeedsReschedule(
    state: WorkInfo.State?,
    nextScheduleMillis: Long,
    now: ZonedDateTime,
    hour: Int = 2,
): Boolean {
    return when (state) {
        null -> true
        WorkInfo.State.RUNNING, WorkInfo.State.BLOCKED -> false
        WorkInfo.State.SUCCEEDED, WorkInfo.State.FAILED, WorkInfo.State.CANCELLED -> true
        WorkInfo.State.ENQUEUED -> {
            if (nextScheduleMillis == Long.MAX_VALUE) return true
            val maxAheadMillis = Duration.ofHours(26).toMillis()
            if (nextScheduleMillis - now.toInstant().toEpochMilli() > maxAheadMillis) return true
            val localHour = Instant.ofEpochMilli(nextScheduleMillis).atZone(now.zone).hour
            localHour < hour - 1 || localHour > hour + 2
        }
    }
}

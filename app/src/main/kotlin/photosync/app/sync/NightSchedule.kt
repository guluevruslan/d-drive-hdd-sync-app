package photosync.app.sync

import java.time.Duration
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

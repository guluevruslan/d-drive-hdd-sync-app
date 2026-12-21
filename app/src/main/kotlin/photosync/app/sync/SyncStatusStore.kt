package photosync.app.sync

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import photosync.core.PingResult
import photosync.core.StopReason

/** Хранилище итога последнего прохода. */
val Context.statusDataStore: DataStore<Preferences> by preferencesDataStore(name = "status")

private val KEY_FINISHED_AT = longPreferencesKey("finishedAtMillis")
private val KEY_RESULT = stringPreferencesKey("result")
private val KEY_SENT_TO_PI = intPreferencesKey("sentToPi")
private val KEY_SENT_TO_DRIVE = intPreferencesKey("sentToDrive")
private val KEY_ALREADY_THERE = intPreferencesKey("alreadyThere")
private val KEY_FAILED = intPreferencesKey("failed")
private val KEY_WAITING = intPreferencesKey("waiting")
private val KEY_PING = stringPreferencesKey("ping")
private val KEY_STOP = stringPreferencesKey("stop")
private val KEY_LAST_SUCCESS = longPreferencesKey("lastSuccessMillis")

class SyncStatusStore(private val dataStore: DataStore<Preferences>) {
    /** Последний проход; null, если проходов не было. */
    val status: Flow<SyncStatus?> = dataStore.data.map { it.toSyncStatus() }

    /**
     * Сохраняет итог прохода. lastSuccessMillis обновляется на finishedAtMillis,
     * только если проход полностью успешен (OK, без остановки, без failed и waiting);
     * иначе остаётся прежним. Значение lastSuccessMillis из аргумента не используется.
     */
    suspend fun save(status: SyncStatus) {
        dataStore.edit { prefs ->
            val success = status.result == RunResult.OK &&
                status.stop == null &&
                status.failed == 0 &&
                status.waiting == 0
            prefs[KEY_FINISHED_AT] = status.finishedAtMillis
            prefs[KEY_RESULT] = status.result.name
            prefs[KEY_SENT_TO_PI] = status.sentToPi
            prefs[KEY_SENT_TO_DRIVE] = status.sentToDrive
            prefs[KEY_ALREADY_THERE] = status.alreadyThere
            prefs[KEY_FAILED] = status.failed
            prefs[KEY_WAITING] = status.waiting
            if (status.ping == null) {
                prefs.remove(KEY_PING)
            } else {
                prefs[KEY_PING] = status.ping.name
            }
            if (status.stop == null) {
                prefs.remove(KEY_STOP)
            } else {
                prefs[KEY_STOP] = status.stop.name
            }
            if (success) {
                prefs[KEY_LAST_SUCCESS] = status.finishedAtMillis
            } else if (prefs[KEY_LAST_SUCCESS] == null) {
                prefs.remove(KEY_LAST_SUCCESS)
            }
        }
    }
}

/** Нет finishedAtMillis — проходов не было. Неизвестные enum-имена читаются как FAILED / null. */
private fun Preferences.toSyncStatus(): SyncStatus? {
    val finishedAt = this[KEY_FINISHED_AT] ?: return null
    return SyncStatus(
        finishedAtMillis = finishedAt,
        result = when (this[KEY_RESULT]) {
            RunResult.OK.name -> RunResult.OK
            RunResult.NOT_CONFIGURED.name -> RunResult.NOT_CONFIGURED
            RunResult.NO_MEDIA_ACCESS.name -> RunResult.NO_MEDIA_ACCESS
            RunResult.MEDIA_UNAVAILABLE.name -> RunResult.MEDIA_UNAVAILABLE
            else -> RunResult.FAILED
        },
        sentToPi = this[KEY_SENT_TO_PI] ?: 0,
        sentToDrive = this[KEY_SENT_TO_DRIVE] ?: 0,
        alreadyThere = this[KEY_ALREADY_THERE] ?: 0,
        failed = this[KEY_FAILED] ?: 0,
        waiting = this[KEY_WAITING] ?: 0,
        ping = when (this[KEY_PING]) {
            PingResult.HOME.name -> PingResult.HOME
            PingResult.FOREIGN.name -> PingResult.FOREIGN
            PingResult.UNAVAILABLE.name -> PingResult.UNAVAILABLE
            PingResult.UNREACHABLE.name -> PingResult.UNREACHABLE
            else -> null
        },
        stop = when (this[KEY_STOP]) {
            StopReason.CANCELLED.name -> StopReason.CANCELLED
            StopReason.UNAUTHORIZED.name -> StopReason.UNAUTHORIZED
            StopReason.ARCHIVE_UNAVAILABLE.name -> StopReason.ARCHIVE_UNAVAILABLE
            StopReason.NO_SPACE.name -> StopReason.NO_SPACE
            StopReason.CONNECTION.name -> StopReason.CONNECTION
            StopReason.CLOUD.name -> StopReason.CLOUD
            else -> null
        },
        lastSuccessMillis = this[KEY_LAST_SUCCESS],
    )
}

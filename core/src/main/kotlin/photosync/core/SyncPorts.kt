package photosync.core

import java.io.InputStream

/** Источник файлов телефона: MediaStore. */
interface MediaSource {
    fun list(): List<MediaItem>
    fun open(item: MediaItem): InputStream
}

/** Хранилище записей синхронизации: Room. */
interface SyncStore {
    fun all(): List<SyncRecord>
    fun put(record: SyncRecord)
    fun delete(mediaId: Long)
}

/** Домашний архив на Pi. */
interface ArchiveTarget {
    fun ping(): PingResult
    fun exists(sha256: String): Boolean
    fun upload(sha256: String, item: MediaItem, open: () -> InputStream)
}

/** Перевалочный пункт в Google Drive. */
interface CloudTarget {
    fun exists(sha256: String): Boolean
    fun upload(sha256: String, item: MediaItem, open: () -> InputStream)
}

/**
 * Проблема, касающаяся всех файлов сразу (нет входа, нет места и т.п.):
 * проход в цель останавливается целиком.
 */
class CloudStoppedException(message: String) : Exception(message)

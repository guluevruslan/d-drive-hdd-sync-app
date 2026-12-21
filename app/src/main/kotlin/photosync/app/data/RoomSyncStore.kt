package photosync.app.data

import photosync.core.SyncRecord
import photosync.core.SyncStore

/** Хранилище записей синхронизации поверх Room. */
class RoomSyncStore(private val dao: SyncRecordDao) : SyncStore {
    override fun all(): List<SyncRecord> = dao.all().map { it.toRecord() }

    override fun put(record: SyncRecord) = dao.upsert(record.toEntity())

    override fun delete(mediaId: Long) = dao.deleteById(mediaId)
}

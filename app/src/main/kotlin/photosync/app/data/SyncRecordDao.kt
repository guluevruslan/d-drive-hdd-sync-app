package photosync.app.data

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert

@Dao
interface SyncRecordDao {
    @Query("SELECT * FROM sync_records")
    fun all(): List<SyncRecordEntity>

    @Upsert
    fun upsert(record: SyncRecordEntity)

    @Query("DELETE FROM sync_records WHERE mediaId = :mediaId")
    fun deleteById(mediaId: Long)
}

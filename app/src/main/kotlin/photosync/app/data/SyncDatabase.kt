package photosync.app.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(entities = [SyncRecordEntity::class], version = 1, exportSchema = false)
abstract class SyncDatabase : RoomDatabase() {
    abstract fun recordDao(): SyncRecordDao

    companion object {
        fun create(context: Context): SyncDatabase =
            Room.databaseBuilder(context, SyncDatabase::class.java, "sync.db").build()
    }
}

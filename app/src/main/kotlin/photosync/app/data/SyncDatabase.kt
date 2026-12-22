package photosync.app.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(entities = [SyncRecordEntity::class], version = 2, exportSchema = false)
abstract class SyncDatabase : RoomDatabase() {
    abstract fun recordDao(): SyncRecordDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE sync_records ADD COLUMN excluded INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE sync_records ADD COLUMN forced INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE sync_records ADD COLUMN uploadedAtMillis INTEGER")
            }
        }

        fun create(context: Context): SyncDatabase =
            Room.databaseBuilder(context, SyncDatabase::class.java, "sync.db")
                .addMigrations(MIGRATION_1_2)
                .build()
    }
}

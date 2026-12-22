package photosync.app.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
import photosync.core.SyncRecord

/** Строка таблицы sync_records. mediaId — первичный ключ из MediaStore, без автогенерации. */
@Entity(tableName = "sync_records")
data class SyncRecordEntity(
    @PrimaryKey
    val mediaId: Long,
    val size: Long,
    val modifiedMillis: Long,
    val firstSeenMillis: Long,
    val sha256: String?,
    val piUploaded: Boolean,
    val driveUploaded: Boolean,
    @ColumnInfo(defaultValue = "0") val excluded: Boolean = false,
    @ColumnInfo(defaultValue = "0") val forced: Boolean = false,
    val uploadedAtMillis: Long? = null,
)

fun SyncRecordEntity.toRecord(): SyncRecord = SyncRecord(
    mediaId = mediaId,
    size = size,
    modifiedMillis = modifiedMillis,
    firstSeenMillis = firstSeenMillis,
    sha256 = sha256,
    piUploaded = piUploaded,
    driveUploaded = driveUploaded,
    excluded = excluded,
    forced = forced,
    uploadedAtMillis = uploadedAtMillis,
)

fun SyncRecord.toEntity(): SyncRecordEntity = SyncRecordEntity(
    mediaId = mediaId,
    size = size,
    modifiedMillis = modifiedMillis,
    firstSeenMillis = firstSeenMillis,
    sha256 = sha256,
    piUploaded = piUploaded,
    driveUploaded = driveUploaded,
    excluded = excluded,
    forced = forced,
    uploadedAtMillis = uploadedAtMillis,
)

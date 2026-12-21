package photosync.app.media

import android.content.ContentUris
import android.content.Context
import android.provider.MediaStore
import android.provider.MediaStore.Files.FileColumns
import photosync.core.MediaItem
import photosync.core.MediaSource
import java.io.IOException
import java.io.InputStream

/** Читает фото и видео телефона через MediaStore. */
class MediaStoreSource(private val context: Context) : MediaSource {

    override fun list(): List<MediaItem> {
        if (mediaAccess(context) != MediaAccess.FULL) {
            throw SecurityException("Нет полного доступа к медиафайлам")
        }
        if (!MediaStore.getExternalVolumeNames(context).contains(MediaStore.VOLUME_EXTERNAL_PRIMARY)) {
            throw IOException("Основной том недоступен")
        }

        // DATE_TAKEN объявлен в ImageColumns/VideoColumns ("_datetaken"), у FileColumns его нет.
        val dateTaken = MediaStore.ImageColumns.DATE_TAKEN
        val projection = arrayOf(
            FileColumns._ID,
            FileColumns.DISPLAY_NAME,
            FileColumns.RELATIVE_PATH,
            FileColumns.SIZE,
            FileColumns.DATE_MODIFIED,
            dateTaken,
            FileColumns.DATE_ADDED,
            FileColumns.MIME_TYPE,
        )
        val selection = "${FileColumns.MEDIA_TYPE} IN (?, ?)"
        val selectionArgs = arrayOf(
            FileColumns.MEDIA_TYPE_IMAGE.toString(),
            FileColumns.MEDIA_TYPE_VIDEO.toString(),
        )
        val uri = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

        val cursor = context.contentResolver.query(uri, projection, selection, selectionArgs, null)
            ?: throw IOException("MediaStore не ответил на запрос")
        cursor.use {
            val idIndex = it.getColumnIndexOrThrow(FileColumns._ID)
            val nameIndex = it.getColumnIndexOrThrow(FileColumns.DISPLAY_NAME)
            val folderIndex = it.getColumnIndexOrThrow(FileColumns.RELATIVE_PATH)
            val sizeIndex = it.getColumnIndexOrThrow(FileColumns.SIZE)
            val modifiedIndex = it.getColumnIndexOrThrow(FileColumns.DATE_MODIFIED)
            val takenIndex = it.getColumnIndex(dateTaken)
            val addedIndex = it.getColumnIndexOrThrow(FileColumns.DATE_ADDED)
            val mimeIndex = it.getColumnIndexOrThrow(FileColumns.MIME_TYPE)

            val items = mutableListOf<MediaItem>()
            while (it.moveToNext()) {
                val id = it.getLong(idIndex)
                items += MediaItem(
                    id = id,
                    name = if (it.isNull(nameIndex)) id.toString() else it.getString(nameIndex),
                    folder = if (it.isNull(folderIndex)) "" else it.getString(folderIndex),
                    size = if (it.isNull(sizeIndex)) 0L else it.getLong(sizeIndex),
                    // DATE_MODIFIED и DATE_ADDED приходят в секундах, DATE_TAKEN уже в миллисекундах.
                    modifiedMillis = if (it.isNull(modifiedIndex)) 0L else it.getLong(modifiedIndex) * 1000,
                    takenMillis = when {
                        takenIndex < 0 || it.isNull(takenIndex) -> null
                        else -> it.getLong(takenIndex)
                    },
                    addedMillis = if (it.isNull(addedIndex)) 0L else it.getLong(addedIndex) * 1000,
                    mimeType = if (it.isNull(mimeIndex)) "application/octet-stream" else it.getString(mimeIndex),
                )
            }
            return items
        }
    }

    override fun open(item: MediaItem): InputStream {
        val base = if (item.mimeType.startsWith("video/")) {
            MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        } else {
            MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        }
        // Без setRequireOriginal Android вырезает GPS из EXIF — молча отдавать урезанный файл нельзя.
        val uri = MediaStore.setRequireOriginal(ContentUris.withAppendedId(base, item.id))
        return try {
            context.contentResolver.openInputStream(uri)
                ?: throw IOException("Не удалось открыть файл ${item.name}")
        } catch (e: UnsupportedOperationException) {
            throw SecurityException("Нет доступа к оригиналу файла ${item.name}", e)
        }
    }
}

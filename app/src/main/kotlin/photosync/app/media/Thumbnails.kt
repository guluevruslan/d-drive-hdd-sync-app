package photosync.app.media

import android.content.ContentUris
import android.content.Context
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.io.IOException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import photosync.core.MediaItem

/** Загрузчик миниатюр файлов. */
fun interface ThumbnailLoader {
    suspend fun load(item: MediaItem): ImageBitmap?
}

/** Миниатюры через MediaStore с кешем по id файла. Ошибки дают null и не кешируются. */
class MediaStoreThumbnails(
    context: Context,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : ThumbnailLoader {

    private val context = context.applicationContext ?: context
    private val cache = LruCache<Long, ImageBitmap>(300)

    override suspend fun load(item: MediaItem): ImageBitmap? {
        cache.get(item.id)?.let { return it }
        return withContext(io) {
            cache.get(item.id)?.let { return@withContext it }
            val bitmap = try {
                val base = if (item.mimeType.startsWith("video/")) {
                    MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                } else {
                    MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                }
                val uri = ContentUris.withAppendedId(base, item.id)
                context.contentResolver
                    .loadThumbnail(uri, Size(320, 320), null)
                    .asImageBitmap()
            } catch (_: IOException) {
                null
            } catch (_: SecurityException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            }
            if (bitmap != null) cache.put(item.id, bitmap)
            bitmap
        }
    }
}

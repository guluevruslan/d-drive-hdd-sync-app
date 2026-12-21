package photosync.app.media

import photosync.core.MediaItem

/** Папка медиафайлов и число файлов в ней. */
data class MediaFolder(val path: String, val count: Int)

/** Папка камеры по умолчанию — показывается первой. */
const val CAMERA_FOLDER = "DCIM/Camera/"

/**
 * Сводит файлы по папкам: [CAMERA_FOLDER] первой, остальные — по убыванию числа файлов,
 * затем по имени пути.
 */
fun foldersOf(items: List<MediaItem>): List<MediaFolder> =
    items.groupingBy { it.folder }
        .eachCount()
        .map { (path, count) -> MediaFolder(path, count) }
        .sortedWith(
            compareBy<MediaFolder> { if (it.path == CAMERA_FOLDER) 0 else 1 }
                .thenByDescending { it.count }
                .thenBy { it.path }
        )

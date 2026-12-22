package photosync.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import photosync.app.R

/** Вид папки для показа пользователю. */
enum class FolderKind {
    CAMERA, SCREENSHOTS, DOWNLOADS, PHOTOS, VIDEOS, DOCUMENTS, GIFS, STICKERS, VOICE, ROOT, OTHER
}

/** Группа папок в списке выбора. */
enum class FolderGroup { PHONE, MESSENGERS }

/** Разобранное имя папки: приложение, вид, последний сегмент, короткий путь и группа. */
data class FolderLabel(
    val app: String?,
    val kind: FolderKind,
    val last: String,
    val shortPath: String,
    val group: FolderGroup,
)

private val MEDIA_PREFIX = Regex("^Android/media/[^/]+/")

/** Разбирает путь папки MediaStore в понятную подпись. */
fun folderLabel(path: String): FolderLabel {
    val p = path.trimEnd('/')
    val segments = p.split("/")
    val last = if (p.isEmpty()) "" else segments.last()

    val app = when {
        p.contains("com.whatsapp", ignoreCase = true) ||
            segments.any { it.equals("WhatsApp", ignoreCase = true) } -> "WhatsApp"
        p.contains("org.telegram", ignoreCase = true) ||
            segments.any { it.equals("Telegram", ignoreCase = true) } -> "Telegram"
        else -> null
    }

    val lowerLast = last.lowercase()
    val kind = when {
        p.isEmpty() -> FolderKind.ROOT
        lowerLast.contains("camera") -> FolderKind.CAMERA
        lowerLast.contains("screenshot") -> FolderKind.SCREENSHOTS
        lowerLast.contains("image") || lowerLast.contains("photo") -> FolderKind.PHOTOS
        lowerLast.contains("video") -> FolderKind.VIDEOS
        lowerLast.contains("document") -> FolderKind.DOCUMENTS
        lowerLast.contains("gif") -> FolderKind.GIFS
        lowerLast.contains("sticker") -> FolderKind.STICKERS
        lowerLast.contains("voice") || lowerLast.contains("audio") -> FolderKind.VOICE
        lowerLast == "download" || lowerLast == "downloads" -> FolderKind.DOWNLOADS
        app != null -> when {
            segments.first().equals("Pictures", ignoreCase = true) -> FolderKind.PHOTOS
            segments.first().equals("Movies", ignoreCase = true) -> FolderKind.VIDEOS
            segments.first().equals("Download", ignoreCase = true) -> FolderKind.DOWNLOADS
            else -> FolderKind.OTHER
        }
        else -> FolderKind.OTHER
    }

    val shortPath = if (p.isEmpty()) "" else p.replace(MEDIA_PREFIX, "")
    val group = if (app != null) FolderGroup.MESSENGERS else FolderGroup.PHONE
    return FolderLabel(app = app, kind = kind, last = last, shortPath = shortPath, group = group)
}

/** Понятное имя папки для строки списка. */
@Composable
fun folderName(label: FolderLabel): String {
    val kindText = when (label.kind) {
        FolderKind.CAMERA -> stringResource(R.string.folder_camera)
        FolderKind.SCREENSHOTS -> stringResource(R.string.folder_screenshots)
        FolderKind.DOWNLOADS -> stringResource(R.string.folder_downloads)
        FolderKind.PHOTOS -> stringResource(R.string.folder_photos)
        FolderKind.VIDEOS -> stringResource(R.string.folder_videos)
        FolderKind.DOCUMENTS -> stringResource(R.string.folder_documents)
        FolderKind.GIFS -> stringResource(R.string.folder_gifs)
        FolderKind.STICKERS -> stringResource(R.string.folder_stickers)
        FolderKind.VOICE -> stringResource(R.string.folder_voice)
        FolderKind.ROOT -> stringResource(R.string.folder_root)
        FolderKind.OTHER -> label.last
    }
    val app = label.app
    return if (app != null) {
        stringResource(R.string.folder_label_app, app, kindText)
    } else {
        kindText
    }
}

/** Подпись папки: число файлов и короткий путь, если он есть. */
@Composable
fun folderSubtitle(label: FolderLabel, count: Int): String {
    val countText = pluralStringResource(R.plurals.folder_files, count, count)
    return if (label.shortPath.isNotEmpty()) "$countText · ${label.shortPath}" else countText
}

/**
 * Группирует файлы по группам папок. Внутри группы: камера первой, остальные
 * по убыванию числа файлов, затем по имени пути. Пустые группы не включаются.
 */
fun folderGroups(items: List<LibraryItem>): Map<FolderGroup, List<Pair<String, Int>>> {
    val counts = items.groupingBy { it.item.folder }.eachCount()
    val byGroup = counts.entries.groupBy({ folderLabel(it.key).group }) { it.key to it.value }
    val result = LinkedHashMap<FolderGroup, List<Pair<String, Int>>>()
    for (group in listOf(FolderGroup.PHONE, FolderGroup.MESSENGERS)) {
        val folders = byGroup[group] ?: continue
        result[group] = folders.sortedWith(
            compareBy<Pair<String, Int>> { if (it.first == "DCIM/Camera/") 0 else 1 }
                .thenByDescending { it.second }
                .thenBy { it.first }
        )
    }
    return result
}

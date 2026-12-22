package photosync.app.ui

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import photosync.core.ItemState

/** Вкладки экрана «Выбор фото». */
enum class PickerTab { PENDING, EXCLUDED, ALL }

/** Фильтрация файлов по вкладке и папке; порядок сохраняется. */
fun filterItems(items: List<LibraryItem>, tab: PickerTab, folder: String?): List<LibraryItem> =
    items.filter { item ->
        val tabOk = when (tab) {
            PickerTab.PENDING -> item.state == ItemState.PENDING
            PickerTab.EXCLUDED -> item.state == ItemState.EXCLUDED
            PickerTab.ALL -> true
        }
        tabOk && (folder == null || item.item.folder == folder)
    }

/** Группировка подряд идущих файлов по дню в зоне [zone]; порядок исходный. */
fun dayGroups(items: List<LibraryItem>, zone: ZoneId): List<Pair<LocalDate, List<LibraryItem>>> {
    val groups = mutableListOf<Pair<LocalDate, MutableList<LibraryItem>>>()
    for (item in items) {
        val date = Instant.ofEpochMilli(item.item.bestTimeMillis).atZone(zone).toLocalDate()
        val last = groups.lastOrNull()
        if (last != null && last.first == date) {
            last.second.add(item)
        } else {
            groups += date to mutableListOf(item)
        }
    }
    return groups.map { (date, list) -> date to list }
}

/** Можно ли выбрать файл: уже отправленные выбрать нельзя. */
fun selectable(item: LibraryItem): Boolean = item.state != ItemState.SENT

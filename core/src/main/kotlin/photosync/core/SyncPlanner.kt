package photosync.core

import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** Результат сверки: что положить в базу и какие записи удалить. */
data class Reconciliation(val put: List<SyncRecord>, val delete: List<Long>)

/** Чистые правила сверки и отбора. Без Android, корутин и HTTP. */
object SyncPlanner {

    /**
     * Сверка записей с текущим списком файлов.
     * - записи, файла которых больше нет, — в delete (независимо от выбора папок);
     * - подходящий файл (папка выбрана и addedMillis не раньше даты начала) без записи — новая запись;
     * - запись с другим size или modifiedMillis сбрасывается (firstSeen = now, хеш и статусы
     *   обнуляются) для любого файла, в том числе неподходящего;
     * - остальное не трогается.
     */
    fun reconcile(
        items: List<MediaItem>,
        records: List<SyncRecord>,
        settings: SyncSettings,
        nowMillis: Long,
    ): Reconciliation {
        val itemIds = items.mapTo(HashSet(items.size)) { it.id }
        val recordById = records.associateBy { it.mediaId }
        val put = ArrayList<SyncRecord>()
        for (item in items) {
            val record = recordById[item.id]
            when {
                record == null ->
                    if (isSuitable(item, settings)) {
                        put += SyncRecord(
                            mediaId = item.id,
                            size = item.size,
                            modifiedMillis = item.modifiedMillis,
                            firstSeenMillis = nowMillis,
                            sha256 = null,
                            piUploaded = false,
                            driveUploaded = false,
                        )
                    }

                record.size != item.size || record.modifiedMillis != item.modifiedMillis ->
                    put += record.copy(
                        size = item.size,
                        modifiedMillis = item.modifiedMillis,
                        firstSeenMillis = nowMillis,
                        sha256 = null,
                        piUploaded = false,
                        driveUploaded = false,
                    )
            }
        }
        val delete = records.mapNotNull { if (it.mediaId in itemIds) null else it.mediaId }
        return Reconciliation(put, delete)
    }

    /**
     * Подходящие файлы с записью, куда не ушёл ни Pi, ни Drive.
     * Порядок: addedMillis, затем id.
     */
    fun waiting(
        items: List<MediaItem>,
        records: List<SyncRecord>,
        settings: SyncSettings,
    ): List<Pair<MediaItem, SyncRecord>> {
        val recordById = records.associateBy { it.mediaId }
        return items.asSequence()
            .filter { isSuitable(it, settings) }
            .mapNotNull { item -> recordById[item.id]?.let { item to it } }
            .filter { (_, record) -> !record.piUploaded && !record.driveUploaded }
            .sortedWith(compareBy({ it.first.addedMillis }, { it.first.id }))
            .toList()
    }

    /**
     * Разница местных календарных дат (now и firstSeen) не меньше driveAfterDays.
     * 24 часа не подходят: ночной запуск плавает, файл терял бы сутки.
     */
    fun isDueForDrive(record: SyncRecord, driveAfterDays: Int, nowMillis: Long, zone: ZoneId): Boolean {
        val firstSeen = Instant.ofEpochMilli(record.firstSeenMillis).atZone(zone).toLocalDate()
        val now = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
        return ChronoUnit.DAYS.between(firstSeen, now) >= driveAfterDays
    }

    /** Подходит, если папка выбрана и файл добавлен не раньше даты начала. */
    private fun isSuitable(item: MediaItem, settings: SyncSettings): Boolean =
        item.folder in settings.folders && item.addedMillis >= settings.startFromMillis
}

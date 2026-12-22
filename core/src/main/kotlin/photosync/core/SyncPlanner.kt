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
     *   обнуляются, uploadedAtMillis = null, пометки excluded и forced сохраняются) для любого
     *   файла, в том числе неподходящего;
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
                        uploadedAtMillis = null,
                    )
            }
        }
        val delete = records.mapNotNull { if (it.mediaId in itemIds) null else it.mediaId }
        return Reconciliation(put, delete)
    }

    /**
     * Файлы с записью, куда не ушёл ни Pi, ни Drive: подходящие или принудительно
     * отмеченные, но не помеченные «не отправлять».
     * Порядок: addedMillis, затем id.
     */
    fun waiting(
        items: List<MediaItem>,
        records: List<SyncRecord>,
        settings: SyncSettings,
    ): List<Pair<MediaItem, SyncRecord>> {
        val recordById = records.associateBy { it.mediaId }
        return items.asSequence()
            .mapNotNull { item -> recordById[item.id]?.let { item to it } }
            .filter { (item, record) ->
                (isSuitable(item, settings) || record.forced) &&
                    !record.excluded && !record.piUploaded && !record.driveUploaded
            }
            .sortedWith(compareBy({ it.first.addedMillis }, { it.first.id }))
            .toList()
    }

    /** Состояние файла для списка библиотеки. */
    fun state(item: MediaItem, record: SyncRecord?, settings: SyncSettings): ItemState {
        val fresh = record != null &&
            record.size == item.size &&
            record.modifiedMillis == item.modifiedMillis
        return when {
            fresh && (record.piUploaded || record.driveUploaded) -> ItemState.SENT
            record?.excluded == true -> ItemState.EXCLUDED
            isSuitable(item, settings) || record?.forced == true -> ItemState.PENDING
            else -> ItemState.OTHER
        }
    }

    /** Сводка только по файлам из [items]; записи без файла не считаются. */
    fun overview(
        items: List<MediaItem>,
        records: List<SyncRecord>,
        settings: SyncSettings,
        nowMillis: Long,
    ): Overview {
        val recordById = records.associateBy { it.mediaId }
        val weekAgo = nowMillis - 7L * 24 * 3600 * 1000
        var pendingCount = 0
        var pendingBytes = 0L
        var onPi = 0
        var viaDrive = 0
        var lastWeek = 0
        var excluded = 0
        for (item in items) {
            val record = recordById[item.id]
            when (state(item, record, settings)) {
                ItemState.PENDING -> {
                    pendingCount++
                    pendingBytes += item.size
                }

                ItemState.EXCLUDED -> excluded++

                ItemState.SENT -> {
                    if (record!!.piUploaded) onPi++
                    if (record.driveUploaded && !record.piUploaded) viaDrive++
                    val uploadedAt = record.uploadedAtMillis
                    if (uploadedAt != null && uploadedAt >= weekAgo) lastWeek++
                }

                ItemState.OTHER -> Unit
            }
        }
        return Overview(pendingCount, pendingBytes, onPi, viaDrive, lastWeek, excluded)
    }

    /**
     * Применяет пометку к файлам с перечисленными [ids]. Возвращает только изменённые
     * или новые записи; неизвестные id пропускаются. Файл в состоянии SENT не меняется.
     */
    fun mark(
        items: List<MediaItem>,
        records: List<SyncRecord>,
        ids: Set<Long>,
        mark: Mark,
        nowMillis: Long,
    ): List<SyncRecord> {
        val recordById = records.associateBy { it.mediaId }
        val result = ArrayList<SyncRecord>()
        for (item in items) {
            if (item.id !in ids) continue
            val existing = recordById[item.id]
            if (existing != null &&
                existing.size == item.size &&
                existing.modifiedMillis == item.modifiedMillis &&
                (existing.piUploaded || existing.driveUploaded)
            ) {
                continue
            }
            val updated = when (mark) {
                Mark.SEND -> (existing ?: newRecord(item, nowMillis))
                    .copy(excluded = false, forced = true)

                Mark.EXCLUDE -> (existing ?: newRecord(item, nowMillis))
                    .copy(excluded = true, forced = false)

                Mark.INCLUDE ->
                    if (existing != null && existing.excluded) existing.copy(excluded = false)
                    else null
            }
            if (updated != null && updated != existing) result += updated
        }
        return result
    }

    private fun newRecord(item: MediaItem, nowMillis: Long): SyncRecord = SyncRecord(
        mediaId = item.id,
        size = item.size,
        modifiedMillis = item.modifiedMillis,
        firstSeenMillis = nowMillis,
        sha256 = null,
        piUploaded = false,
        driveUploaded = false,
    )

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

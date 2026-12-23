package photosync.core

import java.io.IOException
import java.io.InputStream
import java.time.Clock

/**
 * Один проход синхронизации: сверка записей, выбор цели, отправка файлов.
 * Без Android и корутин: всё блокирующее. Записи в store обновляются сразу после
 * вычисления хеша и после каждого файла — приложение могут убить в любой момент.
 *
 * [pi] или [cloud] равны null, если соответствующая цель не настроена:
 * отправки туда нет, это не ошибка.
 */
class SyncEngine(
    private val source: MediaSource,
    private val store: SyncStore,
    private val pi: ArchiveTarget?,
    private val cloud: CloudTarget?,
    private val clock: Clock,
    private val isStopped: () -> Boolean,
    private val log: (String) -> Unit = {},
) {

    private enum class Route { NONE, PI, DRIVE }

    private sealed interface Outcome {
        data object Sent : Outcome
        data object AlreadyThere : Outcome

        /**
         * [connection] — IOException при exists/upload: важен для счётчика обрывов.
         * [error] — simpleName исключения, если оно было.
         */
        data class Failed(val connection: Boolean, val error: String? = null) : Outcome
        data class Stopped(val reason: StopReason) : Outcome
    }

    /**
     * Поток для хеширования и загрузки: считает прочитанные байты и по любому
     * сбою чтения или расхождению длины с [expected] вызывает [onError] —
     * это ошибка самого файла, а не обрыв связи.
     *
     * Обрыв сети закрывает поток недочитанным, поэтому [close] ничего не
     * проверяет: преждевременный конец виден только в read, когда вернулся -1,
     * а байтов прочитано меньше [expected].
     */
    private class CountingStream(
        private val delegate: InputStream,
        private val expected: Long,
        private val onError: () -> Unit,
    ) : InputStream() {
        private var count = 0L

        override fun read(): Int {
            val byte = try {
                delegate.read()
            } catch (e: IOException) {
                onError()
                throw e
            }
            if (byte >= 0) count++ else prematureEnd()
            checkLength()
            return byte
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val read = try {
                delegate.read(b, off, len)
            } catch (e: IOException) {
                onError()
                throw e
            }
            if (read > 0) count += read else if (read < 0) prematureEnd()
            checkLength()
            return read
        }

        override fun close() {
            delegate.close()
        }

        private fun prematureEnd() {
            if (count < expected) onError()
        }

        private fun checkLength() {
            if (count > expected) onError()
        }
    }

    fun run(settings: SyncSettings): SyncReport {
        val now = clock.millis()
        val items = source.list()
        val records = LinkedHashMap<Long, SyncRecord>()
        for (record in store.all()) records[record.mediaId] = record

        val reconciliation = SyncPlanner.reconcile(items, records.values.toList(), settings, now)
        for (mediaId in reconciliation.delete) {
            store.delete(mediaId)
            records.remove(mediaId)
        }
        for (record in reconciliation.put) {
            store.put(record)
            records[record.mediaId] = record
        }

        /** Уже отправленные файлы по хешу: готовую копию повторно не отправляем. */
        val uploadedByHash = HashMap<String, SyncRecord>()
        for (record in records.values) remember(uploadedByHash, record)

        val ping = if (settings.target == SyncSettings.Target.DRIVE_ONLY) null else pi?.ping()
        val route = route(settings, ping)
        log("ping=${ping?.name ?: "нет"}, маршрут=$route")

        val waiting = SyncPlanner.waiting(items, records.values.toList(), settings)
        val toSend = when (route) {
            Route.NONE -> emptyList()
            Route.PI -> waiting
            Route.DRIVE ->
                if (settings.target == SyncSettings.Target.DRIVE_ONLY) waiting
                else waiting.filter { SyncPlanner.isDueForDrive(it.second, settings.driveAfterDays, now, clock.zone) }
        }
        log("ждут=${waiting.size}, к отправке=${toSend.size}")

        var sentToPi = 0
        var sentToDrive = 0
        var alreadyThere = 0
        var failed = 0
        var consecutiveIo = 0
        var stop: StopReason? = null

        for ((item, startRecord) in toSend) {
            if (isStopped()) {
                stop = StopReason.CANCELLED
                break
            }
            val outcome = processFile(route, item, startRecord, records, uploadedByHash)
            log("#${item.id} ${item.size} Б → $route: ${outcomeText(outcome)}")
            when (outcome) {
                Outcome.Sent -> {
                    if (route == Route.PI) sentToPi++ else sentToDrive++
                    consecutiveIo = 0
                }

                Outcome.AlreadyThere -> {
                    alreadyThere++
                    consecutiveIo = 0
                }

                is Outcome.Failed -> {
                    failed++
                    if (outcome.connection) {
                        consecutiveIo++
                        if (consecutiveIo >= 2) {
                            stop = StopReason.CONNECTION
                            break
                        }
                    }
                }

                is Outcome.Stopped -> {
                    stop = outcome.reason
                    break
                }
            }
        }

        val waitingLeft = SyncPlanner.waiting(items, records.values.toList(), settings).size
        log(
            "итог: Pi=$sentToPi, Drive=$sentToDrive, уже было=$alreadyThere, " +
                "ошибок=$failed, ждут=$waitingLeft" + (stop?.let { ", стоп=$it" } ?: ""),
        )
        return SyncReport(sentToPi, sentToDrive, alreadyThere, failed, waitingLeft, ping, stop)
    }

    /** Текст итога файла для журнала: без имени файла — только mediaId и размер. */
    private fun outcomeText(outcome: Outcome): String = when (outcome) {
        Outcome.Sent -> "Sent"
        Outcome.AlreadyThere -> "AlreadyThere"
        is Outcome.Failed -> "Failed(conn=${outcome.connection}" +
            (outcome.error?.let { ", $it" } ?: "") + ")"
        is Outcome.Stopped -> "Stopped(${outcome.reason})"
    }

    /**
     * Хеш файла: null — файл не читается целиком (не открылся, обрыв чтения
     * или длина не равна item.size). Ошибка файла, не связи.
     */
    private fun hashFile(item: MediaItem): String? {
        var fileError = false
        val hash = try {
            // Sha256.hex читает до конца: недочитанный файл виден по -1 в read
            CountingStream(source.open(item), item.size) { fileError = true }
                .use { Sha256.hex(it) }
        } catch (_: IOException) {
            return null
        } catch (_: SecurityException) {
            return null
        }
        return if (fileError) null else hash
    }

    /**
     * Один файл: хеш (если ещё нет), копирование статуса по совпадению хеша,
     * затем поиск на цели и загрузка. 422 — одна повторная попытка с новым хешем.
     */
    private fun processFile(
        route: Route,
        item: MediaItem,
        start: SyncRecord,
        records: MutableMap<Long, SyncRecord>,
        uploadedByHash: HashMap<String, SyncRecord>,
    ): Outcome {
        var record = start

        if (record.sha256 == null) {
            val hash = hashFile(item)
            if (hash == null) {
                if (isStopped()) return Outcome.Stopped(StopReason.CANCELLED)
                return Outcome.Failed(connection = false)
            }
            record = record.copy(sha256 = hash)
            store.put(record)
            records[record.mediaId] = record
        }

        val hash = record.sha256!!
        val readyElsewhere = uploadedByHash[hash]?.takeIf { it.mediaId != item.id }
        if (readyElsewhere != null) {
            // Где-то уже лежит копия этого содержимого — оба статуса берём оттуда.
            record = record.copy(
                piUploaded = record.piUploaded || readyElsewhere.piUploaded,
                driveUploaded = record.driveUploaded || readyElsewhere.driveUploaded,
                uploadedAtMillis = record.uploadedAtMillis ?: clock.millis(),
            )
            store.put(record)
            records[record.mediaId] = record
            remember(uploadedByHash, record)
            return Outcome.AlreadyThere
        }

        var currentHash = hash
        var retried422 = false

        /** Поток для upload: сбой открытия или чтения — ошибка файла, не связи. */
        var fileError = false
        fun openForUpload(): InputStream = try {
            fileError = false
            CountingStream(source.open(item), item.size) { fileError = true }
        } catch (e: IOException) {
            fileError = true
            throw e
        }

        while (true) {
            try {
                val present = when (route) {
                    Route.PI -> pi!!.exists(currentHash)
                    Route.DRIVE -> cloud!!.exists(currentHash)
                    Route.NONE -> error("нет цели")
                }
                if (!present) {
                    when (route) {
                        Route.PI -> pi!!.upload(currentHash, item) { openForUpload() }
                        Route.DRIVE -> cloud!!.upload(currentHash, item) { openForUpload() }
                        Route.NONE -> error("нет цели")
                    }
                }
                // Успех цели окончателен: дочитал клиент или нет — файл отправлен.
                record = markUploaded(record, route)
                store.put(record)
                records[record.mediaId] = record
                remember(uploadedByHash, record)
                return if (present) Outcome.AlreadyThere else Outcome.Sent
            } catch (e: PiException) {
                when {
                    e.reason == PiException.Reason.HASH_MISMATCH && !retried422 -> {
                        retried422 = true
                        val newHash = hashFile(item)
                        if (newHash == null) {
                            if (isStopped()) return Outcome.Stopped(StopReason.CANCELLED)
                            return Outcome.Failed(connection = false)
                        }
                        currentHash = newHash
                        record = record.copy(sha256 = newHash)
                        store.put(record)
                        records[record.mediaId] = record
                    }

                    e.reason == PiException.Reason.UNAUTHORIZED ->
                        return Outcome.Stopped(StopReason.UNAUTHORIZED)

                    e.reason == PiException.Reason.UNAVAILABLE ->
                        return Outcome.Stopped(StopReason.ARCHIVE_UNAVAILABLE)

                    e.reason == PiException.Reason.NO_SPACE ->
                        return Outcome.Stopped(StopReason.NO_SPACE)

                    else -> return Outcome.Failed(connection = false, error = e.javaClass.simpleName)
                }
            } catch (e: IOException) {
                if (isStopped()) return Outcome.Stopped(StopReason.CANCELLED)
                if (fileError) return Outcome.Failed(connection = false, error = e.javaClass.simpleName)
                return Outcome.Failed(connection = true, error = e.javaClass.simpleName)
            } catch (e: CloudStoppedException) {
                return Outcome.Stopped(StopReason.CLOUD)
            } catch (e: SecurityException) {
                return Outcome.Failed(connection = false, error = e.javaClass.simpleName)
            }
        }
    }

    private fun markUploaded(record: SyncRecord, route: Route): SyncRecord = record.copy(
        piUploaded = if (route == Route.PI) true else record.piUploaded,
        driveUploaded = if (route == Route.PI) record.driveUploaded else true,
        uploadedAtMillis = record.uploadedAtMillis ?: clock.millis(),
    )

    /** Индекс отправленных по хешу: обновляется после каждого успешного файла. */
    private fun remember(uploadedByHash: HashMap<String, SyncRecord>, record: SyncRecord) {
        val hash = record.sha256 ?: return
        if (record.piUploaded || record.driveUploaded) uploadedByHash[hash] = record
    }

    private fun route(settings: SyncSettings, ping: PingResult?): Route = when (settings.target) {
        SyncSettings.Target.DRIVE_ONLY -> if (cloud != null) Route.DRIVE else Route.NONE
        SyncSettings.Target.PI_ONLY ->
            if (pi != null && ping == PingResult.HOME) Route.PI else Route.NONE

        SyncSettings.Target.AUTO -> when {
            pi != null && ping == PingResult.HOME -> Route.PI
            cloud != null -> Route.DRIVE
            else -> Route.NONE
        }
    }
}

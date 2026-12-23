package photosync.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

class SyncEngineTest {

    private val camera = "DCIM/Camera"
    private val zone = ZoneId.of("UTC")
    private val now = 1_700_000_000_000L
    private val start = now - 30 * DAY
    private val clock = Clock.fixed(Instant.ofEpochMilli(now), zone)
    private val settings = SyncSettings(
        target = SyncSettings.Target.AUTO,
        driveAfterDays = 1,
        folders = setOf(camera),
        startFromMillis = start,
    )

    private val source = FakeSource()
    private val store = FakeStore()
    private val pi = FakePi()
    private val cloud = FakeCloud()
    private var stopped = false

    private fun engine(
        pi: ArchiveTarget? = this.pi,
        cloud: CloudTarget? = this.cloud,
        log: (String) -> Unit = {},
    ) = SyncEngine(source, store, pi, cloud, clock, isStopped = { stopped }, log = log)

    private fun run(target: SyncSettings.Target = settings.target, pi: ArchiveTarget? = this.pi): SyncReport =
        engine(pi = pi).run(settings.copy(target = target))

    private fun item(
        id: Long = 1,
        folder: String = camera,
        size: Long = sizeOf(id),
        modifiedMillis: Long = now - DAY,
        addedMillis: Long = start,
        name: String = "IMG_$id.jpg",
    ) = MediaItem(
        id = id,
        name = name,
        folder = folder,
        size = size,
        modifiedMillis = modifiedMillis,
        takenMillis = null,
        addedMillis = addedMillis,
        mimeType = "image/jpeg",
    )

    private fun record(
        mediaId: Long = 1,
        size: Long = sizeOf(mediaId),
        modifiedMillis: Long = now - DAY,
        firstSeenMillis: Long = start,
        sha256: String? = null,
        piUploaded: Boolean = false,
        driveUploaded: Boolean = false,
        excluded: Boolean = false,
        forced: Boolean = false,
        uploadedAtMillis: Long? = null,
    ) = SyncRecord(
        mediaId, size, modifiedMillis, firstSeenMillis, sha256,
        piUploaded, driveUploaded, excluded, forced, uploadedAtMillis,
    )

    private fun seed(items: List<MediaItem>, records: List<SyncRecord>) {
        source.items = items
        store.records = records.toMutableList()
        for (item in items) source.content[item.id] = "content-${item.id}".toByteArray()
    }

    /** Длина содержимого по умолчанию из seed: size файла должен ей равняться. */
    private fun sizeOf(id: Long): Long = "content-$id".toByteArray().size.toLong()

    private fun hashOf(id: Long): String =
        hashOf("content-$id".toByteArray())

    private fun hashOf(bytes: ByteArray): String =
        Sha256.hex(ByteArrayInputStream(bytes))

    // --- сверка и путь файла ---

    @Test
    fun `new file goes from source to pi status in store`() {
        seed(listOf(item(size = 5)), emptyList())
        source.content[1] = "hello".toByteArray()

        val report = run()

        assertEquals(1, report.sentToPi)
        assertEquals(0, report.waiting)
        assertNull(report.stop)
        val stored = store.records.single()
        assertTrue(stored.piUploaded)
        assertEquals(hashOf("hello".toByteArray()), stored.sha256, "хеш записан в store")
        assertTrue(store.puts.any { it.sha256 != null && !it.piUploaded }, "хеш записан до загрузки")
        assertEquals(hashOf("hello".toByteArray()), pi.uploads.single().first)
    }

    @Test
    fun `reconciliation puts new records and deletes vanished into store`() {
        seed(listOf(item(id = 1)), listOf(record(mediaId = 7)))

        run()

        assertTrue(store.deletes.contains(7L), "запись исчезнувшего файла удалена")
        assertTrue(store.puts.any { it.mediaId == 1L && it.sha256 == null }, "новая запись в store")
        assertEquals(listOf(1L), store.records.map { it.mediaId })
    }

    @Test
    fun `uploads follow added time then id order`() {
        val old = item(id = 10, addedMillis = start)
        val newerA = item(id = 3, addedMillis = start + DAY)
        val newerB = item(id = 2, addedMillis = start + DAY)
        seed(listOf(newerB, old, newerA), listOf(old, newerA, newerB).map { record(mediaId = it.id) })

        run()

        assertEquals(listOf(10L, 2L, 3L), pi.uploads.map { it.second.id })
    }

    // --- выбор цели ---

    @Test
    fun `auto with home sends everything to pi`() {
        seed(listOf(item()), listOf(record()))
        pi.pingResult = PingResult.HOME

        val report = run()

        assertEquals(1, report.sentToPi)
        assertEquals(PingResult.HOME, report.ping)
        assertEquals(0, cloud.uploads.size, "в Drive не отправлялось")
        assertEquals(0, cloud.existsCalls)
    }

    @Test
    fun `auto with foreign ping sends due files to drive`() {
        seed(listOf(item()), listOf(record(sha256 = "abc")))
        pi.pingResult = PingResult.FOREIGN
        cloud.onExists = { false }

        val report = run()

        assertEquals(1, report.sentToDrive)
        assertEquals(PingResult.FOREIGN, report.ping)
        assertEquals(0, pi.existsCalls, "на Pi не обращались")
        assertEquals(emptyList<String>(), pi.uploads.map { it.first })
    }

    @Test
    fun `auto with unavailable ping sends due files to drive`() {
        seed(listOf(item()), listOf(record(sha256 = "abc")))
        pi.pingResult = PingResult.UNAVAILABLE

        val report = run()

        assertEquals(1, report.sentToDrive)
        assertEquals(PingResult.UNAVAILABLE, report.ping)
        assertEquals(0, pi.existsCalls)
    }

    @Test
    fun `auto with unreachable ping sends due files to drive`() {
        seed(listOf(item()), listOf(record(sha256 = "abc")))
        pi.pingResult = PingResult.UNREACHABLE

        val report = run()

        assertEquals(1, report.sentToDrive)
        assertEquals(PingResult.UNREACHABLE, report.ping)
        assertEquals(0, pi.existsCalls)
    }

    @Test
    fun `auto without home waits for drive only after n calendar days`() {
        val fresh = item(id = 1, addedMillis = now)
        val due = item(id = 2, addedMillis = start)
        seed(
            listOf(fresh, due),
            listOf(
                record(mediaId = 1, sha256 = "a", firstSeenMillis = now),
                record(mediaId = 2, sha256 = "b", firstSeenMillis = now - 2 * DAY),
            ),
        )
        pi.pingResult = PingResult.UNREACHABLE

        val report = run()

        assertEquals(listOf(2L), cloud.uploads.map { it.second.id }, "свежий файл ещё не ждёт отправки")
        assertEquals(1, report.waiting)
        assertEquals(listOf(1L), SyncPlanner.waiting(
            source.items, store.records, settings,
        ).map { it.first.id })
    }

    @Test
    fun `pi only sends to pi and never to drive`() {
        seed(listOf(item()), listOf(record()))
        pi.pingResult = PingResult.HOME

        val report = run(target = SyncSettings.Target.PI_ONLY)

        assertEquals(1, report.sentToPi)
        assertEquals(0, cloud.uploads.size)
        assertEquals(0, cloud.existsCalls)
        assertEquals(PingResult.HOME, report.ping)
    }

    @Test
    fun `pi only without home sends nothing`() {
        seed(listOf(item()), listOf(record(sha256 = "abc")))
        pi.pingResult = PingResult.FOREIGN

        val report = run(target = SyncSettings.Target.PI_ONLY)

        assertNull(report.stop)
        assertEquals(0, report.sentToPi)
        assertEquals(0, report.sentToDrive, "в Drive не переключаемся")
        assertEquals(1, report.waiting)
        assertEquals(0, cloud.uploads.size)
    }

    @Test
    fun `drive only sends without ping and without waiting days`() {
        seed(listOf(item()), listOf(record())) // firstSeen = start, но ждать не нужно
        pi.pingResult = PingResult.HOME

        val report = run(target = SyncSettings.Target.DRIVE_ONLY)

        assertEquals(0, pi.pingCalls, "ping не вызывается")
        assertEquals(1, report.sentToDrive)
        assertNull(report.ping)
        assertEquals(0, report.waiting)
    }

    @Test
    fun `auto with null pi goes to drive`() {
        seed(listOf(item()), listOf(record(sha256 = "abc")))
        pi.pingResult = PingResult.HOME

        val report = engine(pi = null).run(settings)

        assertEquals(1, report.sentToDrive)
        assertNull(report.ping, "без pi ping не вызывается")
        assertEquals(0, pi.existsCalls)
    }

    @Test
    fun `pi only with null pi does nothing`() {
        seed(listOf(item()), listOf(record(sha256 = "abc")))

        val report = engine(pi = null).run(settings.copy(target = SyncSettings.Target.PI_ONLY))

        assertNull(report.stop)
        assertEquals(0, report.sentToPi)
        assertEquals(0, report.sentToDrive)
        assertEquals(1, report.waiting)
    }

    @Test
    fun `null cloud with auto home sends to pi`() {
        seed(listOf(item()), listOf(record()))
        pi.pingResult = PingResult.HOME

        val report = engine(cloud = null).run(settings)

        assertEquals(1, report.sentToPi)
        assertNull(report.stop)
    }

    @Test
    fun `both targets null is not an error`() {
        seed(listOf(item()), listOf(record(sha256 = "abc")))

        val report = engine(pi = null, cloud = null).run(settings)

        assertNull(report.stop)
        assertEquals(0, report.sentToPi)
        assertEquals(0, report.sentToDrive)
        assertEquals(1, report.waiting)
    }

    // --- одинаковое содержимое ---

    @Test
    fun `same content is uploaded once and both files are marked`() {
        seed(
            listOf(item(id = 1, size = 4), item(id = 2, size = 4)),
            listOf(record(mediaId = 1, size = 4), record(mediaId = 2, size = 4)),
        )
        source.content[1] = "same".toByteArray()
        source.content[2] = "same".toByteArray()

        val report = run()

        assertEquals(1, pi.uploads.size, "загрузка одна")
        assertEquals(1, report.sentToPi)
        assertEquals(1, report.alreadyThere, "второй отмечен без загрузки")
        assertEquals(0, report.waiting)
        assertTrue(store.records.all { it.piUploaded })
        assertTrue(store.records.all { it.sha256 == hashOf("same".toByteArray()) })
    }

    @Test
    fun `copy already on pi skips drive and keeps pi status`() {
        val hash = hashOf("same".toByteArray())
        seed(
            listOf(item(id = 1, size = 4), item(id = 2, size = 4)),
            listOf(
                record(mediaId = 1, size = 4, sha256 = hash, piUploaded = true),
                record(mediaId = 2, size = 4, sha256 = hash),
            ),
        )
        source.content[1] = "same".toByteArray()
        source.content[2] = "same".toByteArray()
        pi.pingResult = PingResult.FOREIGN // маршрут Drive

        val report = run()

        assertEquals(0, cloud.existsCalls, "в Drive не обращались")
        assertEquals(0, cloud.uploads.size)
        assertEquals(0, report.sentToDrive)
        assertEquals(1, report.alreadyThere)
        assertTrue(store.records.first { it.mediaId == 2L }.piUploaded, "статус Pi скопирован")
        assertEquals(0, report.waiting)
    }

    // --- ошибки Pi ---

    @Test
    fun `401 stops pi and does not send to drive`() {
        seed(listOf(item(id = 1), item(id = 2)), listOf(record(mediaId = 1), record(mediaId = 2)))
        pi.pingResult = PingResult.HOME
        pi.onUpload = { _, _ -> throw PiException.of(401, "no") }

        val report = run()

        assertEquals(StopReason.UNAUTHORIZED, report.stop)
        assertEquals(0, report.sentToPi)
        assertEquals(0, cloud.uploads.size, "в Drive в том же проходе не уходим")
        assertEquals(0, cloud.existsCalls)
        assertEquals(2, report.waiting)
    }

    @Test
    fun `503 stops pi and does not send to drive`() {
        seed(listOf(item()), listOf(record()))
        pi.pingResult = PingResult.HOME
        pi.onExists = { throw PiException.of(503, "archive down") }

        val report = run()

        assertEquals(StopReason.ARCHIVE_UNAVAILABLE, report.stop)
        assertEquals(0, cloud.uploads.size)
        assertEquals(1, report.waiting)
    }

    @Test
    fun `507 stops pi and does not send to drive`() {
        seed(listOf(item()), listOf(record()))
        pi.pingResult = PingResult.HOME
        pi.onUpload = { _, _ -> throw PiException.of(507, "no space") }

        val report = run()

        assertEquals(StopReason.NO_SPACE, report.stop)
        assertEquals(0, cloud.uploads.size)
        assertEquals(1, report.waiting)
    }

    @Test
    fun `422 recomputes hash and retry succeeds`() {
        seed(listOf(item(size = 6)), listOf(record(size = 6)))
        source.content[1] = "first!".toByteArray() // длина та же, что у "second"
        val firstHash = hashOf("first!".toByteArray())
        val secondHash = hashOf("second".toByteArray())
        var calls = 0
        pi.onUpload = { hash, _ ->
            calls++
            if (calls == 1) {
                assertEquals(firstHash, hash, "первая попытка со старым хешем")
                source.content[1] = "second".toByteArray() // файл изменили под ногами
                throw PiException.of(422, "mismatch")
            }
            assertEquals(secondHash, hash, "повтор с пересчитанным хешем")
        }

        val report = run()

        assertEquals(1, report.sentToPi)
        assertEquals(0, report.failed)
        assertNull(report.stop)
        assertEquals(2, pi.uploads.size)
        assertEquals(secondHash, store.records.single().sha256, "новый хеш записан")
    }

    @Test
    fun `second 422 fails the file but not the pass`() {
        seed(listOf(item(id = 1), item(id = 2)), listOf(record(mediaId = 1), record(mediaId = 2)))
        var uploads = 0
        pi.onUpload = { _, item ->
            uploads++
            if (item.id == 1L) throw PiException.of(422, "mismatch")
        }

        val report = run()

        assertEquals(1, report.failed, "второй 422 — ошибка файла")
        assertNull(report.stop, "422 не останавливает проход")
        assertEquals(1, report.sentToPi, "второй файл отправлен")
        assertEquals(1, report.waiting)
        assertEquals(3, uploads, "файл 1: две попытки, файл 2: одна")
    }

    @Test
    fun `500 fails the file but does not stop`() {
        seed(listOf(item(id = 1), item(id = 2)), listOf(record(mediaId = 1), record(mediaId = 2)))
        pi.onUpload = { _, item -> if (item.id == 1L) throw PiException.of(500, "boom") }

        val report = run()

        assertEquals(1, report.failed)
        assertNull(report.stop)
        assertEquals(1, report.sentToPi, "второй файл доехал")
        assertEquals(listOf(1L, 2L), pi.uploads.map { it.second.id })
    }

    @Test
    fun `one io exception does not stop the pass`() {
        seed(listOf(item(id = 1), item(id = 2)), listOf(record(mediaId = 1), record(mediaId = 2)))
        var calls = 0
        pi.onExists = { calls++; if (calls == 1) throw IOException("reset") else false }

        val report = run()

        assertEquals(1, report.failed)
        assertNull(report.stop)
        assertEquals(1, report.sentToPi)
    }

    @Test
    fun `two io exceptions in a row stop with connection`() {
        seed(listOf(item(id = 1), item(id = 2)), listOf(record(mediaId = 1), record(mediaId = 2)))
        pi.onExists = { throw IOException("gone") }

        val report = run()

        assertEquals(StopReason.CONNECTION, report.stop)
        assertEquals(2, report.failed)
        assertEquals(0, report.sentToPi)
        assertEquals(2, report.waiting)
    }

    @Test
    fun `successful file resets the io counter`() {
        seed(
            listOf(item(id = 1), item(id = 2), item(id = 3)),
            listOf(record(mediaId = 1), record(mediaId = 2), record(mediaId = 3)),
        )
        pi.onExists = { hash ->
            if (hash == hashOf(1L) || hash == hashOf(3L)) throw IOException("reset") else false
        }

        val report = run()

        assertNull(report.stop, "успех между двумя IOException не даёт остановки")
        assertEquals(2, report.failed, "IOException у файлов 1 и 3")
        assertEquals(1, report.sentToPi, "успешен только файл 2")
    }

    @Test
    fun `upload broken mid-stream twice stops with connection`() {
        seed(listOf(item(id = 1), item(id = 2)), listOf(record(mediaId = 1), record(mediaId = 2)))
        pi.pingResult = PingResult.HOME
        pi.uploadBody = { _, _, open ->
            val stream = open()
            stream.read() // оборвались после первого байта
            stream.close()
            throw IOException("связь оборвалась")
        }

        val report = run()

        assertEquals(StopReason.CONNECTION, report.stop, "обрыв связи — не ошибка файла")
        assertEquals(2, report.failed)
        assertEquals(0, report.sentToPi)
    }

    @Test
    fun `upload succeeds after reopening a partially read stream`() {
        seed(listOf(item()), listOf(record()))
        pi.pingResult = PingResult.HOME
        pi.uploadBody = { _, _, open ->
            val first = open()
            first.read()
            first.close() // недочитанный поток закрыт — это не ошибка файла
            open().use { stream -> while (stream.read() != -1) { } }
        }

        val report = run()

        assertEquals(1, report.sentToPi)
        assertEquals(0, report.failed)
        assertNull(report.stop)
        assertEquals(1, pi.uploads.size)
    }

    // --- файл не читается ---

    @Test
    fun `unreadable file fails without connection stop`() {
        seed(listOf(item(id = 1), item(id = 2)), listOf(record(mediaId = 1), record(mediaId = 2)))
        source.failing += 1L

        val report = run()

        assertEquals(1, report.failed)
        assertNull(report.stop, "ошибка чтения файла — не обрыв связи")
        assertEquals(1, report.sentToPi, "второй файл отправлен")
        assertEquals(0, pi.uploads.count { it.second.id == 1L })
        assertNull(store.records.first { it.mediaId == 1L }.sha256, "хеш не записан")
    }

    @Test
    fun `security exception on open fails the file`() {
        seed(listOf(item(id = 1), item(id = 2)), listOf(record(mediaId = 1), record(mediaId = 2)))
        source.denied += 1L

        val report = run()

        assertEquals(1, report.failed)
        assertNull(report.stop)
        assertEquals(1, report.sentToPi)
    }

    @Test
    fun `open failure during upload is a file error not a connection break`() {
        seed(
            listOf(item(id = 1), item(id = 2), item(id = 3)),
            listOf(
                record(mediaId = 1, sha256 = "abc"),
                record(mediaId = 2, sha256 = "def"),
                record(mediaId = 3, sha256 = "ghi"),
            ),
        )
        source.failing += 1L // хеш уже в записи, файл не откроется при загрузке
        source.failing += 2L

        val report = run()

        assertNull(report.stop, "ошибка открытия файла — не обрыв связи")
        assertEquals(2, report.failed)
        assertEquals(1, report.sentToPi, "третий файл отправлен")
    }

    @Test
    fun `short file fails hashing as a file error`() {
        seed(listOf(item(id = 1), item(id = 2)), listOf(record(mediaId = 1), record(mediaId = 2)))
        source.content[1] = "short".toByteArray() // 5 байт при size из seed

        val report = run()

        assertEquals(1, report.failed)
        assertNull(report.stop, "короткий файл — не обрыв связи")
        assertEquals(1, report.sentToPi, "второй файл отправлен")
        assertNull(store.records.first { it.mediaId == 1L }.sha256, "хеш не записан")
    }

    // --- ошибка Drive ---

    @Test
    fun `cloud stopped exception stops the pass`() {
        seed(listOf(item()), listOf(record(sha256 = "abc")))
        pi.pingResult = PingResult.UNREACHABLE
        cloud.onExists = { throw CloudStoppedException("no token") }

        val report = run()

        assertEquals(StopReason.CLOUD, report.stop)
        assertEquals(0, report.sentToDrive)
        assertEquals(1, report.waiting)
    }

    // --- отмена ---

    @Test
    fun `cancel between files keeps already sent records`() {
        seed(listOf(item(id = 1), item(id = 2)), listOf(record(mediaId = 1), record(mediaId = 2)))
        pi.onUpload = { _, _ -> stopped = true } // отмена во время первой загрузки

        val report = run()

        assertEquals(StopReason.CANCELLED, report.stop)
        assertEquals(1, report.sentToPi, "первая запись в store")
        assertTrue(store.records.first { it.mediaId == 1L }.piUploaded)
        assertFalse(store.records.first { it.mediaId == 2L }.piUploaded)
        assertEquals(0, pi.uploads.count { it.second.id == 2L }, "второй файл не начинался")
        assertEquals(1, report.waiting)
    }

    @Test
    fun `cancel during upload stops with cancelled`() {
        seed(listOf(item()), listOf(record()))
        pi.onExists = { stopped = true; throw IOException("cancelled call") } // OkHttp брошен по отмене

        val report = run()

        assertEquals(StopReason.CANCELLED, report.stop)
        assertEquals(0, report.sentToPi)
        assertEquals(1, report.waiting)
    }

    @Test
    fun `cancel before the pass does not send anything`() {
        seed(listOf(item()), listOf(record()))
        stopped = true

        val report = run()

        assertEquals(StopReason.CANCELLED, report.stop)
        assertEquals(0, pi.uploads.size)
        assertEquals(0, report.sentToPi)
    }

    // --- пометки и время отметки ---

    @Test
    fun `upload to pi sets uploadedAtMillis from clock`() {
        seed(listOf(item()), listOf(record()))
        pi.pingResult = PingResult.HOME

        run()

        assertEquals(now, store.records.single().uploadedAtMillis)
    }

    @Test
    fun `upload to drive sets uploadedAtMillis from clock`() {
        seed(listOf(item()), listOf(record(sha256 = "abc")))
        pi.pingResult = PingResult.UNREACHABLE

        run()

        assertEquals(now, store.records.single().uploadedAtMillis)
    }

    @Test
    fun `existing uploadedAtMillis is not overwritten`() {
        val old = now - 5 * DAY
        seed(listOf(item()), listOf(record(uploadedAtMillis = old)))
        pi.pingResult = PingResult.HOME

        run()

        assertEquals(old, store.records.single().uploadedAtMillis)
    }

    @Test
    fun `readyElsewhere sets uploadedAtMillis from clock`() {
        val hash = hashOf("same".toByteArray())
        seed(
            listOf(item(id = 1, size = 4), item(id = 2, size = 4)),
            listOf(
                record(mediaId = 1, size = 4, sha256 = hash, piUploaded = true),
                record(mediaId = 2, size = 4, sha256 = hash),
            ),
        )
        source.content[1] = "same".toByteArray()
        source.content[2] = "same".toByteArray()
        pi.pingResult = PingResult.FOREIGN

        run()

        assertEquals(now, store.records.first { it.mediaId == 2L }.uploadedAtMillis)
    }

    @Test
    fun `excluded file is not sent`() {
        seed(listOf(item()), listOf(record(excluded = true)))
        pi.pingResult = PingResult.HOME

        val report = run()

        assertEquals(0, report.sentToPi)
        assertTrue(store.records.single().excluded, "пометка сохраняется")
        assertEquals(0, report.waiting)
    }

    @Test
    fun `forced file outside folders and older than start date is sent`() {
        seed(
            listOf(item(folder = "Pictures/Other", addedMillis = start - DAY)),
            listOf(record(forced = true)),
        )
        pi.pingResult = PingResult.HOME

        val report = run()

        assertEquals(1, report.sentToPi)
        assertTrue(store.records.single().forced, "пометка сохраняется")
        assertEquals(now, store.records.single().uploadedAtMillis)
    }

    // --- журнал ---

    @Test
    fun `engine logs route and file outcomes without file name`() {
        seed(
            listOf(item(id = 1, name = "secret-name.jpg")),
            listOf(record(mediaId = 1, sha256 = "abc")),
        )
        pi.pingResult = PingResult.HOME
        val lines = mutableListOf<String>()

        val report = engine(log = { lines += it }).run(settings)

        assertEquals(1, report.sentToPi)
        assertTrue(lines.any { it == "ping=HOME, маршрут=PI" }, "строка маршрута: $lines")
        assertTrue(lines.any { it.startsWith("#1 ") && it.endsWith("→ PI: Sent") }, "строка файла: $lines")
        assertTrue(lines.any { it.startsWith("итог:") }, "итог: $lines")
        assertTrue(lines.none { it.contains("secret-name.jpg") }, "имя файла не попадает в журнал")
    }

    // --- фейки ---

    private class FakeSource : MediaSource {
        var items: List<MediaItem> = emptyList()
        val content = HashMap<Long, ByteArray>()
        val failing = HashSet<Long>()
        val denied = HashSet<Long>()

        override fun list(): List<MediaItem> = items

        override fun open(item: MediaItem): InputStream {
            if (item.id in denied) throw SecurityException("нет доступа к ${item.id}")
            if (item.id in failing) throw IOException("файл пропал: ${item.id}")
            return ByteArrayInputStream(content[item.id] ?: ByteArray(0))
        }
    }

    private class FakeStore : SyncStore {
        var records: MutableList<SyncRecord> = mutableListOf()
        val puts = mutableListOf<SyncRecord>()
        val deletes = mutableListOf<Long>()

        override fun all(): List<SyncRecord> = records

        override fun put(record: SyncRecord) {
            puts += record
            val index = records.indexOfFirst { it.mediaId == record.mediaId }
            if (index >= 0) records[index] = record else records.add(record)
        }

        override fun delete(mediaId: Long) {
            deletes += mediaId
            records.removeAll { it.mediaId == mediaId }
        }
    }

    private class FakePi : ArchiveTarget {
        var pingResult: PingResult = PingResult.HOME
        var pingCalls = 0
        var existsCalls = 0
        var onExists: (String) -> Boolean = { false }
        var onUpload: (String, MediaItem) -> Unit = { _, _ -> }

        /** Как читается поток при загрузке: по умолчанию до конца, как PiClient. */
        var uploadBody: (String, MediaItem, () -> InputStream) -> Unit = { _, _, open ->
            open().use { stream -> while (stream.read() != -1) { /* до конца */ } }
        }

        val uploads = mutableListOf<Pair<String, MediaItem>>()

        override fun ping(): PingResult {
            pingCalls++
            return pingResult
        }

        override fun exists(sha256: String): Boolean {
            existsCalls++
            return onExists(sha256)
        }

        override fun upload(sha256: String, item: MediaItem, open: () -> InputStream) {
            uploadBody(sha256, item, open)
            uploads += sha256 to item
            onUpload(sha256, item)
        }
    }

    private class FakeCloud : CloudTarget {
        var existsCalls = 0
        var onExists: (String) -> Boolean = { false }
        var onUpload: (String, MediaItem) -> Unit = { _, _ -> }
        val uploads = mutableListOf<Pair<String, MediaItem>>()

        override fun exists(sha256: String): Boolean {
            existsCalls++
            return onExists(sha256)
        }

        override fun upload(sha256: String, item: MediaItem, open: () -> InputStream) {
            open().use { stream -> while (stream.read() != -1) { /* до конца */ } }
            uploads += sha256 to item
            onUpload(sha256, item)
        }
    }

    private companion object {
        const val DAY = 24 * 60 * 60 * 1000L
    }
}

package photosync.app.log

import java.io.File
import java.time.Clock
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * Журнал отладки в два файла с ротацией. Без Android API: время берётся из [clock],
 * каталог журнала — переданный [dir]. Любые ошибки ввода-вывода проглатываются:
 * журнал не должен ронять приложение. Секреты и имена файлов сюда не пишутся.
 */
class AppLog(
    private val dir: File,
    private val clock: Clock = Clock.systemDefaultZone(),
    private val maxBytes: Long = 512 * 1024,
) {
    @Volatile
    var enabled: Boolean = false

    /** Дописывает одну строку, при необходимости повернув журнал заранее. */
    @Synchronized
    fun log(tag: String, message: String) {
        if (!enabled) return
        try {
            if (!dir.exists()) dir.mkdirs()
            val file = File(dir, FILE_NAME)
            if (file.exists() && file.length() >= maxBytes) {
                val old = File(dir, OLD_NAME)
                if (old.exists()) old.delete()
                file.renameTo(old)
            }
            val line = FORMATTER.format(LocalDateTime.ofInstant(clock.instant(), clock.zone)) +
                " $tag: $message\n"
            file.appendBytes(line.toByteArray(Charsets.UTF_8))
        } catch (_: Exception) {
            // Ошибка журнала не должна ломать проход.
        }
    }

    /** Весь журнал: старый файл сверху, затем текущий. Нет файлов — пустая строка. */
    @Synchronized
    fun read(): String = buildString {
        append(readFile(OLD_NAME))
        append(readFile(FILE_NAME))
    }

    /** Суммарный размер обоих файлов журнала. */
    @Synchronized
    fun sizeBytes(): Long = sizeOf(FILE_NAME) + sizeOf(OLD_NAME)

    /** Удаляет оба файла журнала. */
    @Synchronized
    fun clear() {
        for (name in listOf(FILE_NAME, OLD_NAME)) {
            try {
                File(dir, name).delete()
            } catch (_: Exception) {
                // Игнорируем: журнал не должен ронять приложение.
            }
        }
    }

    private fun readFile(name: String): String = try {
        val file = File(dir, name)
        if (file.exists()) file.readText(Charsets.UTF_8) else ""
    } catch (_: Exception) {
        ""
    }

    private fun sizeOf(name: String): Long = try {
        val file = File(dir, name)
        if (file.exists()) file.length() else 0L
    } catch (_: Exception) {
        0L
    }

    private companion object {
        const val FILE_NAME = "app.log"
        const val OLD_NAME = "app.log.1"
        val FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS")
    }
}

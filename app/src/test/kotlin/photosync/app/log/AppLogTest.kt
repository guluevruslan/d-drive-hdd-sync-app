package photosync.app.log

import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AppLogTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val clock = Clock.fixed(Instant.parse("2026-12-23T02:00:03.123Z"), ZoneId.of("UTC"))

    private fun logDir(): File = File(temp.root, "logs")

    @Test
    fun disabledWritesNothing() {
        val log = AppLog(logDir(), clock)
        log.log("App", "запуск процесса")

        assertFalse(File(logDir(), "app.log").exists())
        assertEquals("", log.read())
        assertEquals(0L, log.sizeBytes())
    }

    @Test
    fun enabledWritesFormattedLine() {
        val log = AppLog(logDir(), clock)
        log.enabled = true
        log.log("Tag", "сообщение")

        val file = File(logDir(), "app.log")
        assertTrue(file.exists())
        assertEquals("2026-12-23 02:00:03.123 Tag: сообщение\n", file.readText(Charsets.UTF_8))
        assertEquals("2026-12-23 02:00:03.123 Tag: сообщение\n", log.read())
        assertEquals(file.length(), log.sizeBytes())
    }

    @Test
    fun rotatesAndReadsOldThenNew() {
        val log = AppLog(logDir(), clock, maxBytes = 40)
        log.enabled = true
        // Одна строка — 29 байт: после второй 58 ≥ 40, третья уходит в новый файл.
        log.log("A", "1")
        log.log("A", "2")
        log.log("A", "3")
        log.log("A", "4")
        log.log("A", "5")

        val read = log.read()
        assertTrue("старая ротация удалена", !read.contains("A: 1"))
        assertTrue("старая ротация удалена", !read.contains("A: 2"))
        val lines = read.trim().lines()
        assertEquals(3, lines.size)
        assertTrue(lines[0].endsWith("A: 3"))
        assertTrue(lines[1].endsWith("A: 4"))
        assertTrue(lines[2].endsWith("A: 5"))
        assertTrue(File(logDir(), "app.log.1").exists())
    }

    @Test
    fun clearRemovesBothFiles() {
        val log = AppLog(logDir(), clock, maxBytes = 10)
        log.enabled = true
        log.log("A", "first")
        log.log("A", "second")
        assertTrue(File(logDir(), "app.log.1").exists())

        log.clear()

        assertFalse(File(logDir(), "app.log").exists())
        assertFalse(File(logDir(), "app.log.1").exists())
        assertEquals("", log.read())
        assertEquals(0L, log.sizeBytes())
    }
}

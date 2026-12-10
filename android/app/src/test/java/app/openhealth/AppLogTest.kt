package app.openhealth

import app.openhealth.data.fmtInt
import app.openhealth.log.AppLog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Locale

class AppLogTest {
    @Test fun `events are checked and values scrubbed`() {
        val log = AppLog(now = { 0 })
        log.add("hc.day", "ms" to 12, "who" to "me@example.com", "obj" to listOf(1))
        log.add("Not An Event")
        val e = log.entries()
        assertEquals(listOf("hc.day", "invalid.event"), e.map { it.e })
        assertEquals(listOf("ms" to "12", "who" to "[redacted]"), e[0].detail)
    }

    @Test fun `earlier runs are read on the log thread and come first`() {
        val f = File.createTempFile("log", ".txt").apply { writeText("+0.0s app.start"); deleteOnExit() }
        val log = AppLog(f)
        log.add("app.start")
        val deadline = System.currentTimeMillis() + 5000
        while (log.entries().isEmpty() && System.currentTimeMillis() < deadline) Thread.sleep(10)
        val text = log.text()
        assertTrue(text, text.startsWith("+0.0s app.start\n\n+"))
    }

    @Test fun `numbers follow the locale, also after it changes`() {
        val was = Locale.getDefault(Locale.Category.FORMAT)
        try {
            Locale.setDefault(Locale.Category.FORMAT, Locale.US)
            assertEquals("12,345", fmtInt(12345))
            Locale.setDefault(Locale.Category.FORMAT, Locale.GERMANY)
            assertEquals("12.345", fmtInt(12345))
        } finally {
            Locale.setDefault(Locale.Category.FORMAT, was)
        }
    }
}

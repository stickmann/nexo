package app.nexo.vpn.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreLogTest {
    @Test
    fun reportKeepsHeaderAndAllLinesWhenSmall() {
        assertEquals("H\na\nb", CoreLog.report("H", listOf("a", "b")))
    }

    @Test
    fun reportKeepsNewestLinesWithinLimit() {
        val lines = (1..100).map { "line-%03d".format(it) }
        val text = CoreLog.report("H", lines, max = 50)
        assertTrue(text.length <= 50)
        assertTrue(text.startsWith("H\n"))
        assertTrue(text.endsWith("line-100"))
        assertTrue("line-001" !in text)
    }
}

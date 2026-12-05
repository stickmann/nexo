package app.nexo.vpn.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FormatTest {
    @Test
    fun bytes() {
        assertEquals("512 Б", formatBytes(512))
        assertEquals("1.5 КБ", formatBytes(1536))
        assertEquals("3.0 ГБ", formatBytes(3L * 1024 * 1024 * 1024))
        assertEquals("150 МБ", formatBytes(150L * 1024 * 1024))
    }

    @Test
    fun duration() {
        assertEquals("01:02:05", formatDuration(3_725_000))
        assertEquals("00:00:00", formatDuration(0))
    }

    @Test
    fun flags() {
        assertEquals("🇩🇪" to "Germany", splitFlag("🇩🇪 Germany"))
        assertEquals("🇳🇱" to "Amsterdam", splitFlag("🇳🇱 | Amsterdam"))
        val (flag, name) = splitFlag("Plain name")
        assertNull(flag)
        assertEquals("Plain name", name)
    }
}

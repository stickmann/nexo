package app.nexo.vpn.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class AnnounceTest {
    @Test
    fun stripsDecorationsAndBlankLines() {
        val raw = "=== Пригласи друга - получи 2 недели подписки ===\n\n  условия в веб-кабинете, раздел \"пригласить\"  \n"
        assertEquals(
            "Пригласи друга - получи 2 недели подписки\nусловия в веб-кабинете, раздел \"пригласить\"",
            tidyAnnounce(raw),
        )
    }

    @Test
    fun keepsPlainText() {
        assertEquals("Скидка 20%", tidyAnnounce("Скидка 20%"))
        assertEquals("", tidyAnnounce(" === \n"))
    }
}

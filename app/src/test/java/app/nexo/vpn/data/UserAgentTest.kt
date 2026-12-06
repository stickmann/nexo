package app.nexo.vpn.data

import app.nexo.vpn.BuildConfig
import org.junit.Assert.assertEquals
import org.junit.Test

class UserAgentTest {
    private val default = "Nexo/${BuildConfig.VERSION_NAME}"

    @Test
    fun defaultIsNexoWithCurrentVersion() {
        assertEquals(default, AppSettings().effectiveUserAgent)
        assertEquals(default, defaultUserAgent())
    }

    @Test
    fun oldSavedDefaultIsReplaced() {
        assertEquals(default, AppSettings(userAgent = "NexoVPN/1.0").effectiveUserAgent)
    }

    @Test
    fun customValueIsKept() {
        assertEquals("Happ/2.0", AppSettings(userAgent = " Happ/2.0 ").effectiveUserAgent)
    }
}

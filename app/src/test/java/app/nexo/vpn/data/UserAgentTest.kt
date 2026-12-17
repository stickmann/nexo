package app.nexo.vpn.data

import app.nexo.vpn.BuildConfig
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class UserAgentTest {
    @Test
    fun defaultIsNexoWithCurrentVersion() {
        assertEquals("Nexo/${BuildConfig.VERSION_NAME}", defaultUserAgent())
    }

    @Test
    fun oldSavedCustomUserAgentIsIgnored() {
        // Прежние версии позволяли задать свой User-Agent: такие настройки должны читаться без ошибок
        val json = Json { ignoreUnknownKeys = true }
        val s = json.decodeFromString(AppSettings.serializer(), """{"userAgent":"Happ/2.0","dns":"9.9.9.9"}""")
        assertEquals("9.9.9.9", s.dns)
    }
}

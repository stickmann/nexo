package app.nexo.vpn.data

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Base64

@RunWith(RobolectricTestRunner::class)
class SubscriptionMetaTest {

    @Test
    fun parsesUserInfoHeader() {
        val info = SubscriptionFetcher.parseUserInfo(
            "upload=1073741824; download=2147483648; total=10737418240; expire=1767225600"
        )
        assertEquals(1073741824L, info["upload"])
        assertEquals(2147483648L, info["download"])
        assertEquals(10737418240L, info["total"])
        assertEquals(1767225600L, info["expire"])
    }

    @Test
    fun userInfoIsTolerant() {
        val info = SubscriptionFetcher.parseUserInfo("Upload=1.5e3;download=;total=0; junk ;expire=0")
        assertEquals(1500L, info["upload"])
        assertEquals(null, info["download"])
        assertEquals(0L, info["total"])
    }

    @Test
    fun decodesBase64Title() {
        val encoded = "base64:" + Base64.getEncoder().encodeToString("Мой VPN 🚀".toByteArray())
        assertEquals("Мой VPN 🚀", SubscriptionFetcher.decodeTitle(encoded))
        assertEquals("Plain", SubscriptionFetcher.decodeTitle("Plain"))
    }

    @Test
    fun defaultNameIsHost() {
        assertEquals("sub.example.com", SubscriptionFetcher.defaultName("https://sub.example.com/api/sub/abc"))
    }

    @Test
    fun usedTraffic() {
        assertEquals(30L, Subscription(name = "s", url = "u", upload = 10, download = 20).used)
    }

    @Test
    fun bodyValueOverridesHeaderValue() {
        val merged = SubscriptionFetcher.mergeMeta(
            httpHeaders = mapOf(
                "profile-title" to "Заголовок",
                "support-url" to "https://header.example",
            ),
            body = "#profile-title: Тело\nvless://b831381d-6324-4d53-ad4f-8cda48b30811@s.example:443#S",
        )
        assertEquals("Тело", merged["profile-title"])
        assertEquals("https://header.example", merged["support-url"])
    }

    @Test
    fun headerUsedWhenBodyHasNoValue() {
        val merged = SubscriptionFetcher.mergeMeta(
            httpHeaders = mapOf("announce" to "Привет"),
            body = "vless://b831381d-6324-4d53-ad4f-8cda48b30811@s.example:443#S",
        )
        assertEquals("Привет", merged["announce"])
    }

    @Test
    fun metaKeysAreCaseInsensitiveAndValuesTrimmed() {
        val merged = SubscriptionFetcher.mergeMeta(
            httpHeaders = mapOf("Profile-Title" to "Из заголовка"),
            body = "#profile-title:  Мой VPN  \nvless://b831381d-6324-4d53-ad4f-8cda48b30811@s.example:443#S",
        )
        assertEquals("Мой VPN", merged["profile-title"])
    }
}

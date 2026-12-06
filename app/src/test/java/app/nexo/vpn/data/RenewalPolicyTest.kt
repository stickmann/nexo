package app.nexo.vpn.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RenewalPolicyTest {
    private val now = 1_800_000_000_000L
    private val day = 86_400L
    private fun sub(expireSec: Long = 0, used: Long = 0, total: Long = 0) =
        Subscription(name = "s", url = "https://x", expire = expireSec, download = used, total = total)

    @Test
    fun onlyHttpsAndTelegramUrls() {
        assertEquals("https://pay.example.com/renew?id=1", RenewalPolicy.safeUrl(" https://pay.example.com/renew?id=1 "))
        assertEquals("tg://resolve?domain=mybot", RenewalPolicy.safeUrl("tg://resolve?domain=mybot"))
        assertEquals("https://t.me/mybot", RenewalPolicy.safeUrl("https://t.me/mybot"))
        assertNull(RenewalPolicy.safeUrl(""))
        assertNull(RenewalPolicy.safeUrl("http://pay.example.com"))
        assertNull(RenewalPolicy.safeUrl("javascript:alert(1)"))
        assertNull(RenewalPolicy.safeUrl("intent://x#Intent;end"))
        assertNull(RenewalPolicy.safeUrl("file:///sdcard/x.html"))
    }

    @Test
    fun urgency() {
        val nowSec = now / 1000
        assertFalse(RenewalPolicy.isUrgent(sub(expireSec = nowSec + 29 * day), now))
        assertTrue(RenewalPolicy.isUrgent(sub(expireSec = nowSec + 2 * day), now))
        assertTrue(RenewalPolicy.isUrgent(sub(expireSec = nowSec - day), now))
        assertFalse(RenewalPolicy.isUrgent(sub(), now)) // бессрочная безлимитная
        assertTrue(RenewalPolicy.isUrgent(sub(used = 93, total = 100), now))
        assertFalse(RenewalPolicy.isUrgent(sub(used = 50, total = 100), now))
    }
}

class RenewalUrlHeaderTest {
    @Test
    fun shopPageHasPriorityOverWebPage() {
        val both = mapOf("profile-shop-page-url" to " https://shop.example.com ", "profile-web-page-url" to "https://info.example.com")
        assertEquals("https://shop.example.com", SubscriptionFetcher.renewalUrl(both))
        assertEquals("https://info.example.com", SubscriptionFetcher.renewalUrl(mapOf("profile-web-page-url" to "https://info.example.com")))
        assertEquals("https://info.example.com",
            SubscriptionFetcher.renewalUrl(mapOf("profile-shop-page-url" to " ", "profile-web-page-url" to "https://info.example.com")))
        assertEquals("", SubscriptionFetcher.renewalUrl(emptyMap()))
    }
}

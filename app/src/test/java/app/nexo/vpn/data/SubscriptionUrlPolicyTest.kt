package app.nexo.vpn.data

import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SubscriptionUrlPolicyTest {
    private val original = SubscriptionFetcher.allowCleartext

    @After
    fun restore() {
        SubscriptionFetcher.allowCleartext = original
    }

    @Test
    fun releaseAcceptsOnlyHttps() {
        SubscriptionFetcher.allowCleartext = false
        assertTrue(SubscriptionFetcher.isSupportedUrl("https://sub.example.com/abc"))
        assertFalse(SubscriptionFetcher.isSupportedUrl("http://sub.example.com/abc"))
    }

    @Test
    fun debugAlsoAcceptsHttp() {
        SubscriptionFetcher.allowCleartext = true
        assertTrue(SubscriptionFetcher.isSupportedUrl("http://10.0.2.2:8000/sub"))
    }

    @Test
    fun rejectsOtherSchemesAndCredentials() {
        SubscriptionFetcher.allowCleartext = true
        assertFalse(SubscriptionFetcher.isSupportedUrl("ftp://sub.example.com/abc"))
        assertFalse(SubscriptionFetcher.isSupportedUrl("https://user:pass@sub.example.com/abc"))
        assertFalse(SubscriptionFetcher.isSupportedUrl("не ссылка"))
    }
}

package app.nexo.vpn.data

import java.net.URL
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SubscriptionFetcherPrivacyTest {

    @Test
    fun deviceMetadataIsSentToSubscriptionOrigin() {
        val url = URL("https://subs.example.com/config")
        assertTrue(SubscriptionFetcher.shouldSendDeviceInfo(url, URL("https://subs.example.com/other")))
    }

    @Test
    fun deviceMetadataIsNotForwardedAcrossOrigins() {
        val initial = URL("https://subs.example.com/config")
        assertFalse(SubscriptionFetcher.shouldSendDeviceInfo(initial, URL("https://other.example.com/config")))
        assertFalse(SubscriptionFetcher.shouldSendDeviceInfo(initial, URL("https://subs.example.com:8443/config")))
        assertFalse(SubscriptionFetcher.shouldSendDeviceInfo(initial, URL("http://subs.example.com/config")))
    }
}

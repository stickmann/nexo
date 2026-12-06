package app.nexo.vpn.data

import java.net.URL
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SubscriptionFetcherPrivacyTest {

    @Test
    fun deviceMetadataRequiresExplicitOptIn() {
        val url = URL("https://subs.example.com/config")
        assertFalse(SubscriptionFetcher.shouldSendDeviceInfo(false, url, url))
        assertTrue(SubscriptionFetcher.shouldSendDeviceInfo(true, url, url))
    }

    @Test
    fun deviceMetadataIsNotForwardedAcrossOrigins() {
        val initial = URL("https://subs.example.com/config")
        assertFalse(
            SubscriptionFetcher.shouldSendDeviceInfo(
                true, initial, URL("https://other.example.com/config")
            )
        )
        assertFalse(
            SubscriptionFetcher.shouldSendDeviceInfo(
                true, initial, URL("https://subs.example.com:8443/config")
            )
        )
        assertFalse(
            SubscriptionFetcher.shouldSendDeviceInfo(
                true, initial, URL("http://subs.example.com/config")
            )
        )
    }
}

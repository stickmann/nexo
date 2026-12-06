package app.nexo.vpn.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SubscriptionErrorHintTest {

    @Test
    fun suggestsDeviceInfoForClientErrorsAndEmptySubscription() {
        assertTrue(SubscriptionFetcher.mayNeedDeviceInfo(SubscriptionHttpException(403), sendDeviceInfo = false))
        assertTrue(SubscriptionFetcher.mayNeedDeviceInfo(SubscriptionHttpException(404), sendDeviceInfo = false))
        assertTrue(SubscriptionFetcher.mayNeedDeviceInfo(EmptySubscriptionException(), sendDeviceInfo = false))
    }

    @Test
    fun noSuggestionWhenAlreadyEnabled() {
        assertFalse(SubscriptionFetcher.mayNeedDeviceInfo(SubscriptionHttpException(403), sendDeviceInfo = true))
        assertFalse(SubscriptionFetcher.mayNeedDeviceInfo(EmptySubscriptionException(), sendDeviceInfo = true))
    }

    @Test
    fun noSuggestionForServerAndNetworkErrors() {
        assertFalse(SubscriptionFetcher.mayNeedDeviceInfo(SubscriptionHttpException(502), sendDeviceInfo = false))
        assertFalse(SubscriptionFetcher.mayNeedDeviceInfo(java.net.SocketTimeoutException(), sendDeviceInfo = false))
        assertFalse(SubscriptionFetcher.mayNeedDeviceInfo(IllegalStateException("x"), sendDeviceInfo = false))
    }
}

package app.nexo.vpn.data

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MetaParamsTest {

    @Test
    fun parsesStandardFields() {
        val meta = MetaParams.parse(
            mapOf(
                "profile-title" to "Мой VPN",
                "profile-update-interval" to "6",
                "support-url" to "https://t.me/support",
                "announce" to "Акция",
                "subscription-userinfo" to "upload=100; download=200; total=1000; expire=1767225600",
            )
        )
        assertEquals("Мой VPN", meta.title)
        assertEquals(6, meta.updateIntervalHours)
        assertEquals("https://t.me/support", meta.supportUrl)
        assertEquals("Акция", meta.announce)
        assertEquals(100L, meta.upload)
        assertEquals(200L, meta.download)
        assertEquals(1000L, meta.total)
        assertEquals(1767225600L, meta.expire)
    }

    @Test
    fun sortTypeAcceptsBothSpellings() {
        assertEquals(
            ServerSort.PING,
            MetaParams.parse(mapOf("subscription-sort-type" to "ping")).sortType,
        )
        assertEquals(
            ServerSort.ALPHABET,
            MetaParams.parse(mapOf("subscriptions-sort-type" to "alphabet")).sortType,
        )
    }

    @Test
    fun invalidValuesFallBackToDefaults() {
        val meta = MetaParams.parse(
            mapOf(
                "profile-update-interval" to "not-a-number",
                "subscription-sort-type" to "bogus",
            )
        )
        assertEquals(0, meta.updateIntervalHours)
        assertEquals(ServerSort.WITHOUT, meta.sortType)
    }

    @Test
    fun parsesTimeoutsAndEnums() {
        val meta = MetaParams.parse(
            mapOf(
                "subscription-request-timeout" to "10",
                "proxy-ping-timeout" to "12",
                "preferred-ip-type" to "ipv6",
                "mux-quic" to "reject",
                "ping-type" to "tcp",
                "proxy-ping-mode" to "keepalive",
                "subscription-autoconnect" to "1",
                "subscription-autoconnect-type" to "lowestdelay",
                "routing-enable" to "0",
            )
        )
        assertEquals(10, meta.requestTimeoutSec)
        assertEquals(12, meta.proxyPingTimeoutSec)
        assertEquals(PreferredIpType.IPV6, meta.preferredIpType)
        assertEquals(MuxQuic.REJECT, meta.muxQuic)
        assertEquals(PingType.TCP, meta.pingType)
        assertEquals(ProxyPingMode.KEEPALIVE, meta.proxyPingMode)
        assertEquals(true, meta.autoConnect)
        assertEquals(AutoConnectType.LOWEST_DELAY, meta.autoConnectType)
        assertEquals(false, meta.routingEnabled)
    }

    @Test
    fun timeoutOutsideRangeIsUnset() {
        assertEquals(0, MetaParams.parse(mapOf("subscription-request-timeout" to "3")).requestTimeoutSec)
        assertEquals(0, MetaParams.parse(mapOf("proxy-ping-timeout" to "99")).proxyPingTimeoutSec)
    }

    @Test
    fun routingEnabledDefaultsToTrue() {
        assertEquals(true, MetaParams.parse(emptyMap()).routingEnabled)
    }
}

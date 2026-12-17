package app.nexo.vpn.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
    fun routingEnabledUnsetWhenAbsent() {
        // Пропуск routing-enable не меняет сохранённое значение (как в Happ): null = «не прислано»
        assertNull(MetaParams.parse(emptyMap()).routingEnabled)
    }

    @Test
    fun updateIntervalBounds() {
        assertEquals(730, MetaParams.parse(mapOf("profile-update-interval" to "730")).updateIntervalHours)
        assertEquals(0, MetaParams.parse(mapOf("profile-update-interval" to "731")).updateIntervalHours)
        assertEquals(0, MetaParams.parse(mapOf("profile-update-interval" to "0")).updateIntervalHours)
    }

    @Test
    fun subscriptionPinParses() {
        assertEquals(true, MetaParams.parse(mapOf("subscription-pin" to "true")).pinned)
        assertEquals(false, MetaParams.parse(mapOf("subscription-pin" to "0")).pinned)
        assertEquals(false, MetaParams.parse(emptyMap()).pinned)
    }

    @Test
    fun fallbackUrlParsesAndTrims() {
        val meta = MetaParams.parse(mapOf("fallback-url" to " https://backup.example.com/sub "))
        assertEquals("https://backup.example.com/sub", meta.fallbackUrl)
        assertEquals("", MetaParams.parse(emptyMap()).fallbackUrl)
    }

    @Test
    fun subInfoAndExpireParse() {
        val meta = MetaParams.parse(
            mapOf(
                "sub-info-text" to "Акция недели",
                "sub-info-color" to "green",
                "sub-info-button-text" to "Подробнее",
                "sub-info-button-link" to "https://example.com/info",
                "sub-expire" to "1",
                "sub-expire-button-link" to "https://example.com/renew",
            )
        )
        assertEquals("Акция недели", meta.subInfoText)
        assertEquals("green", meta.subInfoColor)
        assertEquals("Подробнее", meta.subInfoButtonText)
        assertEquals("https://example.com/info", meta.subInfoButtonLink)
        assertEquals(true, meta.subExpire)
        assertEquals("https://example.com/renew", meta.subExpireButtonLink)
    }

    @Test
    fun subInfoTextZeroDisables() {
        assertEquals("", MetaParams.parse(mapOf("sub-info-text" to "0")).subInfoText)
    }

    @Test
    fun newUrlAndNewDomainParse() {
        val meta = MetaParams.parse(
            mapOf("new-url" to " https://new.example.com/sub ", "new-domain" to "new.example.com")
        )
        assertEquals("https://new.example.com/sub", meta.newUrl)
        assertEquals("new.example.com", meta.newDomain)
    }

    @Test
    fun excludeRoutesParse() {
        assertEquals(
            listOf("192.168.1.0/24", "10.0.0.0/8"),
            MetaParams.parse(mapOf("exclude-routes" to "192.168.1.0/24, 10.0.0.0/8")).excludeRoutes,
        )
        assertEquals(
            listOf("203.0.113.0/24"),
            MetaParams.parse(mapOf("exclude-routes-set" to "203.0.113.0/24")).excludeRoutes,
        )
        assertEquals(
            listOf("1.2.3.4"),
            MetaParams.parse(mapOf("exclude-routes" to "example.com, 1.2.3.4, 999.1.1.1/8")).excludeRoutes,
        )
        assertEquals(emptyList<String>(), MetaParams.parse(emptyMap()).excludeRoutes)
    }

    @Test
    fun perAppProxyParse() {
        val meta = MetaParams.parse(
            mapOf(
                "per-app-proxy-mode" to "on",
                "per-app-proxy-list-set" to "com.google.chrome, com.meta.instagram",
            )
        )
        assertEquals(PerAppMode.PROXY_ONLY, meta.perAppMode)
        assertEquals(listOf("com.google.chrome", "com.meta.instagram"), meta.perAppPackages)
        assertEquals(
            listOf("org.telegram.messenger"),
            MetaParams.parse(mapOf("per-app-proxy-list-add" to "org.telegram.messenger, not a package")).perAppPackagesAdd,
        )
        assertNull(MetaParams.parse(mapOf("per-app-proxy-list-add" to "org.telegram.messenger")).perAppPackages)
        assertNull(MetaParams.parse(emptyMap()).perAppMode)
        assertNull(MetaParams.parse(emptyMap()).perAppPackages)
    }

    @Test
    fun xrayTunMtuParse() {
        assertEquals(1400, MetaParams.parse(mapOf("xray-tun-mtu" to "1400")).xrayTunMtu)
        assertNull(MetaParams.parse(mapOf("xray-tun-mtu" to "50")).xrayTunMtu)
        assertNull(MetaParams.parse(mapOf("xray-tun-mtu" to "576")).xrayTunMtu)
        assertNull(MetaParams.parse(mapOf("xray-tun-mtu" to "99999")).xrayTunMtu)
        assertNull(MetaParams.parse(emptyMap()).xrayTunMtu)
    }
}

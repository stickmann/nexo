package app.nexo.vpn.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Base64

@RunWith(RobolectricTestRunner::class)
class RoutingProfileTest {
    private fun link(json: String, safe: Boolean = false) = "happ://routing/add/" +
        (if (safe) Base64.getUrlEncoder() else Base64.getEncoder()).encodeToString(json.toByteArray())

    @Test
    fun parsesHappExport() {
        val p = RoutingProfileParser.parse(ProviderProfiles.HAPP_EXPORT)!!
        assertEquals("Lab-Routing-Test", p.name)
        assertEquals(listOf("block", "direct", "proxy"), p.routeOrder)
        assertEquals("IPIfNonMatch", p.domainStrategy)
        assertTrue(p.globalProxy)
        assertEquals(RoutingProfile.DEFAULT_DIRECT_IP, p.directIp)
        assertEquals(RoutingProfile.DEFAULT_DIRECT_IP, p.proxyIp)
        assertEquals(mapOf("cloudflare-dns.com" to "1.1.1.1", "dns.google" to "8.8.8.8"), p.dnsHosts)
        assertEquals(DnsEndpoint("DoH", "8.8.8.8", "8.8.8.8"), p.remoteDns)
    }

    @Test
    fun minimalProfileGetsHappDefaults() {
        // Этап 17: у {"name":"Lab17-Min"} Happ показал Remote 1.1.1.1, Domestic 8.8.8.8 и шесть записей Direct
        val p = RoutingProfileParser.parse(ProviderProfiles.MINIMAL)!!
        assertEquals("Lab17-Min", p.name)
        assertEquals("1.1.1.1", p.remoteDns.ip)
        assertEquals("8.8.8.8", p.domesticDns.ip)
        assertEquals(6, p.directIp.size)
        assertTrue(p.proxySites.isEmpty())
    }

    @Test
    fun withoutNameIsNotAProfile() {
        // Этап 17: для {} профиль в Happ не появился
        assertNull(RoutingProfileParser.parse(link("{}")))
        assertNull(RoutingProfileParser.parse(link("""{"name":"  "}""")))
        assertNull(RoutingProfileParser.parse("happ://routing/add/!!!"))
        assertNull(RoutingProfileParser.parse("https://example.com"))
        assertNull(RoutingProfileParser.parse("happ://routing/off"))
    }

    @Test
    fun acceptsOnaddUrlSafeAndRawJson() {
        val json = """{"name":"Мой профиль","routeorder":"direct-proxy-block"}"""
        assertEquals("Мой профиль", RoutingProfileParser.parse(link(json, safe = true))!!.name)
        assertEquals("Мой профиль", RoutingProfileParser.parse(link(json).replace("/add/", "/onadd/"))!!.name)
        assertEquals(listOf("direct", "proxy", "block"), RoutingProfileParser.parse(json)!!.routeOrder)
    }

    @Test
    fun invalidEntriesAreDropped() {
        val p = RoutingProfileParser.parse(
            """{"name":"x","routeorder":"block-block-proxy","domainstrategy":"bogus","globalproxy":"false",""" +
                """"directip":["10.0.0.0/8","geoip:ru","not-ip","300.1.1.1","geoip:"],""" +
                """"directsites":["example.com","domain:ya.ru","geosite:category-ru","regexp:.*","ext:a.dat:b","bad host"],""" +
                """"remotednsip":"oops","dnshosts":{"dns.google":"8.8.8.8","bad host":"1.1.1.1","x.com":"nope"}}"""
        )!!
        assertEquals(listOf("10.0.0.0/8", "geoip:ru"), p.directIp)
        assertEquals(listOf("example.com", "domain:ya.ru", "geosite:category-ru"), p.directSites)
        assertEquals(listOf("block", "direct", "proxy"), p.routeOrder)
        assertEquals("IPIfNonMatch", p.domainStrategy)
        assertFalse(p.globalProxy)
        assertEquals("1.1.1.1", p.remoteDns.ip)
        assertEquals(mapOf("dns.google" to "8.8.8.8"), p.dnsHosts)
    }

    @Test
    fun emptyListOverridesDefault() {
        // Присланный пустой массив — это «пусто», а не «по умолчанию»
        assertTrue(RoutingProfileParser.parse("""{"name":"x","directip":[]}""")!!.directIp.isEmpty())
    }

    @Test
    fun metaParsesRoutingKey() {
        val meta = MetaParams.parse(mapOf("routing" to ProviderProfiles.MINIMAL, "routing-enable" to "true"))
        assertNotNull(meta.routingProfile)
        assertEquals(true, meta.routingEnabled)
        assertNull(MetaParams.parse(mapOf("routing" to "garbage")).routingProfile)
    }

    @Test
    fun bodyLineWithLinkIsMerged() {
        val merged = SubscriptionFetcher.mergeMeta(emptyMap(), "#routing: ${ProviderProfiles.MINIMAL}\nvless://x@y:1#a\n")
        assertEquals("Lab17-Min", MetaParams.parse(merged).routingProfile!!.name)
    }

    private val rp = RoutingProfile(name = "P")
    private fun sub(enabled: Boolean = true, profile: RoutingProfile? = rp) =
        Subscription(name = "s", url = "https://x", routingEnabled = enabled, routingProfile = profile)

    @Test
    fun providerRoutingResolution() {
        val s = AppSettings()
        assertEquals(true to rp, ProviderRouting.resolve(s, sub()))
        assertEquals(false to null, ProviderRouting.resolve(s, sub(enabled = false)))
        assertEquals(true to null, ProviderRouting.resolve(s, sub(profile = null)))
        assertEquals(true to null, ProviderRouting.resolve(s, null))
        // «Игнорировать маршрутизацию провайдера»: ни профиль, ни routing-enable=false не действуют
        assertEquals(true to null, ProviderRouting.resolve(s.copy(ignoreProviderRouting = true), sub(enabled = false)))
        assertEquals(true to null, ProviderRouting.resolve(s.copy(ignoreProviderRouting = true), sub()))
    }
}

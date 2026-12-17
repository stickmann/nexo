package app.nexo.vpn.core

import app.nexo.vpn.data.AppSettings
import app.nexo.vpn.data.LinkParser
import app.nexo.vpn.data.MuxQuic
import app.nexo.vpn.data.Protocol
import app.nexo.vpn.data.DnsEndpoint
import app.nexo.vpn.data.RoutingMode
import app.nexo.vpn.data.RoutingProfile
import app.nexo.vpn.data.ServerProfile
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class XrayConfigBuilderTest {

    private val uuid = "b831381d-6324-4d53-ad4f-8cda48b30811"
    private val settings = AppSettings()

    private fun profile(link: String) = LinkParser.parse(link)!!
    private fun config(p: ServerProfile, s: AppSettings = settings, geo: Boolean = true) =
        JSONObject(XrayConfigBuilder.build(p, s, geo))
    private fun proxy(c: JSONObject) = c.getJSONArray("outbounds").getJSONObject(0)
    private fun stream(c: JSONObject) = proxy(c).getJSONObject("streamSettings")
    private fun JSONArray.strings() = (0 until length()).map { get(it).toString() }
    private fun rules(c: JSONObject) = c.getJSONObject("routing").getJSONArray("rules")
        .let { a -> (0 until a.length()).map { a.getJSONObject(it) } }

    private val reality = "vless://$uuid@r.example.com:443?type=tcp&security=reality&pbk=PK&sid=ab&sni=www.microsoft.com&flow=xtls-rprx-vision#R"

    @Test
    fun baseStructure() {
        val c = config(profile(reality))
        val tun = c.getJSONArray("inbounds").getJSONObject(0)
        assertEquals("tun", tun.getString("protocol"))
        assertEquals(1500, tun.getJSONObject("settings").getInt("MTU"))
        val tags = c.getJSONArray("outbounds").let { a -> (0 until a.length()).map { a.getJSONObject(it).getString("tag") } }
        assertEquals(listOf("proxy", "direct", "block", "dns-out"), tags)
        val dnsRule = rules(c).first()
        assertEquals("dns-out", dnsRule.getString("outboundTag"))
        assertEquals("53", dnsRule.getString("port"))
    }

    @Test
    fun directOutboundAllowsLocalNetworks() {
        val direct = config(profile(reality)).getJSONArray("outbounds").getJSONObject(1)
        val rule = direct.getJSONObject("settings").getJSONArray("finalRules").getJSONObject(0)
        assertEquals("allow", rule.getString("action"))
        assertTrue("192.168.0.0/16" in rule.getJSONArray("ip").strings())
    }

    @Test
    fun excludeRoutesAddedToDirectRule() {
        val c = JSONObject(
            XrayConfigBuilder.build(
                p = profile(reality),
                s = settings.copy(routing = RoutingMode.BYPASS_LAN),
                geoAvailable = true,
                excludeRoutes = listOf("203.0.113.0/24", "2001:db8::/32", "example.com", "300.1.1.1"),
            )
        )
        val direct = rules(c)
            .filter { it.optString("outboundTag") == "direct" && it.has("ip") }
            .flatMap { it.getJSONArray("ip").strings() }
        assertTrue("203.0.113.0/24" in direct)
        assertTrue("2001:db8::/32" in direct)
        assertTrue("10.0.0.0/8" in direct)
        // Не IP/подсеть — в конфиг не попадает, иначе ядро не запустится.
        assertFalse("example.com" in direct)
        assertFalse("300.1.1.1" in direct)
    }

    @Test
    fun excludeRoutesAppliedInGlobalMode() {
        val c = JSONObject(
            XrayConfigBuilder.build(
                p = profile(reality),
                s = settings.copy(routing = RoutingMode.GLOBAL),
                geoAvailable = true,
                excludeRoutes = listOf("203.0.113.0/24"),
            )
        )
        val direct = rules(c)
            .filter { it.optString("outboundTag") == "direct" && it.has("ip") }
            .flatMap { it.getJSONArray("ip").strings() }
        assertEquals(listOf("203.0.113.0/24"), direct)
    }

    @Test
    fun ipOrCidrValidation() {
        listOf("1.2.3.4", "10.0.0.0/8", "::1", "2001:db8::/32", "fe80::1/128").forEach {
            assertTrue(it, XrayConfigBuilder.isIpOrCidr(it))
        }
        listOf("", "example.com", "1.2.3", "256.0.0.1", "10.0.0.0/33", "2001:db8::/129", "1::2::3", "geoip:ru").forEach {
            assertFalse(it, XrayConfigBuilder.isIpOrCidr(it))
        }
    }

    @Test
    fun socksOutbound() {
        val p = LinkParser.parse("socks://user1:pass2@proxy.example.com:1080#SOCKS")!!
        val o = proxy(config(p))
        assertEquals("socks", o.getString("protocol"))
        val srv = o.getJSONObject("settings").getJSONArray("servers").getJSONObject(0)
        assertEquals("proxy.example.com", srv.getString("address"))
        assertEquals(1080, srv.getInt("port"))
        val user = srv.getJSONArray("users").getJSONObject(0)
        assertEquals("user1", user.getString("user"))
        assertEquals("pass2", user.getString("pass"))
        assertFalse(o.has("mux"))
    }

    @Test
    fun socksWithoutAuthHasNoUsers() {
        val o = proxy(config(LinkParser.parse("socks://proxy.example.com:1080#S")!!))
        assertFalse(o.getJSONObject("settings").getJSONArray("servers").getJSONObject(0).has("users"))
    }

    @Test
    fun tunMtuApplied() {
        val c = JSONObject(XrayConfigBuilder.build(profile(reality), settings, true, tunMtu = 1400))
        assertEquals(1400, c.getJSONArray("inbounds").getJSONObject(0).getJSONObject("settings").getInt("MTU"))
    }

    @Test
    fun wireGuardOutbound() {
        val p = LinkParser.parse(
            "wireguard://privkey123@10.0.0.1:51820?publickey=pubkey456&address=172.16.0.2/32,2606:4700::2/128" +
                "&reserved=1,2,3&mtu=1280&presharedkey=psk789#WG"
        )!!
        val o = proxy(config(p))
        assertEquals("wireguard", o.getString("protocol"))
        val s = o.getJSONObject("settings")
        assertEquals("privkey123", s.getString("secretKey"))
        assertEquals(listOf("172.16.0.2/32", "2606:4700::2/128"), s.getJSONArray("address").strings())
        assertEquals(listOf("1", "2", "3"), s.getJSONArray("reserved").strings())
        assertEquals(1280, s.getInt("mtu"))
        val peer = s.getJSONArray("peers").getJSONObject(0)
        assertEquals("10.0.0.1:51820", peer.getString("endpoint"))
        assertEquals("pubkey456", peer.getString("publicKey"))
        assertEquals("psk789", peer.getString("preSharedKey"))
        assertFalse(o.has("streamSettings"))
        assertFalse(o.has("mux"))
    }

    @Test
    fun wireGuardDefaultsAndIpv6Endpoint() {
        val p = LinkParser.parse("wireguard://k@[2001:db8::1]:51820?publickey=pk#WG")!!
        val s = proxy(config(p)).getJSONObject("settings")
        assertEquals(1, s.getJSONArray("address").length())
        assertFalse(s.has("reserved"))
        assertEquals("[2001:db8::1]:51820", s.getJSONArray("peers").getJSONObject(0).getString("endpoint"))
    }

    @Test
    fun hysteria2Outbound() {
        val p = LinkParser.parse(
            "hysteria2://pass123@h.example.com:443?sni=www.example.com&obfs=salamander&obfs-password=ob&insecure=1#HY2"
        )!!
        val o = proxy(config(p))
        // Формат Xray: протокол hysteria version 2, авторизация и TLS в streamSettings
        assertEquals("hysteria", o.getString("protocol"))
        val s = o.getJSONObject("settings")
        assertEquals(2, s.getInt("version"))
        assertEquals("h.example.com", s.getString("address"))
        assertEquals(443, s.getInt("port"))
        val ss = o.getJSONObject("streamSettings")
        assertEquals("hysteria", ss.getString("network"))
        assertEquals("pass123", ss.getJSONObject("hysteriaSettings").getString("auth"))
        assertEquals(2, ss.getJSONObject("hysteriaSettings").getInt("version"))
        assertEquals("tls", ss.getString("security"))
        val tls = ss.getJSONObject("tlsSettings")
        assertEquals("www.example.com", tls.getString("serverName"))
        assertEquals(listOf("h3"), tls.getJSONArray("alpn").strings())
        // allowInsecure удалён в Xray 26 — с ним ядро не запустится
        assertFalse(tls.has("allowInsecure"))
        val mask = ss.getJSONObject("finalmask").getJSONArray("udp").getJSONObject(0)
        assertEquals("salamander", mask.getString("type"))
        assertEquals("ob", mask.getJSONObject("settings").getString("password"))
        assertFalse(o.has("mux"))
    }

    @Test
    fun hysteria2PinnedCert() {
        val pin = "AB:".repeat(31) + "AB"
        val p = LinkParser.parse("hy2://pw@h.example.com:443?pinSHA256=$pin#HY2")!!
        val tls = proxy(config(p)).getJSONObject("streamSettings").getJSONObject("tlsSettings")
        assertEquals(pin, tls.getString("pinnedPeerCertSha256"))
        assertEquals("h.example.com", tls.getString("serverName"))
    }

    @Test
    fun customConfigInboundsReplacedWithTun() {
        val json = """{"inbounds":[{"tag":"lan","listen":"0.0.0.0","port":1080,"protocol":"socks"}],""" +
            """"api":{"tag":"api","listen":"0.0.0.0:8080"},"metrics":{"listen":"0.0.0.0:9090"},""" +
            """"outbounds":[{"protocol":"freedom","tag":"direct"}],""" +
            """"routing":{"rules":[{"inboundTag":["lan"],"outboundTag":"direct"},{"ip":["1.1.1.1"],"outboundTag":"direct"}]}}"""
        val p = LinkParser.parseCustomConfigs(json).single()
        val c = JSONObject(XrayConfigBuilder.build(p, settings, true, tunMtu = 1400))
        val inbounds = c.getJSONArray("inbounds")
        assertEquals(1, inbounds.length())
        assertEquals("tun", inbounds.getJSONObject(0).getString("protocol"))
        assertEquals(1400, inbounds.getJSONObject(0).getJSONObject("settings").getInt("MTU"))
        assertFalse(c.has("api"))
        assertFalse(c.has("metrics"))
        assertEquals(1, rules(c).size)
        assertEquals("direct", c.getJSONArray("outbounds").getJSONObject(0).getString("tag"))
    }

    @Test
    fun customConfigPingHasNoInbounds() {
        val json = """{"inbounds":[{"protocol":"socks","listen":"0.0.0.0","port":1080}],"outbounds":[{"protocol":"freedom"}]}"""
        val p = LinkParser.parseCustomConfigs(json).single()
        val c = JSONObject(XrayConfigBuilder.buildForPing(p, settings))
        assertFalse(c.has("inbounds"))
        assertEquals(1, c.getJSONArray("outbounds").length())
    }

    @Test
    fun vlessReality() {
        val c = config(profile(reality))
        val user = proxy(c).getJSONObject("settings").getJSONArray("vnext").getJSONObject(0)
            .getJSONArray("users").getJSONObject(0)
        assertEquals(uuid, user.getString("id"))
        assertEquals("xtls-rprx-vision", user.getString("flow"))
        assertEquals("none", user.getString("encryption"))
        val st = stream(c)
        assertEquals("tcp", st.getString("network"))
        assertEquals("reality", st.getString("security"))
        val r = st.getJSONObject("realitySettings")
        assertEquals("PK", r.getString("publicKey"))
        assertEquals("ab", r.getString("shortId"))
        assertEquals("www.microsoft.com", r.getString("serverName"))
        assertEquals("chrome", r.getString("fingerprint")) // по умолчанию
    }

    @Test
    fun webSocketTls() {
        val c = config(profile("vless://$uuid@cdn.example.com:443?type=ws&security=tls&host=h.example.com&path=%2Fws&alpn=h2%2Chttp%2F1.1&fp=chrome#w"))
        val st = stream(c)
        assertEquals("/ws", st.getJSONObject("wsSettings").getString("path"))
        assertEquals("h.example.com", st.getJSONObject("wsSettings").getString("host"))
        val tls = st.getJSONObject("tlsSettings")
        assertEquals("h.example.com", tls.getString("serverName")) // sni пуст -> host
        assertEquals(listOf("h2", "http/1.1"), tls.getJSONArray("alpn").strings())
        assertEquals("chrome", tls.getString("fingerprint"))
        assertFalse(tls.has("allowInsecure")) // удалён в Xray 26
    }

    @Test
    fun tlsServerNameFallsBackToAddress() {
        val c = config(profile("trojan://pw@t.example.com:443#t"))
        assertEquals("t.example.com", stream(c).getJSONObject("tlsSettings").getString("serverName"))
        val srv = proxy(c).getJSONObject("settings").getJSONArray("servers").getJSONObject(0)
        assertEquals("pw", srv.getString("password"))
        assertEquals("trojan", proxy(c).getString("protocol"))
    }

    @Test
    fun grpcXhttpHttpUpgradeKcp() {
        assertEquals("svc", stream(config(profile("vless://$uuid@g:443?type=grpc&serviceName=svc#g")))
            .getJSONObject("grpcSettings").getString("serviceName"))
        val x = stream(config(profile("vless://$uuid@x:443?type=splithttp&path=%2Fx#x")))
        assertEquals("xhttp", x.getString("network"))
        assertEquals("auto", x.getJSONObject("xhttpSettings").getString("mode"))
        assertEquals("/u", stream(config(profile("vless://$uuid@u:80?type=httpupgrade&path=%2Fu#u")))
            .getJSONObject("httpupgradeSettings").getString("path"))
        val k = stream(config(profile("vless://$uuid@k:80?type=kcp&headerType=wechat-video&seed=s1#k")))
            .getJSONObject("kcpSettings")
        assertEquals("wechat-video", k.getJSONObject("header").getString("type"))
        assertEquals("s1", k.getString("seed"))
    }

    @Test
    fun pinnedCertificateReplacesAllowInsecure() {
        val c = config(profile("trojan://pw@t.example.com:443?allowInsecure=1&pcs=ab12&vcn=real.example.com#t"))
        val tls = stream(c).getJSONObject("tlsSettings")
        assertFalse(tls.has("allowInsecure"))
        assertEquals("ab12", tls.getString("pinnedPeerCertSha256"))
        assertEquals("real.example.com", tls.getString("verifyPeerCertByName"))
    }

    @Test
    fun logLevelFromSettings() {
        assertEquals("debug", config(profile(reality), settings.copy(logLevel = "debug"))
            .getJSONObject("log").getString("loglevel"))
    }

    @Test
    fun tcpHttpHeader() {
        val c = config(profile("vless://$uuid@h:80?type=tcp&headerType=http&host=a.com%2Cb.com&path=%2Fp#h"))
        val req = stream(c).getJSONObject("tcpSettings").getJSONObject("header").getJSONObject("request")
        assertEquals(listOf("/p"), req.getJSONArray("path").strings())
        assertEquals(listOf("a.com", "b.com"), req.getJSONObject("headers").getJSONArray("Host").strings())
    }

    @Test
    fun vmessAndShadowsocks() {
        val vm = ServerProfile(remark = "v", protocol = Protocol.VMESS, address = "v", port = 1, secret = uuid, alterId = 0, security = "")
        val user = proxy(config(vm)).getJSONObject("settings").getJSONArray("vnext").getJSONObject(0)
            .getJSONArray("users").getJSONObject(0)
        assertEquals("auto", user.getString("security"))
        val ss = ServerProfile(remark = "s", protocol = Protocol.SHADOWSOCKS, address = "s", port = 2, secret = "pw", security = "aes-128-gcm")
        val srv = proxy(config(ss)).getJSONObject("settings").getJSONArray("servers").getJSONObject(0)
        assertEquals("aes-128-gcm", srv.getString("method"))
        assertEquals("pw", srv.getString("password"))
        assertEquals(2, srv.getInt("port"))
    }

    @Test
    fun routingModes() {
        val p = profile(reality)
        fun ipRules(c: JSONObject) = rules(c).filter { it.has("ip") }.flatMap { it.getJSONArray("ip").strings() }

        val global = config(p, settings.copy(routing = RoutingMode.GLOBAL))
        // Global routing has no regional bypass rules, but IPv6 is still explicitly
        // blackholed when disabled so it cannot escape the VPN tunnel.
        assertEquals(listOf("::/0"), ipRules(global))

        val lan = config(p, settings.copy(routing = RoutingMode.BYPASS_LAN))
        assertTrue("10.0.0.0/8" in ipRules(lan))
        assertFalse("geoip:ru" in ipRules(lan))

        val ru = config(p, settings.copy(routing = RoutingMode.BYPASS_RU), geo = true)
        assertTrue("geoip:ru" in ipRules(ru))
        fun domainRule(c: JSONObject, d: String) = rules(c).first { it.has("domain") && d in it.getJSONArray("domain").strings() }
        assertEquals("direct", domainRule(ru, "geosite:category-ru").getString("outboundTag"))
        assertEquals("direct", domainRule(ru, "domain:ru").getString("outboundTag"))
        // заблокированные в РФ ресурсы идут через VPN, и это правило стоит раньше прямого
        val blocked = domainRule(ru, "geosite:category-media-ru-blocked")
        assertEquals("proxy", blocked.getString("outboundTag"))
        assertTrue(rules(ru).indexOf(blocked) < rules(ru).indexOf(domainRule(ru, "geosite:category-ru")))
        assertEquals("IPIfNonMatch", ru.getJSONObject("routing").getString("domainStrategy"))
        val firstDns = ru.getJSONObject("dns").getJSONArray("servers").getJSONObject(0)
        assertEquals("77.88.8.8", firstDns.getString("address"))

        // без geo-файлов режим «Обход РФ» откатывается к обходу LAN, иначе ядро не запустится
        val ruNoGeo = config(p, settings.copy(routing = RoutingMode.BYPASS_RU), geo = false)
        assertFalse("geoip:ru" in ipRules(ruNoGeo))
        assertTrue("10.0.0.0/8" in ipRules(ruNoGeo))
    }

    @Test
    fun ipv6IsBlockedWhenDisabledAndAllowedWhenEnabled() {
        val p = profile(reality)
        val disabled = config(p, settings.copy(ipv6 = false, routing = RoutingMode.GLOBAL))
        val disabledRules = rules(disabled)
        val ipv6Block = disabledRules.firstOrNull {
            it.has("ip") && "::/0" in it.getJSONArray("ip").strings()
        }
        assertEquals("block", ipv6Block?.getString("outboundTag"))
        assertEquals("UseIPv4", disabled.getJSONObject("dns").getString("queryStrategy"))

        val enabled = config(p, settings.copy(ipv6 = true, routing = RoutingMode.GLOBAL))
        assertTrue(rules(enabled).none {
            it.has("ip") && "::/0" in it.getJSONArray("ip").strings() && it.optString("outboundTag") == "block"
        })
        assertEquals("UseIP", enabled.getJSONObject("dns").getString("queryStrategy"))
    }

    @Test
    fun dnsList() {
        val c = config(profile(reality), settings.copy(dns = "1.1.1.1, 8.8.8.8;9.9.9.9", routing = RoutingMode.GLOBAL))
        assertEquals(listOf("1.1.1.1", "8.8.8.8", "9.9.9.9"), c.getJSONObject("dns").getJSONArray("servers").strings())
        val empty = config(profile(reality), settings.copy(dns = " ", routing = RoutingMode.GLOBAL))
        assertEquals(listOf("1.1.1.1"), empty.getJSONObject("dns").getJSONArray("servers").strings())
    }

    @Test
    fun muxOnlyWithoutFlow() {
        val withFlow = config(profile(reality), settings.copy(mux = true))
        assertFalse(proxy(withFlow).has("mux"))
        val plain = config(profile("vless://$uuid@p:443?type=ws#p"), settings.copy(mux = true))
        assertTrue(proxy(plain).getJSONObject("mux").getBoolean("enabled"))
    }

    @Test
    fun muxQuicMapsToXudpProxyUdp443() {
        val p = profile("vless://$uuid@m.example.com:443?type=ws#m")
        val allow = JSONObject(XrayConfigBuilder.build(p, settings.copy(mux = true), true, MuxQuic.ALLOW))
        assertEquals("allow", proxy(allow).getJSONObject("mux").getString("xudpProxyUDP443"))
        val skip = JSONObject(XrayConfigBuilder.build(p, settings.copy(mux = true), true, MuxQuic.SKIP))
        assertEquals("skip", proxy(skip).getJSONObject("mux").getString("xudpProxyUDP443"))
    }

    @Test
    fun pingConfigHasOnlyOutbound() {
        val c = JSONObject(XrayConfigBuilder.buildForPing(profile(reality), settings.copy(mux = true)))
        assertFalse(c.has("inbounds"))
        assertEquals(1, c.getJSONArray("outbounds").length())
        assertFalse(proxy(c).has("mux"))
    }

    private fun withProfile(rp: RoutingProfile, s: AppSettings = settings, geo: Boolean = true) =
        JSONObject(XrayConfigBuilder.build(profile(reality), s, geo, routingProfile = rp))

    @Test
    fun providerProfileReplacesUserMode() {
        val rp = RoutingProfile(
            name = "P", routeOrder = listOf("proxy", "direct", "block"), domainStrategy = "IPOnDemand",
            directIp = listOf("10.0.0.0/8", "geoip:ru"), directSites = listOf("domain:ya.ru", "geosite:category-ru"),
            proxySites = listOf("full:www.example.com"), blockIp = listOf("203.0.113.9"),
        )
        val c = withProfile(rp, settings.copy(routing = RoutingMode.BYPASS_RU))
        val r = rules(c).filter { it.optString("outboundTag") != "dns-out" && !(it.has("ip") && it.getJSONArray("ip").strings() == listOf("::/0")) }
        assertEquals(listOf("proxy", "direct", "direct", "block"), r.map { it.getString("outboundTag") })
        assertEquals(listOf("full:www.example.com"), r[0].getJSONArray("domain").strings())
        assertEquals(listOf("domain:ya.ru", "geosite:category-ru"), r[1].getJSONArray("domain").strings())
        assertEquals(listOf("10.0.0.0/8", "geoip:ru"), r[2].getJSONArray("ip").strings())
        assertEquals("IPOnDemand", c.getJSONObject("routing").getString("domainStrategy"))
        // правил режима «Обход РФ» нет: действует профиль
        assertFalse(rules(c).any { it.has("domain") && "domain:ru" in it.getJSONArray("domain").strings() })
    }

    @Test
    fun providerProfileDns() {
        val rp = RoutingProfile(name = "P", directSites = listOf("domain:ya.ru"))
        val dns = withProfile(rp).getJSONObject("dns")
        val servers = dns.getJSONArray("servers")
        val domestic = servers.getJSONObject(0)
        assertEquals("https+local://dns.google/dns-query", domestic.getString("address"))
        assertEquals(listOf("domain:ya.ru"), domestic.getJSONArray("domains").strings())
        assertEquals("https://cloudflare-dns.com/dns-query", servers.getString(1))
        assertEquals("1.1.1.1", dns.getJSONObject("hosts").getString("cloudflare-dns.com"))
        // без directSites — только внешний DNS; не-URL при DoH — по IP
        val plain = withProfile(RoutingProfile(name = "P", remoteDns = DnsEndpoint("DoH", "8.8.8.8", "8.8.8.8")))
            .getJSONObject("dns").getJSONArray("servers")
        assertEquals(listOf("8.8.8.8"), plain.strings())
    }

    @Test
    fun providerProfileGlobalProxyOffSendsRestDirect() {
        val last = rules(withProfile(RoutingProfile(name = "P", globalProxy = false))).last()
        assertEquals("tcp,udp", last.getString("network"))
        assertEquals("direct", last.getString("outboundTag"))
        assertFalse(rules(withProfile(RoutingProfile(name = "P"))).any { it.has("network") && !it.has("port") })
    }

    @Test
    fun providerProfileDropsGeoEntriesWithoutGeoFiles() {
        val rp = RoutingProfile(name = "P", directIp = listOf("geoip:ru", "10.0.0.0/8"), directSites = listOf("geosite:category-ru"))
        val c = withProfile(rp, geo = false)
        val all = rules(c).flatMap { r -> listOf("ip", "domain").filter(r::has).flatMap { r.getJSONArray(it).strings() } }
        assertFalse(all.any { it.startsWith("geo") })
        assertTrue("10.0.0.0/8" in all)
        assertEquals(1, c.getJSONObject("dns").getJSONArray("servers").length())
    }

    @Test
    fun happExportBuildsConfig() {
        val rp = app.nexo.vpn.data.RoutingProfileParser.parse(app.nexo.vpn.data.ProviderProfiles.HAPP_EXPORT)!!
        val c = withProfile(rp)
        // block пуст → первая группа правил профиля — direct с шестью адресами
        val first = rules(c).first { it.optString("outboundTag") in setOf("direct", "proxy", "block") && it.has("ip") && it.getJSONArray("ip").strings() != listOf("::/0") }
        assertEquals("direct", first.getString("outboundTag"))
        assertEquals(6, first.getJSONArray("ip").length())
    }
}

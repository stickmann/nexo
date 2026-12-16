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
class LinkParserTest {

    private val uuid = "b831381d-6324-4d53-ad4f-8cda48b30811"

    private fun b64(s: String) = Base64.getEncoder().encodeToString(s.toByteArray())
    private fun b64url(s: String) = Base64.getUrlEncoder().withoutPadding().encodeToString(s.toByteArray())

    @Test
    fun vlessReality() {
        val p = LinkParser.parse(
            "vless://$uuid@example.com:443?type=tcp&security=reality&pbk=PUBKEY&fp=chrome" +
                "&sni=www.microsoft.com&sid=6ba85179e30d4fc2&spx=%2F&flow=xtls-rprx-vision&encryption=none" +
                "#%F0%9F%87%A9%F0%9F%87%AA%20Germany"
        )!!
        assertEquals(Protocol.VLESS, p.protocol)
        assertEquals("example.com", p.address)
        assertEquals(443, p.port)
        assertEquals(uuid, p.secret)
        assertEquals("tcp", p.network)
        assertEquals("reality", p.tls)
        assertEquals("PUBKEY", p.publicKey)
        assertEquals("6ba85179e30d4fc2", p.shortId)
        assertEquals("/", p.spiderX)
        assertEquals("www.microsoft.com", p.sni)
        assertEquals("chrome", p.fingerprint)
        assertEquals("xtls-rprx-vision", p.flow)
        assertEquals("none", p.security)
        assertEquals("🇩🇪 Germany", p.remark)
    }

    @Test
    fun serverDescriptionFromFragment() {
        val p = LinkParser.parse(
            "vless://$uuid@s.example.com:443?type=tcp#MyServer?serverDescription=${b64("Happ the best")}"
        )!!
        assertEquals("MyServer", p.remark)
        assertEquals("Happ the best", p.serverDescription)
    }

    @Test
    fun serverDescriptionPlainText() {
        val p = LinkParser.parse("vless://$uuid@s.example.com:443?type=tcp#MyServer?serverDescription=Hello")!!
        assertEquals("Hello", p.serverDescription)
    }

    @Test
    fun serverDescriptionPlainWordNotDecodedAsBase64() {
        // «test» и «Germany1» формально похожи на base64, но декодируются в мусор — оставляем как есть
        listOf("test", "Germany1", "Fast").forEach { word ->
            val p = LinkParser.parse("vless://$uuid@s.example.com:443?type=tcp#S?serverDescription=$word")!!
            assertEquals(word, p.serverDescription)
        }
    }

    @Test
    fun questionMarkInNameIsKept() {
        val p = LinkParser.parse("vless://$uuid@s.example.com:443?type=tcp#Как дела?")!!
        assertEquals("Как дела?", p.remark)
        assertEquals("", p.serverDescription)
    }

    @Test
    fun socksBase64UserInfo() {
        val p = LinkParser.parse("socks://${b64("user1:pass2")}@proxy.example.com:1080#S")!!
        assertEquals("user1", p.socksUser)
        assertEquals("pass2", p.secret)
    }

    @Test
    fun socksParse() {
        val p = LinkParser.parse("socks://user1:pass2@proxy.example.com:1080#SOCKS US")!!
        assertEquals(Protocol.SOCKS, p.protocol)
        assertEquals("proxy.example.com", p.address)
        assertEquals(1080, p.port)
        assertEquals("user1", p.socksUser)
        assertEquals("pass2", p.secret)
        assertEquals("SOCKS US", p.remark)
    }

    @Test
    fun wireGuardParse() {
        val p = LinkParser.parse("wireguard://privkey123@10.0.0.1:51820?publickey=pubkey456#WG")!!
        assertEquals(Protocol.WIREGUARD, p.protocol)
        assertEquals("10.0.0.1", p.address)
        assertEquals(51820, p.port)
        assertEquals("privkey123", p.secret)
        assertEquals("pubkey456", p.publicKey)
        assertEquals("WG", p.remark)
    }

    @Test
    fun hysteria2Parse() {
        val p = LinkParser.parse(
            "hysteria2://pass123@h.example.com:443?insecure=1&sni=www.example.com&obfs=salamander&obfs-password=obs123#HY2"
        )!!
        assertEquals(Protocol.HYSTERIA2, p.protocol)
        assertEquals("h.example.com", p.address)
        assertEquals(443, p.port)
        assertEquals("pass123", p.secret)
        assertEquals("www.example.com", p.sni)
        assertEquals(true, p.allowInsecure)
        assertEquals("salamander", p.security)
        assertEquals("obs123", p.obfsPassword)
        assertEquals("tls", p.tls)
        assertEquals("Hysteria2 · QUIC", p.summary)
    }

    @Test
    fun customConfigParse() {
        val json = """{"remarks":"Мой конфиг","outbounds":[{"protocol":"freedom"}]}"""
        val p = LinkParser.parseCustomConfigs(json).single()
        assertEquals(Protocol.CUSTOM, p.protocol)
        assertEquals("Мой конфиг", p.remark)
        assertTrue(LinkParser.parseCustomConfigs("vless://abc").isEmpty())
        // без outbounds это не конфиг Xray
        assertTrue(LinkParser.parseCustomConfigs("""{"foo":1}""").isEmpty())
    }

    @Test
    fun customConfigArray() {
        val json = """[{"remarks":"A","outbounds":[{"protocol":"freedom"}]},{"outbounds":[{"protocol":"freedom"}]},{"x":1}]"""
        val list = LinkParser.parseCustomConfigs(json)
        assertEquals(listOf("A", "Custom JSON 2"), list.map { it.remark })
        assertEquals(1, LinkParser.parseCustomConfigs(json, limit = 1).size)
    }

    @Test
    fun vlessWebSocketTlsDecodesPathAndHost() {
        val p = LinkParser.parse(
            "vless://$uuid@cdn.example.com:443?type=ws&security=tls&host=ws.example.com" +
                "&path=%2Fws%3Fed%3D2048&alpn=h2%2Chttp%2F1.1&allowInsecure=1#WS"
        )!!
        assertEquals("ws", p.network)
        assertEquals("tls", p.tls)
        assertEquals("ws.example.com", p.host)
        assertEquals("/ws?ed=2048", p.path)
        assertEquals("h2,http/1.1", p.alpn)
        assertTrue(p.allowInsecure)
    }

    @Test
    fun pinnedCertificateParams() {
        val p = LinkParser.parse("trojan://pw@t.example.com:443?pcs=AB%3ACD&vcn=real.example.com#t")!!
        assertEquals("AB:CD", p.pinnedCertSha256)
        assertEquals("real.example.com", p.verifyCertName)
    }

    @Test
    fun vlessGrpcUsesServiceNameAsPath() {
        val p = LinkParser.parse("vless://$uuid@g.example.com:443?type=grpc&serviceName=svc&mode=multi&security=tls#g")!!
        assertEquals("grpc", p.network)
        assertEquals("svc", p.path)
        assertEquals("multi", p.mode)
    }

    @Test
    fun vlessXhttp() {
        val p = LinkParser.parse("vless://$uuid@x.example.com:443?type=xhttp&path=%2Fx&mode=packet-up&security=tls#x")!!
        assertEquals("xhttp", p.network)
        assertEquals("/x", p.path)
        assertEquals("packet-up", p.mode)
    }

    @Test
    fun ipv6Address() {
        val p = LinkParser.parse("vless://$uuid@[2001:db8::1]:8443?security=tls#v6")!!
        assertEquals("2001:db8::1", p.address)
        assertEquals(8443, p.port)
    }

    @Test
    fun missingRemarkFallsBackToHostPort() {
        val p = LinkParser.parse("vless://$uuid@1.2.3.4:443")!!
        assertEquals("1.2.3.4:443", p.remark)
        assertEquals("tcp", p.network)
        assertEquals("", p.tls)
    }

    @Test
    fun securityNoneMeansNoTls() {
        val p = LinkParser.parse("vless://$uuid@1.2.3.4:80?security=none#n")!!
        assertEquals("", p.tls)
    }

    @Test
    fun trojanDefaultsToTls() {
        val p = LinkParser.parse("trojan://p%40ss@t.example.com:443?sni=t.example.com#Trojan")!!
        assertEquals(Protocol.TROJAN, p.protocol)
        assertEquals("p@ss", p.secret)
        assertEquals("tls", p.tls)
        assertEquals("t.example.com", p.sni)
        assertFalse(p.allowInsecure)
    }

    @Test
    fun vmessJson() {
        val json = """{"v":"2","ps":"VM 1","add":"vm.example.com","port":"8080","id":"$uuid","aid":"0",
            "scy":"auto","net":"ws","type":"none","host":"h.example.com","path":"/vm","tls":"tls","sni":"s.example.com","fp":"firefox"}"""
        val p = LinkParser.parse("vmess://" + b64(json))!!
        assertEquals(Protocol.VMESS, p.protocol)
        assertEquals("VM 1", p.remark)
        assertEquals("vm.example.com", p.address)
        assertEquals(8080, p.port)
        assertEquals(uuid, p.secret)
        assertEquals("auto", p.security)
        assertEquals("ws", p.network)
        assertEquals("", p.headerType)
        assertEquals("h.example.com", p.host)
        assertEquals("/vm", p.path)
        assertEquals("tls", p.tls)
        assertEquals("s.example.com", p.sni)
        assertEquals("firefox", p.fingerprint)
    }

    @Test
    fun vmessNumericPortAndUrlSafeBase64() {
        val json = """{"ps":"n","add":"1.1.1.1","port":443,"id":"$uuid","aid":2,"net":"tcp"}"""
        val p = LinkParser.parse("vmess://" + b64url(json))!!
        assertEquals(443, p.port)
        assertEquals(2, p.alterId)
        assertEquals("tcp", p.network)
    }

    @Test
    fun shadowsocksSip002() {
        val p = LinkParser.parse("ss://" + b64url("chacha20-ietf-poly1305:secret") + "@ss.example.com:8388#SS%201")!!
        assertEquals(Protocol.SHADOWSOCKS, p.protocol)
        assertEquals("chacha20-ietf-poly1305", p.security)
        assertEquals("secret", p.secret)
        assertEquals("ss.example.com", p.address)
        assertEquals(8388, p.port)
        assertEquals("SS 1", p.remark)
    }

    @Test
    fun shadowsocksPlainUserInfo() {
        val p = LinkParser.parse("ss://2022-blake3-aes-128-gcm:abc%3D@h.example.com:1234/?plugin=x#x")!!
        assertEquals("2022-blake3-aes-128-gcm", p.security)
        assertEquals("abc=", p.secret)
        assertEquals(1234, p.port)
    }

    @Test
    fun shadowsocksLegacy() {
        val p = LinkParser.parse("ss://" + b64("aes-256-gcm:pw:with:colons@1.2.3.4:8388") + "#Old")!!
        assertEquals("aes-256-gcm", p.security)
        assertEquals("pw:with:colons", p.secret)
        assertEquals("1.2.3.4", p.address)
        assertEquals(8388, p.port)
        assertEquals("Old", p.remark)
    }

    @Test
    fun unsupportedSchemesReturnNull() {
        assertNull(LinkParser.parse("https://example.com"))
        assertNull(LinkParser.parse("ssr://x@y:1"))
    }

    @Test
    fun parseManyHandlesBase64SubscriptionAndSkipsJunk() {
        val body = listOf(
            "#profile-title: test",
            "vless://$uuid@a.example.com:443#A",
            "это не ссылка",
            "vless://broken-without-port@a.example.com",
            "trojan://pw@b.example.com:443#B",
            "",
            "ss://" + b64url("aes-128-gcm:pw") + "@c.example.com:8388#C",
        ).joinToString("\n")
        val servers = LinkParser.parseMany(b64(body), subId = "sub1")
        assertEquals(listOf("A", "B", "C"), servers.map { it.remark })
        assertTrue(servers.all { it.subId == "sub1" })
        assertEquals(servers.size, servers.map { it.id }.toSet().size)
    }

    @Test
    fun parseManyPlainText() {
        val servers = LinkParser.parseMany("vless://$uuid@a.example.com:443#A\r\ntrojan://pw@b.example.com:443#B")
        assertEquals(2, servers.size)
    }

    @Test
    fun keepsRawLink() {
        val link = "trojan://pw@b.example.com:443#B"
        assertEquals(link, LinkParser.parse(link)!!.rawLink)
    }

    @Test
    fun base64WithLineBreaksAndNoPadding() {
        val encoded = b64("hello world, this is a long enough string").trimEnd('=').chunked(10).joinToString("\n")
        assertEquals("hello world, this is a long enough string", LinkParser.base64(encoded))
        assertNotNull(LinkParser.decodeMaybeBase64("plain text"))
    }
}

package app.nexo.vpn.core

import app.nexo.vpn.data.AppSettings
import app.nexo.vpn.data.MuxQuic
import app.nexo.vpn.data.PreferredIpType
import app.nexo.vpn.data.Protocol
import app.nexo.vpn.data.RoutingMode
import app.nexo.vpn.data.ServerProfile
import org.json.JSONArray
import org.json.JSONObject

/** Собирает JSON-конфигурацию Xray-core. */
object XrayConfigBuilder {

    private val privateCidrs = listOf(
        "10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16", "127.0.0.0/8",
        "169.254.0.0/16", "100.64.0.0/10", "fc00::/7", "fe80::/10",
    )
    /**
     * Российские сайты напрямую: зоны .ru/.su/.рф и geosite:category-ru — российские сервисы на
     * любых доменах (vk.com, yandex.net, CDN маркетплейсов и банков). Многие из них не пускают
     * зарубежные IP, поэтому через VPN-сервер не открываются.
     */
    private val ruDomains = listOf("domain:ru", "domain:su", "domain:xn--p1ai", "geosite:category-ru")
    /** Заблокированные в РФ СМИ из той же базы — всегда через VPN, даже если они в зоне .ru. */
    private val ruBlocked = listOf("geosite:category-media-ru-blocked")

    fun build(
        p: ServerProfile,
        s: AppSettings,
        geoAvailable: Boolean,
        muxQuic: MuxQuic = MuxQuic.REJECT,
        routingEnabled: Boolean = true,
        preferredIpType: PreferredIpType = PreferredIpType.AUTO,
        excludeRoutes: List<String> = emptyList(),
        tunMtu: Int = 1500,
    ): String {
        if (p.protocol == Protocol.CUSTOM) return p.customConfig
        val routing = when {
            !routingEnabled -> RoutingMode.GLOBAL
            s.routing == RoutingMode.BYPASS_RU && !geoAvailable -> RoutingMode.BYPASS_LAN
            else -> s.routing
        }

        val inbounds = JSONArray()
            .put(
                JSONObject()
                    .put("tag", "tun")
                    .put("protocol", "tun")
                    .put("settings", JSONObject().put("name", "xray0").put("MTU", tunMtu).put("userLevel", 0))
                    .put(
                        "sniffing", JSONObject()
                            .put("enabled", true)
                            .put("routeOnly", true)
                            .put("destOverride", arr("http", "tls", "quic"))
                    )
            )
            .put(
                JSONObject()
                    .put("tag", "socks")
                    .put("listen", "127.0.0.1")
                    .put("port", 10808)
                    .put("protocol", "socks")
                    .put("settings", JSONObject().put("udp", true))
            )

        val outbounds = JSONArray()
            .put(outbound(p, s, muxQuic))
            .put(
                // Xray 26 по умолчанию не пускает freedom к локальным адресам. На устройстве
                // пользователя это нужно: режим «обход локальных сетей» (роутер, NAS, принтер).
                JSONObject().put("tag", "direct").put("protocol", "freedom").put(
                    "settings", JSONObject().put(
                        "finalRules", JSONArray().put(
                            JSONObject().put("action", "allow").put("ip", JSONArray(privateCidrs))
                        )
                    )
                )
            )
            .put(JSONObject().put("tag", "block").put("protocol", "blackhole"))
            .put(JSONObject().put("tag", "dns-out").put("protocol", "dns"))

        val rules = JSONArray()
            .put(
                JSONObject().put("type", "field").put("inboundTag", arr("tun"))
                    .put("port", "53").put("network", "udp").put("outboundTag", "dns-out")
            )
        // Страховка: при выключенном IPv6 TUN его не объявляет (Android блокирует такой трафик сам),
        // но если IPv6-пакет всё же попадёт в ядро — не отправляем его дальше.
        if (!s.ipv6) {
            rules.put(JSONObject().put("type", "field").put("ip", arr("::/0")).put("outboundTag", "block"))
        }
        if (routing != RoutingMode.GLOBAL) {
            val directCidrs = (privateCidrs + excludeRoutes).distinct()
            rules.put(JSONObject().put("type", "field").put("ip", JSONArray(directCidrs)).put("outboundTag", "direct"))
        }
        if (routing == RoutingMode.BYPASS_RU) {
            rules.put(JSONObject().put("type", "field").put("domain", JSONArray(ruBlocked)).put("outboundTag", "proxy"))
            rules.put(JSONObject().put("type", "field").put("domain", JSONArray(ruDomains)).put("outboundTag", "direct"))
            rules.put(JSONObject().put("type", "field").put("ip", arr("geoip:ru")).put("outboundTag", "direct"))
        }

        val dnsServers = JSONArray()
        if (routing == RoutingMode.BYPASS_RU) {
            dnsServers.put(JSONObject().put("address", "77.88.8.8").put("domains", JSONArray(ruDomains)))
        }
        s.dns.split(',', ' ', ';').map { it.trim() }.filter { it.isNotEmpty() }
            .ifEmpty { listOf("1.1.1.1") }
            .forEach { dnsServers.put(it) }

        return JSONObject()
            .put("log", JSONObject().put("loglevel", s.logLevel))
            .put("dns", JSONObject().put("servers", dnsServers).put("queryStrategy", queryStrategy(s, preferredIpType)))
            .put("inbounds", inbounds)
            .put("outbounds", outbounds)
            .put(
                "routing", JSONObject()
                    .put("domainStrategy", if (routing == RoutingMode.BYPASS_RU) "IPIfNonMatch" else "AsIs")
                    .put("rules", rules)
            )
            .toString()
    }

    /** Минимальный конфиг для замера задержки (Libv2ray.measureOutboundDelay). */
    fun buildForPing(p: ServerProfile, s: AppSettings): String =
        JSONObject()
            .put("log", JSONObject().put("loglevel", "none"))
            .put("outbounds", JSONArray().put(outbound(p, s.copy(mux = false))))
            .toString()

    fun outbound(p: ServerProfile, s: AppSettings, muxQuic: MuxQuic = MuxQuic.REJECT): JSONObject {
        val o = JSONObject().put("tag", "proxy")
        when (p.protocol) {
            Protocol.VLESS -> o.put("protocol", "vless").put(
                "settings", JSONObject().put(
                    "vnext", JSONArray().put(
                        server(p).put(
                            "users", JSONArray().put(
                                JSONObject().put("id", p.secret)
                                    .put("encryption", p.security.ifBlank { "none" })
                                    .put("flow", p.flow)
                                    .put("level", 0)
                            )
                        )
                    )
                )
            )
            Protocol.VMESS -> o.put("protocol", "vmess").put(
                "settings", JSONObject().put(
                    "vnext", JSONArray().put(
                        server(p).put(
                            "users", JSONArray().put(
                                JSONObject().put("id", p.secret)
                                    .put("alterId", p.alterId)
                                    .put("security", p.security.ifBlank { "auto" })
                                    .put("level", 0)
                            )
                        )
                    )
                )
            )
            Protocol.TROJAN -> o.put("protocol", "trojan").put(
                "settings", JSONObject().put("servers", JSONArray().put(server(p).put("password", p.secret)))
            )
            Protocol.SHADOWSOCKS -> o.put("protocol", "shadowsocks").put(
                "settings", JSONObject().put(
                    "servers", JSONArray().put(server(p).put("method", p.security).put("password", p.secret))
                )
            )
            Protocol.SOCKS -> o.put("protocol", "socks").put(
                "settings", JSONObject().put(
                    "servers", JSONArray().put(
                        server(p).put(
                            "users", JSONArray().put(
                                JSONObject().put("user", p.socksUser).put("pass", p.secret).put("level", 0)
                            )
                        )
                    )
                )
            )
            Protocol.WIREGUARD -> o.put("protocol", "wireguard").put(
                "settings", JSONObject()
                    .put("secretKey", p.secret)
                    .put(
                        "peers", JSONArray().put(
                            JSONObject()
                                .put("endpoint", "${p.address}:${p.port}")
                                .put("publicKey", p.publicKey)
                                .put("allowedIPs", JSONArray(listOf("0.0.0.0/0", "::/0")))
                        )
                    )
            )
            Protocol.HYSTERIA2 -> o.put("protocol", "hysteria2").put(
                "settings", JSONObject()
                    .put("address", p.address)
                    .put("port", p.port)
                    .put("auth", p.secret)
                    .apply {
                        if (p.sni.isNotBlank()) put("sni", p.sni)
                        if (p.allowInsecure) put("insecure", true)
                        if (p.security == "salamander" && p.obfsPassword.isNotBlank()) {
                            put("obfs", JSONObject().put("type", "salamander").put("password", p.obfsPassword))
                        }
                    }
            )
            Protocol.CUSTOM -> error("CUSTOM config is handled before outbound()")
        }
        val noStream = p.protocol == Protocol.WIREGUARD || p.protocol == Protocol.HYSTERIA2
        if (!noStream) o.put("streamSettings", stream(p))
        if (!noStream && s.mux && p.flow.isBlank()) {
            o.put("mux", JSONObject()
                .put("enabled", true)
                .put("concurrency", 8)
                .put("xudpProxyUDP443", muxQuicValue(muxQuic)))
        }
        return o
    }

    private fun server(p: ServerProfile) = JSONObject().put("address", p.address).put("port", p.port)

    private fun stream(p: ServerProfile): JSONObject {
        val network = when (p.network) {
            "splithttp" -> "xhttp"
            "raw", "" -> "tcp"
            else -> p.network
        }
        val ss = JSONObject().put("network", network)
        when (network) {
            "ws" -> ss.put("wsSettings", JSONObject().put("path", p.path.ifBlank { "/" }).apply {
                if (p.host.isNotBlank()) put("host", p.host)
            })
            "grpc" -> ss.put("grpcSettings", JSONObject().put("serviceName", p.path).put("multiMode", p.mode == "multi"))
            "httpupgrade" -> ss.put("httpupgradeSettings", JSONObject().put("path", p.path.ifBlank { "/" }).apply {
                if (p.host.isNotBlank()) put("host", p.host)
            })
            "xhttp" -> ss.put("xhttpSettings", JSONObject().put("path", p.path.ifBlank { "/" })
                .put("mode", p.mode.ifBlank { "auto" }).apply {
                    if (p.host.isNotBlank()) put("host", p.host)
                })
            "kcp" -> ss.put("kcpSettings", JSONObject()
                .put("header", JSONObject().put("type", p.headerType.ifBlank { "none" })).apply {
                    if (p.path.isNotBlank()) put("seed", p.path)
                })
            "tcp" -> if (p.headerType == "http") {
                val hosts = p.host.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                ss.put("tcpSettings", JSONObject().put("header", JSONObject()
                    .put("type", "http")
                    .put("request", JSONObject()
                        .put("path", JSONArray(p.path.split(',').map { it.trim().ifBlank { "/" } }))
                        .put("headers", JSONObject().put("Host", JSONArray(hosts))))))
            }
        }
        when (p.tls) {
            "tls" -> ss.put("security", "tls").put("tlsSettings", JSONObject()
                .put("serverName", p.sni.ifBlank { p.host.substringBefore(',').ifBlank { p.address } })
                .apply {
                    // allowInsecure удалён в Xray 26: вместо него закрепление сертификата по SHA-256
                    if (p.pinnedCertSha256.isNotBlank()) put("pinnedPeerCertSha256", p.pinnedCertSha256)
                    if (p.verifyCertName.isNotBlank()) put("verifyPeerCertByName", p.verifyCertName)
                    if (p.alpn.isNotBlank()) put("alpn", JSONArray(p.alpn.split(',').map { it.trim() }))
                    if (p.fingerprint.isNotBlank()) put("fingerprint", p.fingerprint)
                })
            "reality" -> ss.put("security", "reality").put("realitySettings", JSONObject()
                .put("serverName", p.sni)
                .put("fingerprint", p.fingerprint.ifBlank { "chrome" })
                .put("publicKey", p.publicKey)
                .put("shortId", p.shortId)
                .put("spiderX", p.spiderX))
        }
        return ss
    }

    private fun arr(vararg v: String) = JSONArray(v.toList())

    /** preferred-ip-type (ipv4/ipv6/auto) → Xray dns.queryStrategy. */
    private fun queryStrategy(s: AppSettings, preferred: PreferredIpType): String = when (preferred) {
        PreferredIpType.IPV4 -> "UseIPv4"
        PreferredIpType.IPV6 -> if (s.ipv6) "UseIPv6" else "UseIPv4"
        PreferredIpType.AUTO -> if (s.ipv6) "UseIP" else "UseIPv4"
    }

    /** mux-quic (reject/allow/skip) → Xray mux.xudpProxyUDP443. */
    private fun muxQuicValue(q: MuxQuic): String = when (q) {
        MuxQuic.REJECT -> "reject"
        MuxQuic.ALLOW -> "allow"
        MuxQuic.SKIP -> "skip"
    }
}

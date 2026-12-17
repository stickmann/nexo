package app.nexo.vpn.core

import app.nexo.vpn.data.AppSettings
import app.nexo.vpn.data.MuxQuic
import app.nexo.vpn.data.PreferredIpType
import app.nexo.vpn.data.Protocol
import app.nexo.vpn.data.DnsEndpoint
import app.nexo.vpn.data.RoutingMode
import app.nexo.vpn.data.RoutingProfile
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
        /** Профиль маршрутизации провайдера: если задан, заменяет режим пользователя (см. ProviderRouting). */
        routingProfile: RoutingProfile? = null,
    ): String {
        if (p.protocol == Protocol.CUSTOM) return customConfig(p, s, tunMtu)
        val routing = when {
            !routingEnabled -> RoutingMode.GLOBAL
            s.routing == RoutingMode.BYPASS_RU && !geoAvailable -> RoutingMode.BYPASS_LAN
            else -> s.routing
        }

        val inbounds = JSONArray()
            .put(tunInbound(tunMtu))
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
        // exclude-routes от провайдера идут напрямую в любом режиме, в том числе при «Весь трафик».
        val excluded = excludeRoutes.filter(::isIpOrCidr).distinct()
        if (excluded.isNotEmpty()) {
            rules.put(JSONObject().put("type", "field").put("ip", JSONArray(excluded)).put("outboundTag", "direct"))
        }
        if (routingProfile != null) {
            profileRules(routingProfile, geoAvailable).forEach { rules.put(it) }
        } else if (routing != RoutingMode.GLOBAL) {
            rules.put(JSONObject().put("type", "field").put("ip", JSONArray(privateCidrs)).put("outboundTag", "direct"))
        }
        if (routingProfile == null && routing == RoutingMode.BYPASS_RU) {
            rules.put(JSONObject().put("type", "field").put("domain", JSONArray(ruBlocked)).put("outboundTag", "proxy"))
            rules.put(JSONObject().put("type", "field").put("domain", JSONArray(ruDomains)).put("outboundTag", "direct"))
            rules.put(JSONObject().put("type", "field").put("ip", arr("geoip:ru")).put("outboundTag", "direct"))
        }

        val dns = if (routingProfile != null) profileDns(routingProfile, geoAvailable) else JSONObject()
        val dnsServers = dns.optJSONArray("servers") ?: JSONArray()
        if (routingProfile == null && routing == RoutingMode.BYPASS_RU) {
            dnsServers.put(JSONObject().put("address", "77.88.8.8").put("domains", JSONArray(ruDomains)))
        }
        if (routingProfile == null) {
            s.dns.split(',', ' ', ';').map { it.trim() }.filter { it.isNotEmpty() }
                .ifEmpty { listOf("1.1.1.1") }
                .forEach { dnsServers.put(it) }
        }
        val domainStrategy = when {
            routingProfile != null -> routingProfile.domainStrategy
            routing == RoutingMode.BYPASS_RU -> "IPIfNonMatch"
            else -> "AsIs"
        }

        return JSONObject()
            .put("log", JSONObject().put("loglevel", s.logLevel))
            .put("dns", dns.put("servers", dnsServers).put("queryStrategy", queryStrategy(s, preferredIpType)))
            .put("inbounds", inbounds)
            .put("outbounds", outbounds)
            .put(
                "routing", JSONObject()
                    .put("domainStrategy", domainStrategy)
                    .put("rules", rules)
            )
            .toString()
    }

    /**
     * Правила профиля провайдера в порядке routeOrder: в каждой группе сначала домены, затем IP.
     * Записи geoip:/geosite: пропускаются, если geo-файлов нет — иначе ядро не запустится.
     * При globalProxy = false всё, что не попало в правила, идёт напрямую.
     */
    private fun profileRules(r: RoutingProfile, geo: Boolean): List<JSONObject> {
        fun keep(list: List<String>) = list.filter { geo || !(it.startsWith("geoip:") || it.startsWith("geosite:")) }
        val out = mutableListOf<JSONObject>()
        for (group in r.routeOrder) {
            val (sites, ips) = when (group) {
                "block" -> r.blockSites to r.blockIp
                "direct" -> r.directSites to r.directIp
                else -> r.proxySites to r.proxyIp
            }
            keep(sites).takeIf { it.isNotEmpty() }?.let {
                out += JSONObject().put("type", "field").put("domain", JSONArray(it)).put("outboundTag", group)
            }
            keep(ips).takeIf { it.isNotEmpty() }?.let {
                out += JSONObject().put("type", "field").put("ip", JSONArray(it)).put("outboundTag", group)
            }
        }
        if (!r.globalProxy) {
            out += JSONObject().put("type", "field").put("network", "tcp,udp").put("outboundTag", "direct")
        }
        return out
    }

    /**
     * DNS профиля: «внутренний» (domestic) сервер — для доменов из directSites и напрямую,
     * «внешний» (remote) — для остального. DoH задаётся адресом https://…, иначе — по IP.
     */
    private fun profileDns(r: RoutingProfile, geo: Boolean): JSONObject {
        val hosts = JSONObject()
        r.dnsHosts.forEach { (h, ip) -> hosts.put(h, ip) }
        fun address(e: DnsEndpoint, local: Boolean): String {
            if (e.type.equals("DoH", true) && e.domain.startsWith("https://")) {
                // Хост DoH должен разрешаться без самого DNS: подставляем IP из профиля, если его нет в hosts
                val host = e.domain.removePrefix("https://").substringBefore('/').substringBefore(':')
                if (!hosts.has(host) && e.ip.isNotBlank() && !isIpOrCidr(host)) hosts.put(host, e.ip)
                return if (local) "https+local://" + e.domain.removePrefix("https://") else e.domain
            }
            return e.ip
        }
        val servers = JSONArray()
        val directSites = r.directSites.filter { geo || !it.startsWith("geosite:") }
        if (directSites.isNotEmpty()) {
            servers.put(
                JSONObject().put("address", address(r.domesticDns, local = true))
                    .put("domains", JSONArray(directSites)).put("skipFallback", true)
            )
        }
        servers.put(address(r.remoteDns, local = false))
        val dns = JSONObject().put("servers", servers)
        if (hosts.length() > 0) dns.put("hosts", hosts)
        return dns
    }

    /** Минимальный конфиг для замера задержки (Libv2ray.measureOutboundDelay). */
    fun buildForPing(p: ServerProfile, s: AppSettings): String {
        if (p.protocol == Protocol.CUSTOM) {
            // Готовый конфиг провайдера без входов: для замера нужны только его outbounds и routing.
            return sanitizedCustom(p.customConfig).put("log", JSONObject().put("loglevel", "none")).toString()
        }
        return JSONObject()
            .put("log", JSONObject().put("loglevel", "none"))
            .put("outbounds", JSONArray().put(outbound(p, s.copy(mux = false))))
            .toString()
    }

    private fun tunInbound(mtu: Int): JSONObject = JSONObject()
        .put("tag", "tun")
        .put("protocol", "tun")
        .put("settings", JSONObject().put("name", "xray0").put("MTU", mtu).put("userLevel", 0))
        .put(
            "sniffing", JSONObject()
                .put("enabled", true)
                .put("routeOnly", true)
                .put("destOverride", arr("http", "tls", "quic"))
        )

    /**
     * Готовый JSON-конфиг из подписки. Входы задаёт только приложение: провайдер мог прописать
     * socks/http на 0.0.0.0 или api/metrics с портом — это открыло бы прокси и управление ядром
     * всей локальной сети. Поэтому все входы и слушающие разделы заменяются одним tun-входом.
     */
    private fun customConfig(p: ServerProfile, s: AppSettings, tunMtu: Int): String {
        val c = sanitizedCustom(p.customConfig)
        c.put("inbounds", JSONArray().put(tunInbound(tunMtu)))
        if (!c.has("log")) c.put("log", JSONObject().put("loglevel", s.logLevel))
        return c.toString()
    }

    private fun sanitizedCustom(raw: String): JSONObject {
        val c = JSONObject(raw)
        listOf("inbounds", "api", "metrics", "stats", "reverse").forEach { c.remove(it) }
        // Правила маршрутизации, привязанные к входам провайдера, больше ни к чему не относятся.
        c.optJSONObject("routing")?.optJSONArray("rules")?.let { rules ->
            val kept = JSONArray()
            for (i in 0 until rules.length()) {
                val r = rules.optJSONObject(i) ?: continue
                if (!r.has("inboundTag")) kept.put(r)
            }
            c.getJSONObject("routing").put("rules", kept)
        }
        return c
    }

    /** IPv4/IPv6-адрес или подсеть: Xray не запустится, если в правиле ip окажется что-то иное. */
    fun isIpOrCidr(raw: String): Boolean {
        val v = raw.trim()
        val addr = v.substringBefore('/')
        val prefix: Int? = if ('/' in v) (v.substringAfter('/').toIntOrNull() ?: return false) else null
        val ipv4 = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$""").matchEntire(addr)
        if (ipv4 != null) {
            if (ipv4.groupValues.drop(1).any { it.toInt() > 255 }) return false
            return prefix == null || prefix in 0..32
        }
        val ipv6 = addr.contains(':') && addr.all { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' || it == ':' || it == '.' } &&
            addr.count { it == ':' } in 2..7 && "::" !in addr.replaceFirst("::", "")
        return ipv6 && (prefix == null || prefix in 0..128)
    }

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
                        server(p).apply {
                            // Без логина — сервер без авторизации; пустой user Xray не нужен.
                            if (p.socksUser.isNotBlank()) {
                                put("users", JSONArray().put(
                                    JSONObject().put("user", p.socksUser).put("pass", p.secret).put("level", 0)
                                ))
                            }
                        }
                    )
                )
            )
            Protocol.WIREGUARD -> o.put("protocol", "wireguard").put(
                "settings", JSONObject()
                    .put("secretKey", p.secret)
                    .put("address", JSONArray(splitList(p.wgAddress).ifEmpty { listOf("172.16.0.2/32") }))
                    .put(
                        "peers", JSONArray().put(
                            JSONObject()
                                .put("endpoint", "${hostForEndpoint(p.address)}:${p.port}")
                                .put("publicKey", p.publicKey)
                                .put("allowedIPs", JSONArray(listOf("0.0.0.0/0", "::/0")))
                                .apply { if (p.wgPreSharedKey.isNotBlank()) put("preSharedKey", p.wgPreSharedKey) }
                        )
                    )
                    .apply {
                        if (p.wgMtu > 0) put("mtu", p.wgMtu)
                        val reserved = splitList(p.wgReserved).mapNotNull { it.toIntOrNull()?.takeIf { b -> b in 0..255 } }
                        if (reserved.size == 3) put("reserved", JSONArray(reserved))
                    }
            )
            // Xray: протокол hysteria (version 2), авторизация и TLS — в streamSettings (см. stream()).
            Protocol.HYSTERIA2 -> o.put("protocol", "hysteria").put(
                "settings", server(p).put("version", 2)
            )
            Protocol.CUSTOM -> error("CUSTOM config is handled before outbound()")
        }
        if (p.protocol != Protocol.WIREGUARD) o.put("streamSettings", stream(p))
        val muxable = p.protocol !in setOf(Protocol.WIREGUARD, Protocol.HYSTERIA2, Protocol.SOCKS)
        if (muxable && s.mux && p.flow.isBlank()) {
            o.put("mux", JSONObject()
                .put("enabled", true)
                .put("concurrency", 8)
                .put("xudpProxyUDP443", muxQuicValue(muxQuic)))
        }
        return o
    }

    private fun server(p: ServerProfile) = JSONObject().put("address", p.address).put("port", p.port)

    private fun splitList(v: String) = v.split(',').map { it.trim() }.filter { it.isNotEmpty() }

    /** IPv6-адрес в endpoint пишется в квадратных скобках. */
    private fun hostForEndpoint(h: String) = if (':' in h && !h.startsWith("[")) "[$h]" else h

    private fun stream(p: ServerProfile): JSONObject {
        if (p.protocol == Protocol.HYSTERIA2) return hysteriaStream(p)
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

    /** Hysteria 2 в Xray: транспорт hysteria поверх QUIC, TLS обязателен, salamander — через finalmask. */
    private fun hysteriaStream(p: ServerProfile): JSONObject {
        val ss = JSONObject()
            .put("network", "hysteria")
            .put("hysteriaSettings", JSONObject().put("version", 2).put("auth", p.secret))
            .put("security", "tls")
            .put("tlsSettings", JSONObject()
                .put("serverName", p.sni.ifBlank { p.address })
                .put("alpn", JSONArray(p.alpn.ifBlank { "h3" }.split(',').map { it.trim() }))
                .apply {
                    // insecure=1 из ссылки не переносим: allowInsecure удалён в Xray 26, только pinSHA256.
                    if (p.pinnedCertSha256.isNotBlank()) put("pinnedPeerCertSha256", p.pinnedCertSha256)
                })
        if (p.security == "salamander" && p.obfsPassword.isNotBlank()) {
            ss.put("finalmask", JSONObject().put("udp", JSONArray().put(
                JSONObject().put("type", "salamander").put("settings", JSONObject().put("password", p.obfsPassword))
            )))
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

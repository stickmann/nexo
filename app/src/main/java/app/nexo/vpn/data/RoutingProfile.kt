package app.nexo.vpn.data

import app.nexo.vpn.core.XrayConfigBuilder
import kotlinx.serialization.Serializable
import org.json.JSONArray
import org.json.JSONObject

/** DNS-сервер профиля: тип (DoH, DoU…), адрес DoH и IP. */
@Serializable
data class DnsEndpoint(val type: String = "DoH", val domain: String = "", val ip: String = "")

/**
 * Профиль маршрутизации от провайдера в формате Happ (ключ `routing` подписки).
 * Поля и значения по умолчанию — по реверсу Happ 4.13.0: отсутствующее поле Happ заполняет
 * этими значениями (этапы 16–17, archive/10). FakeDNS и адреса geo-файлов не переносятся:
 * Nexo использует встроенные geoip.dat/geosite.dat и не включает FakeDNS.
 */
@Serializable
data class RoutingProfile(
    val name: String,
    val domainStrategy: String = "IPIfNonMatch",
    /** Порядок групп правил, например [block, direct, proxy]. */
    val routeOrder: List<String> = listOf("block", "direct", "proxy"),
    /**
     * Global Proxy. Реверс не раскрыл точный смысл; принимаем: true — всё, что не попало в
     * правила, идёт через VPN; false — напрямую.
     */
    val globalProxy: Boolean = true,
    val remoteDns: DnsEndpoint = DnsEndpoint("DoH", "https://cloudflare-dns.com/dns-query", "1.1.1.1"),
    val domesticDns: DnsEndpoint = DnsEndpoint("DoH", "https://dns.google/dns-query", "8.8.8.8"),
    val dnsHosts: Map<String, String> = mapOf("cloudflare-dns.com" to "1.1.1.1", "dns.google" to "8.8.8.8"),
    val blockIp: List<String> = emptyList(),
    val blockSites: List<String> = emptyList(),
    val directIp: List<String> = DEFAULT_DIRECT_IP,
    val directSites: List<String> = emptyList(),
    val proxyIp: List<String> = emptyList(),
    val proxySites: List<String> = emptyList(),
) {
    companion object {
        /** Значение directip, которое Happ подставляет при пропуске поля. */
        val DEFAULT_DIRECT_IP = listOf(
            "10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16", "169.254.0.0/16", "224.0.0.0/4", "255.255.255.255",
        )
    }
}

object RoutingProfileParser {
    private val prefixes = listOf("happ://routing/add/", "happ://routing/onadd/")
    private val strategies = listOf("AsIs", "IPIfNonMatch", "IPOnDemand")
    private val groups = setOf("block", "direct", "proxy")
    private const val MAX_ENTRIES = 5000
    private val geoCode = Regex("""^geo(ip|site):!?[A-Za-z0-9_@.-]+$""")
    private val domain = Regex("""^[A-Za-z0-9*]([A-Za-z0-9-]*[A-Za-z0-9])?(\.[A-Za-z0-9-]+)*\.?$""")

    /**
     * Значение ключа `routing`: ссылка happ://routing/add|onadd/<base64> или сам JSON.
     * null — не профиль, битые данные или нет имени (без name Happ профиль не показывает, этап 17).
     */
    fun parse(raw: String): RoutingProfile? {
        val v = raw.trim()
        val json = when {
            v.startsWith("{") -> v
            else -> {
                val prefix = prefixes.firstOrNull { v.startsWith(it, ignoreCase = true) } ?: return null
                runCatching { LinkParser.base64(v.substring(prefix.length)) }.getOrNull() ?: return null
            }
        }
        val src = runCatching { JSONObject(json) }.getOrNull() ?: return null
        // Ключи в экспорте Happ — в нижнем регистре; на всякий случай не зависим от регистра.
        val o = HashMap<String, Any?>()
        src.keys().forEach { o[it.lowercase()] = src.opt(it) }
        val name = (o["name"] as? String)?.trim()?.takeIf { it.isNotEmpty() }?.take(128) ?: return null
        val d = RoutingProfile(name = name)
        return RoutingProfile(
            name = name,
            domainStrategy = (o["domainstrategy"] as? String)?.let { s -> strategies.firstOrNull { it.equals(s.trim(), true) } }
                ?: d.domainStrategy,
            routeOrder = (o["routeorder"] as? String)?.lowercase()?.split('-')?.map { it.trim() }
                ?.takeIf { it.size == 3 && it.toSet() == groups } ?: d.routeOrder,
            globalProxy = bool(o["globalproxy"]) ?: d.globalProxy,
            remoteDns = dns(o, "remote", d.remoteDns),
            domesticDns = dns(o, "domestic", d.domesticDns),
            dnsHosts = (o["dnshosts"] as? JSONObject)?.let { h ->
                h.keys().asSequence().mapNotNull { host ->
                    val ip = h.opt(host) as? String ?: return@mapNotNull null
                    if (domain.matches(host) && isIp(ip)) host.lowercase() to ip.trim() else null
                }.take(MAX_ENTRIES).toMap()
            } ?: d.dnsHosts,
            blockIp = list(o["blockip"], ::isIpEntry) ?: d.blockIp,
            blockSites = list(o["blocksites"], ::isSiteEntry) ?: d.blockSites,
            directIp = list(o["directip"], ::isIpEntry) ?: d.directIp,
            directSites = list(o["directsites"], ::isSiteEntry) ?: d.directSites,
            proxyIp = list(o["proxyip"], ::isIpEntry) ?: d.proxyIp,
            proxySites = list(o["proxysites"], ::isSiteEntry) ?: d.proxySites,
        )
    }

    private fun bool(v: Any?): Boolean? = when (v) {
        is Boolean -> v
        is String -> when (v.trim().lowercase()) { "true", "1" -> true; "false", "0" -> false; else -> null }
        else -> null
    }

    private fun dns(o: Map<String, Any?>, side: String, d: DnsEndpoint) = DnsEndpoint(
        type = (o["${side}dnstype"] as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: d.type,
        domain = (o["${side}dnsdomain"] as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: d.domain,
        ip = (o["${side}dnsip"] as? String)?.trim()?.takeIf(::isIp) ?: d.ip,
    )

    /** Отсутствующее поле — значение по умолчанию (null); присланный массив — только корректные записи. */
    private fun list(v: Any?, valid: (String) -> Boolean): List<String>? {
        val a = v as? JSONArray ?: return null
        return (0 until a.length()).mapNotNull { (a.opt(it) as? String)?.trim() }
            .filter(valid).distinct().take(MAX_ENTRIES)
    }

    private fun isIp(v: String) = '/' !in v && XrayConfigBuilder.isIpOrCidr(v)

    /** IP, подсеть или geoip:код. Иначе Xray не запустится. */
    fun isIpEntry(v: String) = XrayConfigBuilder.isIpOrCidr(v) || (v.startsWith("geoip:") && geoCode.matches(v))

    /**
     * Домен в формах Xray: domain:, full:, keyword:, geosite:код или просто имя.
     * regexp: и ext: не принимаем: ошибка в регулярном выражении или отсутствующий
     * внешний файл не дадут ядру запуститься.
     */
    fun isSiteEntry(v: String): Boolean {
        val prefix = v.substringBefore(':', "")
        val rest = v.substringAfter(':')
        return when (prefix) {
            "" -> domain.matches(v)
            "domain", "full" -> domain.matches(rest)
            "keyword" -> rest.isNotBlank() && rest.none { it.isWhitespace() || it == '"' }
            "geosite" -> geoCode.matches(v)
            else -> false
        }
    }
}

/** Какие правила применять к подписке: свой режим пользователя или профиль провайдера. */
object ProviderRouting {
    /**
     * Возвращает (routingEnabled, профиль). При «Игнорировать маршрутизацию провайдера»
     * (как Ignore routing import в Happ) действует режим пользователя: и профиль, и
     * routing-enable провайдера пропускаются.
     */
    fun resolve(settings: AppSettings, sub: Subscription?): Pair<Boolean, RoutingProfile?> {
        if (sub == null || settings.ignoreProviderRouting) return true to null
        return sub.routingEnabled to sub.routingProfile?.takeIf { sub.routingEnabled }
    }
}

package app.nexo.vpn.data

/**
 * Табличный разбор параметров подписки.
 *
 * Идея как в Happ: каждый простой параметр описывается одной строкой [Field] — список имён
 * (каноническое + алиасы) и то, как записать значение в [MetaBuilder]. Чтобы добавить параметр,
 * достаточно добавить поле в [SubscriptionMeta], поле в [MetaBuilder] и одну строку в [fields].
 *
 * Многосоставные параметры (`subscription-userinfo`, страница продления/сайта) разбираются отдельно.
 */
internal object MetaParams {

    private class MetaBuilder {
        var title = ""
        var updateIntervalHours = 0
        var supportUrl = ""
        var announce = ""
        var sortType = ServerSort.WITHOUT
        var autoConnect = false
        var autoConnectType = AutoConnectType.LASTUSED
        var pingType = PingType.PROXY
        var proxyPingMode = ProxyPingMode.DEFAULT
        var proxyPingTimeoutSec = 0
        var preferredIpType = PreferredIpType.AUTO
        var muxQuic = MuxQuic.REJECT
        var requestTimeoutSec = 0
        var routingEnabled = true
        var pinned = false
        var fallbackUrl = ""
        var subInfoText = ""
        var subInfoColor = ""
        var subInfoButtonText = ""
        var subInfoButtonLink = ""
        var subExpire = false
        var subExpireButtonLink = ""
        var newUrl = ""
        var newDomain = ""
        var excludeRoutes: List<String> = emptyList()
        var autoSwitchOnWifi = AutoSwitchOnWifi.DISABLED
        var autoSwitchOnWifiTimeoutMin = 1
        var dontUseFilter = false
        var perAppMode: PerAppMode? = null
        var perAppPackages: List<String>? = null
        var xrayTunMtu: Int? = null
    }

    private class Field(val keys: List<String>, val apply: (MetaBuilder, String) -> Unit)

    private val sortValues = mapOf(
        "without" to ServerSort.WITHOUT,
        "ping" to ServerSort.PING,
        "alphabet" to ServerSort.ALPHABET,
    )
    private val autoConnectTypes = mapOf(
        "lastused" to AutoConnectType.LASTUSED,
        "lowestdelay" to AutoConnectType.LOWEST_DELAY,
        "random" to AutoConnectType.RANDOM,
    )
    private val pingTypes = mapOf(
        "proxy" to PingType.PROXY,
        "proxy-head" to PingType.PROXY_HEAD,
        "tcp" to PingType.TCP,
        "icmp" to PingType.ICMP,
    )
    private val proxyPingModes = mapOf(
        "default" to ProxyPingMode.DEFAULT,
        "double" to ProxyPingMode.DOUBLE,
        "keepalive" to ProxyPingMode.KEEPALIVE,
    )
    private val preferredIpTypes = mapOf(
        "ipv4" to PreferredIpType.IPV4,
        "ipv6" to PreferredIpType.IPV6,
        "auto" to PreferredIpType.AUTO,
    )
    private val muxQuicValues = mapOf(
        "reject" to MuxQuic.REJECT,
        "allow" to MuxQuic.ALLOW,
        "skip" to MuxQuic.SKIP,
    )
    private val autoSwitchValues = mapOf(
        "disabled" to AutoSwitchOnWifi.DISABLED,
        "push" to AutoSwitchOnWifi.PUSH,
        "switch" to AutoSwitchOnWifi.SWITCH,
        "switch_push" to AutoSwitchOnWifi.SWITCH_PUSH,
    )
    private val perAppModes = mapOf(
        "off" to PerAppMode.OFF,
        "on" to PerAppMode.PROXY_ONLY,
        "bypass" to PerAppMode.BYPASS,
    )

    /** Happ: `true`/`1` включает параметр, любое другое непустое значение выключает. */
    private fun bool(raw: String): Boolean = raw.trim().lowercase() in setOf("1", "true")

    /** Таймауты в секундах: вне диапазона 5–15 считается «не задан» (0). */
    private fun timeoutSec(raw: String): Int = raw.trim().toIntOrNull()?.takeIf { it in 5..15 } ?: 0

    /** Список значений через запятую/пробел/точку с запятой. */
    private fun tokenList(raw: String): List<String> =
        raw.split(',', ' ', ';', '\n', '\t').map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    private val fields: List<Field> = listOf(
        Field(listOf("profile-title")) { b, raw -> b.title = SubscriptionFetcher.decodeTitle(raw) },
        Field(listOf("profile-update-interval")) { b, raw ->
            b.updateIntervalHours = raw.trim().toIntOrNull() ?: 0
        },
        Field(listOf("support-url")) { b, raw -> b.supportUrl = raw.trim() },
        Field(listOf("announce")) { b, raw -> b.announce = SubscriptionFetcher.decodeTitle(raw) },
        // Happ принимает оба написания — это один параметр.
        Field(listOf("subscription-sort-type", "subscriptions-sort-type")) { b, raw ->
            sortValues[raw.trim().lowercase()]?.let { b.sortType = it }
        },
        Field(listOf("subscription-autoconnect")) { b, raw -> b.autoConnect = bool(raw) },
        Field(listOf("subscription-autoconnect-type")) { b, raw ->
            autoConnectTypes[raw.trim().lowercase()]?.let { b.autoConnectType = it }
        },
        Field(listOf("ping-type")) { b, raw -> pingTypes[raw.trim().lowercase()]?.let { b.pingType = it } },
        Field(listOf("proxy-ping-mode")) { b, raw ->
            proxyPingModes[raw.trim().lowercase()]?.let { b.proxyPingMode = it }
        },
        Field(listOf("proxy-ping-timeout")) { b, raw -> b.proxyPingTimeoutSec = timeoutSec(raw) },
        Field(listOf("preferred-ip-type")) { b, raw ->
            preferredIpTypes[raw.trim().lowercase()]?.let { b.preferredIpType = it }
        },
        Field(listOf("mux-quic")) { b, raw -> muxQuicValues[raw.trim().lowercase()]?.let { b.muxQuic = it } },
        Field(listOf("subscription-request-timeout")) { b, raw -> b.requestTimeoutSec = timeoutSec(raw) },
        Field(listOf("routing-enable")) { b, raw -> b.routingEnabled = bool(raw) },
        Field(listOf("subscription-pin")) { b, raw -> b.pinned = bool(raw) },
        Field(listOf("fallback-url")) { b, raw -> b.fallbackUrl = raw.trim() },
        Field(listOf("sub-info-text")) { b, raw ->
            b.subInfoText = raw.trim().takeUnless { it == "0" }.orEmpty().take(200)
        },
        Field(listOf("sub-info-color")) { b, raw -> b.subInfoColor = raw.trim().lowercase() },
        Field(listOf("sub-info-button-text")) { b, raw -> b.subInfoButtonText = raw.trim().take(25) },
        Field(listOf("sub-info-button-link")) { b, raw -> b.subInfoButtonLink = raw.trim() },
        Field(listOf("sub-expire")) { b, raw -> b.subExpire = bool(raw) },
        Field(listOf("sub-expire-button-link")) { b, raw -> b.subExpireButtonLink = raw.trim() },
        Field(listOf("new-url")) { b, raw -> b.newUrl = raw.trim() },
        Field(listOf("new-domain")) { b, raw -> b.newDomain = raw.trim() },
        Field(listOf("exclude-routes-set")) { b, raw -> b.excludeRoutes = tokenList(raw) },
        Field(listOf("exclude-routes")) { b, raw ->
            if (b.excludeRoutes.isEmpty()) b.excludeRoutes = tokenList(raw)
        },
        Field(listOf("autoswitch-on-wifi")) { b, raw ->
            autoSwitchValues[raw.trim().lowercase()]?.let { b.autoSwitchOnWifi = it }
        },
        Field(listOf("autoswitch-on-wifi-timeout")) { b, raw ->
            b.autoSwitchOnWifiTimeoutMin = raw.trim().toIntOrNull()?.takeIf { it in 1..20 } ?: 1
        },
        Field(listOf("dont-use-filter")) { b, raw -> b.dontUseFilter = bool(raw) },
        Field(listOf("per-app-proxy-mode")) { b, raw ->
            perAppModes[raw.trim().lowercase()]?.let { b.perAppMode = it }
        },
        Field(listOf("per-app-proxy-list-set")) { b, raw -> b.perAppPackages = tokenList(raw) },
        Field(listOf("per-app-proxy-list-add")) { b, raw ->
            if (b.perAppPackages == null) b.perAppPackages = tokenList(raw)
        },
        Field(listOf("xray-tun-mtu")) { b, raw ->
            b.xrayTunMtu = raw.trim().toIntOrNull()?.takeIf { it in 68..65535 }
        },
    )

    fun parse(merged: Map<String, String>): SubscriptionMeta {
        val b = MetaBuilder()
        for (field in fields) {
            val raw = field.keys.firstNotNullOfOrNull { k -> merged[k]?.takeIf { it.isNotBlank() } } ?: continue
            field.apply(b, raw)
        }
        val info = SubscriptionFetcher.parseUserInfo(merged["subscription-userinfo"].orEmpty())
        return SubscriptionMeta(
            title = b.title,
            upload = info["upload"] ?: 0,
            download = info["download"] ?: 0,
            total = info["total"] ?: 0,
            expire = info["expire"] ?: 0,
            updateIntervalHours = b.updateIntervalHours,
            supportUrl = b.supportUrl,
            announce = b.announce,
            webPageUrl = SubscriptionFetcher.renewalUrl(merged),
            sortType = b.sortType,
            autoConnect = b.autoConnect,
            autoConnectType = b.autoConnectType,
            pingType = b.pingType,
            proxyPingMode = b.proxyPingMode,
            proxyPingTimeoutSec = b.proxyPingTimeoutSec,
            preferredIpType = b.preferredIpType,
            muxQuic = b.muxQuic,
            requestTimeoutSec = b.requestTimeoutSec,
            routingEnabled = b.routingEnabled,
            pinned = b.pinned,
            fallbackUrl = b.fallbackUrl,
            subInfoText = b.subInfoText,
            subInfoColor = b.subInfoColor,
            subInfoButtonText = b.subInfoButtonText,
            subInfoButtonLink = b.subInfoButtonLink,
            subExpire = b.subExpire,
            subExpireButtonLink = b.subExpireButtonLink,
            newUrl = b.newUrl,
            newDomain = b.newDomain,
            excludeRoutes = b.excludeRoutes,
            autoSwitchOnWifi = b.autoSwitchOnWifi,
            autoSwitchOnWifiTimeoutMin = b.autoSwitchOnWifiTimeoutMin,
            dontUseFilter = b.dontUseFilter,
            perAppMode = b.perAppMode,
            perAppPackages = b.perAppPackages,
            xrayTunMtu = b.xrayTunMtu,
        )
    }
}

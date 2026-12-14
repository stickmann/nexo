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

    /** Happ: `true`/`1` включает параметр, любое другое непустое значение выключает. */
    private fun bool(raw: String): Boolean = raw.trim().lowercase() in setOf("1", "true")

    /** Таймауты в секундах: вне диапазона 5–15 считается «не задан» (0). */
    private fun timeoutSec(raw: String): Int = raw.trim().toIntOrNull()?.takeIf { it in 5..15 } ?: 0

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
        )
    }
}

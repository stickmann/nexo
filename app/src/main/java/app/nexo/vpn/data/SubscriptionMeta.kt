package app.nexo.vpn.data

import kotlinx.serialization.Serializable

/** Сортировка серверов внутри подписки (как в Happ). */
@Serializable
enum class ServerSort(val title: String) {
    WITHOUT("Без сортировки"),
    PING("По задержке"),
    ALPHABET("По алфавиту"),
}

/** Тип авто-подключения при обновлении подписки. */
@Serializable
enum class AutoConnectType { LASTUSED, LOWEST_DELAY, RANDOM }

/** Способ измерения задержки сервера. */
@Serializable
enum class PingType { PROXY, PROXY_HEAD, TCP, ICMP }

/** Режим пинга через прокси. */
@Serializable
enum class ProxyPingMode { DEFAULT, DOUBLE, KEEPALIVE }

/** Предпочитаемая версия IP. */
@Serializable
enum class PreferredIpType { IPV4, IPV6, AUTO }

/** Поведение mux по QUIC-соединениям. */
@Serializable
enum class MuxQuic { REJECT, ALLOW, SKIP }

/**
 * Параметры подписки, полученные от провайдера (HTTP-заголовки и тело `#ключ: значение`).
 * Разбираются таблично через [MetaParams]; это промежуточный результат запроса, он не сериализуется.
 */
data class SubscriptionMeta(
    val title: String = "",
    val upload: Long = 0,
    val download: Long = 0,
    val total: Long = 0,
    /** unix-время в секундах, 0 — бессрочно */
    val expire: Long = 0,
    val updateIntervalHours: Int = 0,
    val supportUrl: String = "",
    val announce: String = "",
    /** Страница продления/оплаты или сайта подписки. */
    val webPageUrl: String = "",
    val sortType: ServerSort = ServerSort.WITHOUT,
    val autoConnect: Boolean = false,
    val autoConnectType: AutoConnectType = AutoConnectType.LASTUSED,
    val pingType: PingType = PingType.PROXY,
    val proxyPingMode: ProxyPingMode = ProxyPingMode.DEFAULT,
    /** 0 — провайдер не задал (использовать дефолт Nexo). */
    val proxyPingTimeoutSec: Int = 0,
    val preferredIpType: PreferredIpType = PreferredIpType.AUTO,
    val muxQuic: MuxQuic = MuxQuic.REJECT,
    /** 0 — провайдер не задал. */
    val requestTimeoutSec: Int = 0,
    /** null — провайдер не прислал routing-enable: сохраняется прежнее значение (как в Happ). */
    val routingEnabled: Boolean? = null,
    /** null — ключа routing нет или он не разобран: сохраняется прежний профиль. */
    val routingProfile: RoutingProfile? = null,
    val pinned: Boolean = false,
    val fallbackUrl: String = "",
    val subInfoText: String = "",
    val subInfoColor: String = "",
    val subInfoButtonText: String = "",
    val subInfoButtonLink: String = "",
    val subExpire: Boolean = false,
    val subExpireButtonLink: String = "",
    val newUrl: String = "",
    val newDomain: String = "",
    val excludeRoutes: List<String> = emptyList(),
    val perAppMode: PerAppMode? = null,
    val perAppPackages: List<String>? = null,
    /** per-app-proxy-list-add: дополняет список приложений пользователя, а не заменяет его. */
    val perAppPackagesAdd: List<String> = emptyList(),
    val xrayTunMtu: Int? = null,
)

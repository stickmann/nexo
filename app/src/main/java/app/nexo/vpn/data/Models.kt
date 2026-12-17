package app.nexo.vpn.data

import kotlinx.serialization.Serializable
import java.util.UUID

@Serializable
enum class Protocol(val title: String) {
    VLESS("VLESS"), VMESS("VMess"), TROJAN("Trojan"), SHADOWSOCKS("Shadowsocks"), SOCKS("SOCKS"),
    WIREGUARD("WireGuard"), HYSTERIA2("Hysteria2"), CUSTOM("Custom")
}

@Serializable
data class ServerProfile(
    val id: String = UUID.randomUUID().toString(),
    val subId: String? = null,
    val remark: String,
    val protocol: Protocol,
    val address: String,
    val port: Int,
    /** UUID для VLESS/VMess, пароль для Trojan/Shadowsocks/SOCKS */
    val secret: String = "",
    /** Имя пользователя для SOCKS */
    val socksUser: String = "",
    /** Пароль обфускации для Hysteria2 (salamander) */
    val obfsPassword: String = "",
    /** Готовый JSON-конфиг Xray (протокол CUSTOM) */
    val customConfig: String = "",
    /** WireGuard: адреса интерфейса через запятую (10.0.0.2/32, fd00::2/128) */
    val wgAddress: String = "",
    /** WireGuard: три байта reserved через запятую (нужны, например, для WARP) */
    val wgReserved: String = "",
    val wgMtu: Int = 0,
    val wgPreSharedKey: String = "",
    val alterId: Int = 0,
    /** VMess: шифр, Shadowsocks: метод, VLESS: encryption */
    val security: String = "",
    val flow: String = "",
    /** tcp, ws, grpc, httpupgrade, xhttp, kcp */
    val network: String = "tcp",
    val headerType: String = "",
    val host: String = "",
    /** path для ws/httpupgrade/xhttp, serviceName для grpc, seed для kcp */
    val path: String = "",
    val mode: String = "",
    /** "", tls, reality */
    val tls: String = "",
    val sni: String = "",
    val alpn: String = "",
    val fingerprint: String = "",
    val publicKey: String = "",
    val shortId: String = "",
    val spiderX: String = "",
    /** Устарел: Xray 26 удалил allowInsecure, хранится только для информации */
    val allowInsecure: Boolean = false,
    /** pinnedPeerCertSha256 (параметр ссылки pcs): SHA-256 сертификата сервера */
    val pinnedCertSha256: String = "",
    /** verifyPeerCertByName (параметр ссылки vcn): имя, по которому проверять сертификат */
    val verifyCertName: String = "",
    val rawLink: String = "",
    /** Доп. подпись под именем сервера (Happ: #title?serverDescription=). */
    val serverDescription: String = "",
) {
    val summary: String
        get() = buildList {
            add(protocol.title)
            when (protocol) {
                Protocol.CUSTOM -> Unit
                Protocol.WIREGUARD -> add("UDP")
                Protocol.HYSTERIA2 -> add("QUIC")
                else -> {
                    if (tls.isNotBlank()) add(tls.uppercase())
                    add(network.uppercase())
                }
            }
        }.joinToString(" · ")
}

@Serializable
data class Subscription(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val url: String,
    val lastUpdated: Long = 0,
    val upload: Long = 0,
    val download: Long = 0,
    val total: Long = 0,
    /** unix-время в секундах, 0 — бессрочно */
    val expire: Long = 0,
    val updateIntervalHours: Int = 0,
    val supportUrl: String = "",
    val announce: String = "",
    /** Страница продления/оплаты: заголовок profile-shop-page-url, иначе profile-web-page-url. */
    val webPageUrl: String = "",
    /** Сортировка серверов (subscription-sort-type / subscriptions-sort-type), как в Happ. */
    val sortType: ServerSort = ServerSort.WITHOUT,
    val autoConnect: Boolean = false,
    val autoConnectType: AutoConnectType = AutoConnectType.LASTUSED,
    val pingType: PingType = PingType.PROXY,
    val proxyPingMode: ProxyPingMode = ProxyPingMode.DEFAULT,
    val proxyPingTimeoutSec: Int = 0,
    val preferredIpType: PreferredIpType = PreferredIpType.AUTO,
    val muxQuic: MuxQuic = MuxQuic.REJECT,
    val requestTimeoutSec: Int = 0,
    val routingEnabled: Boolean = true,
    /** Профиль маршрутизации от провайдера (ключ routing); сохраняется, если в новом ответе его нет. */
    val routingProfile: RoutingProfile? = null,
    val pinned: Boolean = false,
    val fallbackUrl: String = "",
    val subInfoText: String = "",
    val subInfoColor: String = "",
    val subInfoButtonText: String = "",
    val subInfoButtonLink: String = "",
    val subExpire: Boolean = false,
    val subExpireButtonLink: String = "",
    val excludeRoutes: List<String> = emptyList(),
    val perAppMode: PerAppMode? = null,
    val perAppPackages: List<String>? = null,
    val perAppPackagesAdd: List<String> = emptyList(),
    val xrayTunMtu: Int? = null,
) {
    val used: Long get() = upload + download
}

/** Кнопка «Продлить подписку»: адрес и срочность. */
object RenewalPolicy {
    /** Открываем только https и ссылки Telegram — через кнопку нельзя открыть что-то постороннее. */
    fun safeUrl(raw: String): String? {
        val url = raw.trim()
        val scheme = url.substringBefore(':', "").lowercase()
        val ok = when (scheme) {
            "https" -> runCatching { java.net.URI(url).host }.getOrNull()?.isNotBlank() == true
            "tg" -> url.length > 5
            else -> false
        }
        return url.takeIf { ok }
    }

    /** Пора продлевать: меньше 3 дней, уже истекла или израсходовано 90% трафика. */
    fun isUrgent(sub: Subscription, nowMs: Long = System.currentTimeMillis()): Boolean {
        val expiring = sub.expire > 0 && sub.expire * 1000 - nowMs < 3 * 86_400_000L
        val trafficLow = sub.total > 0 && sub.used >= sub.total * 0.9
        return expiring || trafficLow
    }
}

@Serializable
enum class RoutingMode(val title: String, val hint: String) {
    GLOBAL("Глобально", "Весь трафик через VPN"),
    BYPASS_LAN("Обход локальных сетей", "Локальные адреса — напрямую"),
    BYPASS_RU("Обход РФ", "Российские сайты и IP — напрямую, остальное через VPN"),
}

@Serializable
enum class PerAppMode(val title: String) {
    OFF("Выключено (все приложения)"),
    PROXY_ONLY("Только выбранные через VPN"),
    BYPASS("Выбранные в обход VPN"),
}

@Serializable
data class AppSettings(
    // По умолчанию российские сайты — напрямую (как в Happ): многие из них не пускают зарубежные IP
    val routing: RoutingMode = RoutingMode.BYPASS_RU,
    val dns: String = "1.1.1.1, 8.8.8.8",
    val ipv6: Boolean = false,
    val mux: Boolean = false,
    val autoUpdateSubs: Boolean = true,
    val perAppMode: PerAppMode = PerAppMode.OFF,
    val perAppPackages: Set<String> = emptySet(),
    val pingUrl: String = "https://www.gstatic.com/generate_204",
    /** Свой User-Agent для подписок; пусто — «Nexo/<версия приложения>» (см. effectiveUserAgent). */
    val userAgent: String = "",
    /** уровень журнала ядра: none, error, warning, info, debug */
    val logLevel: String = "warning",
    /** Проверять новые версии приложения при запуске (не чаще раза в 12 часов). */
    val checkAppUpdates: Boolean = true,
    /** Не применять маршрутизацию из подписки (как Ignore routing import в Happ). */
    val ignoreProviderRouting: Boolean = false,
    /** Перезапускать ядро при смене сети (Wi-Fi ↔ мобильная), чтобы соединение не «зависало». */
    val reconnectOnNetworkChange: Boolean = true,
    /** Способ проверки задержки: как у провайдера (ping-type), через прокси или TCP. */
    val pingType: PingSetting = PingSetting.AUTO,
)

/** User-Agent для запросов подписок: свой или «Nexo/<текущая версия>». */
val AppSettings.effectiveUserAgent: String
    get() = userAgent.trim().takeUnless { it.isEmpty() || it in LEGACY_USER_AGENTS } ?: defaultUserAgent()

fun defaultUserAgent(): String = "Nexo/${app.nexo.vpn.BuildConfig.VERSION_NAME}"

/** Прежние значения по умолчанию: у старых установок они сохранены в настройках и заменяются текущим. */
private val LEGACY_USER_AGENTS = setOf("NexoVPN/1.0")

@Serializable
data class AppState(
    val servers: List<ServerProfile> = emptyList(),
    val subscriptions: List<Subscription> = emptyList(),
    val settings: AppSettings = AppSettings(),
    val selectedId: String? = null,
    /** Время последней проверки обновлений приложения, мс. */
    val lastAppUpdateCheck: Long = 0,
) {
    val selected: ServerProfile?
        get() = servers.firstOrNull { it.id == selectedId } ?: servers.firstOrNull()
}


/** Prevents stale subscription responses from resurrecting deleted or edited subscriptions. */
object SubscriptionUpdatePolicy {
    /**
     * Интервал обновления: если провайдер в этот раз его не прислал (0), остаётся прежний.
     * Так ведёт себя Happ 4.13.0: при пропуске ключа сохранился интервал 6 ч (реверс, этап 17).
     */
    fun updateInterval(previous: Int, received: Int): Int = if (received > 0) received else previous

    fun canApply(current: Subscription?, requested: Subscription): Boolean =
        current != null && current.id == requested.id && current.url == requested.url

    /** Новый адрес подписки из new-url / new-domain; null — изменения нет или адрес недопустим. */
    fun resolveUrlChange(currentUrl: String, newUrl: String, newDomain: String): String? {
        val target = when {
            newUrl.isNotBlank() -> newUrl.trim()
            // new-domain — только имя хоста (с портом): путь, «@» или «?» в нём подменили бы адрес целиком
            newDomain.isNotBlank() -> {
                val d = newDomain.trim()
                if (!Regex("""^[A-Za-z0-9.-]+(:\d{1,5})?$""").matches(d)) return null
                replaceDomain(currentUrl, d)
            }
            else -> return null
        }
        if (target == currentUrl) return null
        if (!SubscriptionFetcher.isSupportedUrl(target)) return null
        return target
    }

    private fun replaceDomain(url: String, newDomain: String): String {
        val u = runCatching { java.net.URI(url) }.getOrNull() ?: return url
        val port = if (u.port != -1 && ':' !in newDomain) ":${u.port}" else ""
        return "${u.scheme}://$newDomain$port${u.rawPath.orEmpty()}${u.rawQuery?.let { "?$it" }.orEmpty()}"
    }
}

/** Policy helpers for per-application VPN routing. */
object PerAppPolicy {
    /**
     * Режим раздельного туннелирования с учётом параметров провайдера (per-app-proxy-*):
     * провайдер может задать режим и список (`-list-set`) или дополнить список пользователя
     * (`-list-add`). Если в итоге «только выбранные через VPN», а ни одно из этих приложений
     * не установлено, остаются настройки пользователя — подключение не должно ломаться.
     */
    fun effective(
        settings: AppSettings,
        sub: Subscription?,
        isInstalled: (String) -> Boolean,
    ): Pair<PerAppMode, Set<String>> {
        val user = settings.perAppMode to settings.perAppPackages
        if (sub == null || (sub.perAppMode == null && sub.perAppPackages == null && sub.perAppPackagesAdd.isEmpty())) {
            return user
        }
        val mode = sub.perAppMode ?: settings.perAppMode
        val pkgs = (sub.perAppPackages?.toSet() ?: settings.perAppPackages) + sub.perAppPackagesAdd
        if (mode == PerAppMode.PROXY_ONLY && pkgs.none(isInstalled)) return user
        return mode to pkgs
    }

    /**
     * Android's VpnService.Builder treats an absent allowlist as "all applications".
     * Reject an empty effective allowlist rather than accidentally widening the VPN scope.
     */
    fun requireProxyOnlyPackages(packages: Set<String>, ownPackage: String): List<String> {
        val selected = packages.filter { it.isNotBlank() && it != ownPackage }.distinct()
        require(selected.isNotEmpty()) {
            "Выберите хотя бы одно приложение для режима «Только выбранные через VPN»"
        }
        return selected
    }
}

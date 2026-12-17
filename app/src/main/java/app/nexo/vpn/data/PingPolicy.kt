package app.nexo.vpn.data

import kotlinx.serialization.Serializable

/** Выбор пользователя: как проверять задержку. */
@Serializable
enum class PingSetting(val title: String, val hint: String) {
    AUTO("Как у провайдера", "Способ задаёт подписка (ping-type), по умолчанию — через прокси"),
    PROXY("Через прокси", "Реальный запрос через сервер: точно, но медленнее"),
    TCP("TCP", "Только соединение с сервером: быстро, но не проверяет, что прокси работает"),
}

/** Как фактически мерить задержку конкретного сервера. */
enum class PingMethod { PROXY, TCP }

object PingPolicy {
    /** Таймаут TCP-пинга и прокси-пинга по умолчанию, если провайдер не задал proxy-ping-timeout. */
    const val DEFAULT_TCP_TIMEOUT_MS = 3_000
    const val DEFAULT_PROXY_TIMEOUT_MS = 10_000

    fun method(setting: PingSetting, sub: Subscription?, server: ServerProfile): PingMethod {
        val wanted = when (setting) {
            PingSetting.PROXY -> PingMethod.PROXY
            PingSetting.TCP -> PingMethod.TCP
            PingSetting.AUTO -> when (sub?.pingType) {
                // ICMP приложению без root недоступен: ближайшая замена — TCP-соединение с сервером
                PingType.TCP, PingType.ICMP -> PingMethod.TCP
                else -> PingMethod.PROXY
            }
        }
        // TCP-пинг возможен только для TCP-серверов с известным адресом
        val tcpPossible = server.protocol !in setOf(Protocol.WIREGUARD, Protocol.HYSTERIA2, Protocol.CUSTOM) &&
            server.network != "kcp" && server.address.isNotBlank() && server.port in 1..65535
        return if (wanted == PingMethod.TCP && tcpPossible) PingMethod.TCP else PingMethod.PROXY
    }

    /**
     * Сколько раз мерить через прокси: в режимах double и keepalive первый замер включает
     * установку соединения (TLS, REALITY), поэтому учитывается второй.
     */
    fun proxyAttempts(sub: Subscription?): Int = when (sub?.proxyPingMode) {
        ProxyPingMode.DOUBLE, ProxyPingMode.KEEPALIVE -> 2
        else -> 1
    }

    fun timeoutMs(method: PingMethod, sub: Subscription?): Int {
        val provider = (sub?.proxyPingTimeoutSec ?: 0) * 1000
        return when (method) {
            PingMethod.TCP -> if (provider > 0) minOf(provider, DEFAULT_TCP_TIMEOUT_MS) else DEFAULT_TCP_TIMEOUT_MS
            PingMethod.PROXY -> if (provider > 0) provider else DEFAULT_PROXY_TIMEOUT_MS
        }
    }
}

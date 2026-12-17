package app.nexo.vpn.data

import org.junit.Assert.assertEquals
import org.junit.Test

class PingPolicyTest {
    private val vless = ServerProfile(remark = "v", protocol = Protocol.VLESS, address = "example.com", port = 443)
    private val hy2 = ServerProfile(remark = "h", protocol = Protocol.HYSTERIA2, address = "example.com", port = 443)
    private fun sub(type: PingType = PingType.PROXY, mode: ProxyPingMode = ProxyPingMode.DEFAULT, timeout: Int = 0) =
        Subscription(name = "s", url = "https://s", pingType = type, proxyPingMode = mode, proxyPingTimeoutSec = timeout)

    @Test
    fun autoFollowsProvider() {
        assertEquals(PingMethod.TCP, PingPolicy.method(PingSetting.AUTO, sub(PingType.TCP), vless))
        assertEquals(PingMethod.TCP, PingPolicy.method(PingSetting.AUTO, sub(PingType.ICMP), vless))
        assertEquals(PingMethod.PROXY, PingPolicy.method(PingSetting.AUTO, sub(PingType.PROXY_HEAD), vless))
        assertEquals(PingMethod.PROXY, PingPolicy.method(PingSetting.AUTO, null, vless))
    }

    @Test
    fun userChoiceWinsOverProvider() {
        assertEquals(PingMethod.PROXY, PingPolicy.method(PingSetting.PROXY, sub(PingType.TCP), vless))
        assertEquals(PingMethod.TCP, PingPolicy.method(PingSetting.TCP, sub(PingType.PROXY), vless))
    }

    @Test
    fun udpServersFallBackToProxy() {
        assertEquals(PingMethod.PROXY, PingPolicy.method(PingSetting.TCP, null, hy2))
        assertEquals(PingMethod.PROXY, PingPolicy.method(PingSetting.TCP, null, vless.copy(network = "kcp")))
    }

    @Test
    fun attemptsAndTimeouts() {
        assertEquals(1, PingPolicy.proxyAttempts(sub()))
        assertEquals(2, PingPolicy.proxyAttempts(sub(mode = ProxyPingMode.DOUBLE)))
        assertEquals(10_000, PingPolicy.timeoutMs(PingMethod.PROXY, null))
        assertEquals(5_000, PingPolicy.timeoutMs(PingMethod.PROXY, sub(timeout = 5)))
        assertEquals(3_000, PingPolicy.timeoutMs(PingMethod.TCP, sub(timeout = 12)))
        assertEquals(2_000, PingPolicy.timeoutMs(PingMethod.TCP, sub(timeout = 2)))
    }
}

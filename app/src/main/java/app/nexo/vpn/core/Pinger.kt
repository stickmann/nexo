package app.nexo.vpn.core

import android.util.Log
import app.nexo.vpn.data.AppSettings
import app.nexo.vpn.data.PingMethod
import app.nexo.vpn.data.PingPolicy
import app.nexo.vpn.data.ServerProfile
import app.nexo.vpn.data.Subscription
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import libv2ray.Libv2ray
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket

/** Замер задержки сервера способом, который выбрали пользователь или провайдер. */
object Pinger {
    private const val TAG = "Nexo"

    /** Задержка в мс или -1, если сервер не ответил. */
    suspend fun measure(p: ServerProfile, settings: AppSettings, sub: Subscription?): Long {
        val method = PingPolicy.method(settings.pingType, sub, p)
        val timeout = PingPolicy.timeoutMs(method, sub)
        return when (method) {
            PingMethod.TCP -> tcp(p.address, p.port, timeout)
            PingMethod.PROXY -> {
                var result = -1L
                repeat(PingPolicy.proxyAttempts(sub)) {
                    result = proxy(p, settings, timeout)
                    if (result <= 0) return -1L
                }
                result
            }
        }
    }

    private suspend fun proxy(p: ServerProfile, settings: AppSettings, timeoutMs: Int): Long = coroutineScope {
        // Нативный вызов нельзя прервать: по таймауту перестаём ждать, а сам вызов завершится позже
        val call = async(Dispatchers.IO) {
            runCatching { Libv2ray.measureOutboundDelay(XrayConfigBuilder.buildForPing(p, settings), settings.pingUrl) }
                .onFailure { Log.w(TAG, "ping ${p.remark}: ${it.message}") }
                .getOrDefault(-1L)
        }
        val d = withTimeoutOrNull(timeoutMs.toLong()) { call.await() }
        if (d == null) Log.w(TAG, "ping ${p.remark}: timeout ${timeoutMs} ms")
        if (d != null && d > 0) d else -1L
    }

    /** Время установки TCP-соединения; DNS разрешается заранее и в замер не входит. */
    private suspend fun tcp(host: String, port: Int, timeoutMs: Int): Long = withContext(Dispatchers.IO) {
        runCatching {
            val addr = InetAddress.getByName(host)
            Socket().use { s ->
                val start = System.nanoTime()
                s.connect(InetSocketAddress(addr, port), timeoutMs)
                ((System.nanoTime() - start) / 1_000_000).coerceAtLeast(1)
            }
        }.onFailure { Log.w(TAG, "tcp ping $host:$port: ${it.message}") }.getOrDefault(-1L)
    }
}

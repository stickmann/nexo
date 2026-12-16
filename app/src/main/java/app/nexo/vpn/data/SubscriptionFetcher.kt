package app.nexo.vpn.data

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.Settings
import app.nexo.vpn.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

class FetchResult(
    val servers: List<ServerProfile>,
    val meta: SubscriptionMeta,
)

/** Сервер подписки ответил кодом, отличным от 2xx. */
class SubscriptionHttpException(val code: Int) : java.io.IOException("HTTP $code")

/** В ответе нет ни одной поддерживаемой ссылки. */
class EmptySubscriptionException : IllegalStateException("В подписке нет поддерживаемых серверов")

/**
 * Загружает подписку и поддерживает стандартные заголовки панелей.
 * Device metadata is opt-in and is never forwarded to a different redirect origin.
 */
object SubscriptionFetcher {

    private const val MAX_REDIRECTS = 5
    internal const val MAX_RESPONSE_BYTES = 2 * 1024 * 1024
    internal const val MAX_PROFILES = 500

    suspend fun fetch(
        context: Context,
        url: String,
        subId: String,
        userAgent: String,
        requestTimeoutSec: Int = 0,
        fallbackUrl: String = "",
    ): FetchResult = withContext(Dispatchers.IO) {
        // Резервный URL подписки (fallback-url): при неудаче основного пробуем запасной.
        val urls = buildList {
            add(url)
            fallbackUrl.trim().takeIf { it.isNotBlank() && it != url }?.let(::add)
        }
        var lastError: Exception? = null
        for (u in urls) {
            try {
                return@withContext fetchOnce(context, u, subId, userAgent, requestTimeoutSec)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw lastError ?: EmptySubscriptionException()
    }

    private suspend fun fetchOnce(
        context: Context,
        url: String,
        subId: String,
        userAgent: String,
        requestTimeoutSec: Int,
    ): FetchResult {
        val conn = openConnection(context, url, userAgent, requestTimeoutSec)
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw SubscriptionHttpException(code)
            val declaredLength = conn.contentLengthLong
            if (declaredLength > MAX_RESPONSE_BYTES) {
                error("Subscription response exceeds the 2 MiB limit")
            }
            val body = conn.inputStream.use { input ->
                String(readBounded(input, MAX_RESPONSE_BYTES), Charsets.UTF_8)
            }

            val httpHeaders = mutableMapOf<String, String>()
            conn.headerFields.forEach { (k, v) ->
                if (k != null && v.isNotEmpty()) httpHeaders[k] = v.first()
            }
            val meta = MetaParams.parse(mergeMeta(httpHeaders, body))
            var servers = LinkParser.parseManyLimited(body, subId, MAX_PROFILES)
            if (servers.isEmpty()) {
                servers = LinkParser.parseCustomConfigs(body, subId, MAX_PROFILES)
            }
            if (servers.isEmpty()) throw EmptySubscriptionException()

            return FetchResult(servers = servers, meta = meta)
        } finally {
            conn.disconnect()
        }
    }


    /** Read at most [maxBytes], including when the server omits Content-Length. */
    internal fun readBounded(input: java.io.InputStream, maxBytes: Int): ByteArray {
        require(maxBytes >= 0) { "maxBytes must not be negative" }
        val output = java.io.ByteArrayOutputStream(minOf(maxBytes, 8192))
        val buffer = ByteArray(8192)
        var total = 0
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            if (count == 0) continue
            if (count > maxBytes - total) {
                error("Subscription response exceeds the configured size limit")
            }
            output.write(buffer, 0, count)
            total += count
        }
        return output.toByteArray()
    }

    private fun openConnection(
        context: Context,
        rawUrl: String,
        userAgent: String,
        requestTimeoutSec: Int,
    ): HttpURLConnection {
        val initial = URL(rawUrl)
        validateHttpUrl(initial)
        var current = initial

        for (redirect in 0..MAX_REDIRECTS) {
            val conn = current.openConnection() as? HttpURLConnection
                ?: error("Unsupported subscription URL")
            conn.connectTimeout = 15_000
            conn.readTimeout = if (requestTimeoutSec > 0) requestTimeoutSec * 1000 else 20_000
            conn.instanceFollowRedirects = false
            conn.setRequestProperty("User-Agent", userAgent.ifBlank { defaultUserAgent() })
            conn.setRequestProperty("Accept", "*/*")

            // Данные устройства (HWID для лимита устройств у провайдера) передаются всегда,
            // но только исходному адресу подписки: перенаправление на другой host/порт/схему их не получает.
            if (shouldSendDeviceInfo(initial, current)) {
                conn.setRequestProperty("x-hwid", hwid(context))
                conn.setRequestProperty("x-device-os", "Android")
                conn.setRequestProperty("x-ver-os", Build.VERSION.RELEASE)
                conn.setRequestProperty("x-device-model", Build.MODEL)
            }

            val code = conn.responseCode
            if (code !in REDIRECT_CODES) return conn

            val location = conn.getHeaderField("Location")
                ?: run { conn.disconnect(); error("Redirect without Location header") }
            if (redirect == MAX_REDIRECTS) {
                conn.disconnect()
                error("Too many subscription redirects")
            }

            val next = try {
                URL(current, location)
            } catch (e: Exception) {
                conn.disconnect()
                throw IllegalArgumentException("Invalid subscription redirect", e)
            }
            try {
                validateHttpUrl(next)
                if (current.protocol.equals("https", true) && next.protocol.equals("http", true)) {
                    error("HTTPS subscription cannot redirect to HTTP")
                }
            } catch (e: Exception) {
                conn.disconnect()
                throw e
            }
            conn.disconnect()
            current = next
        }
        error("Too many subscription redirects")
    }

    /** Разрешены ли подписки по HTTP: только в отладочной сборке. */
    internal var allowCleartext: Boolean = BuildConfig.ALLOW_CLEARTEXT_SUBSCRIPTIONS

    fun isSupportedUrl(raw: String): Boolean =
        runCatching { validateHttpUrl(URL(raw.trim())) }.isSuccess

    internal fun validateHttpUrl(url: URL) {
        require(url.protocol.equals("http", true) || url.protocol.equals("https", true)) {
            "Only HTTP(S) subscription URLs are supported"
        }
        require(allowCleartext || url.protocol.equals("https", true)) {
            "Подписки по HTTP не поддерживаются: нужен адрес https://"
        }
        require(!url.host.isNullOrBlank() && url.userInfo == null) { "Invalid subscription URL" }
    }

    internal fun shouldSendDeviceInfo(initial: URL, current: URL): Boolean = sameOrigin(initial, current)

    private fun sameOrigin(a: URL, b: URL): Boolean =
        a.protocol.equals(b.protocol, true) &&
            a.host.equals(b.host, true) &&
            effectivePort(a) == effectivePort(b)

    private fun effectivePort(url: URL): Int =
        if (url.port != -1) url.port else if (url.protocol.equals("https", true)) 443 else 80

    private val REDIRECT_CODES = setOf(
        HttpURLConnection.HTTP_MOVED_PERM,
        HttpURLConnection.HTTP_MOVED_TEMP,
        HttpURLConnection.HTTP_SEE_OTHER,
        307,
        308,
    )

    /**
     * Адрес для кнопки «Продлить подписку»: отдельный заголовок profile-shop-page-url (магазин/оплата),
     * а если его нет — profile-web-page-url (страница подписки, его отдают Remnawave и другие панели).
     */
    internal fun renewalUrl(headers: Map<String, String>): String =
        listOf("profile-shop-page-url", "profile-web-page-url")
            .firstNotNullOfOrNull { headers[it]?.trim()?.takeIf(String::isNotEmpty) }
            .orEmpty()

    /**
     * Объединяет параметры подписки из HTTP-заголовков и тела (строки `#ключ: значение`).
     * Приоритет как в Happ: значение из тела подписки важнее заголовка — если панель прислала
     * параметр и в заголовке, и в теле, побеждает значение из тела.
     */
    internal fun mergeMeta(httpHeaders: Map<String, String>, body: String): Map<String, String> {
        val merged = HashMap<String, String>()
        httpHeaders.forEach { (k, v) -> merged[k.lowercase()] = v }
        LinkParser.decodeMaybeBase64(body).lineSequence()
            .filter { it.startsWith("#") && it.contains(':') }
            .forEach { line ->
                val key = line.removePrefix("#").substringBefore(':').trim().lowercase()
                merged[key] = line.substringAfter(':').trim()
            }
        return merged
    }

    fun defaultName(url: String): String =
        runCatching { Uri.parse(url).host }.getOrNull() ?: "Подписка"

    internal fun decodeTitle(v: String): String =
        if (v.startsWith("base64:")) runCatching { LinkParser.base64(v.removePrefix("base64:")) }.getOrDefault(v)
        else v

    internal fun parseUserInfo(v: String): Map<String, Long> =
        v.split(';').mapNotNull {
            val k = it.substringBefore('=').trim().lowercase()
            val n = it.substringAfter('=', "").trim().toDoubleOrNull()?.toLong()
            if (k.isEmpty() || n == null) null else k to n
        }.toMap()

    @SuppressLint("HardwareIds")
    private fun hwid(context: Context): String =
        Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID) ?: "unknown"
}

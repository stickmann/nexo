package app.nexo.vpn.data

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.Settings
import app.nexo.vpn.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

class FetchResult(
    val servers: List<ServerProfile>,
    val title: String?,
    val upload: Long,
    val download: Long,
    val total: Long,
    val expire: Long,
    val updateIntervalHours: Int,
    val supportUrl: String,
    val announce: String,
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
        sendDeviceInfo: Boolean = false,
    ): FetchResult = withContext(Dispatchers.IO) {
        val conn = openConnection(context, url, userAgent, sendDeviceInfo)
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

            val headers = mutableMapOf<String, String>()
            conn.headerFields.forEach { (k, v) ->
                if (k != null && v.isNotEmpty()) headers[k.lowercase()] = v.first()
            }
            LinkParser.decodeMaybeBase64(body).lineSequence()
                .filter { it.startsWith("#") && it.contains(':') }
                .forEach {
                    val key = it.removePrefix("#").substringBefore(':').trim().lowercase()
                    headers.putIfAbsent(key, it.substringAfter(':').trim())
                }

            val info = parseUserInfo(headers["subscription-userinfo"].orEmpty())
            val servers = LinkParser.parseManyLimited(body, subId, MAX_PROFILES)
            if (servers.isEmpty()) throw EmptySubscriptionException()

            FetchResult(
                servers = servers,
                title = headers["profile-title"]?.let(::decodeTitle)?.takeIf { it.isNotBlank() },
                upload = info["upload"] ?: 0,
                download = info["download"] ?: 0,
                total = info["total"] ?: 0,
                expire = info["expire"] ?: 0,
                updateIntervalHours = headers["profile-update-interval"]?.trim()?.toIntOrNull() ?: 0,
                supportUrl = headers["support-url"].orEmpty(),
                announce = headers["announce"]?.let(::decodeTitle).orEmpty(),
            )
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
        sendDeviceInfo: Boolean,
    ): HttpURLConnection {
        val initial = URL(rawUrl)
        validateHttpUrl(initial)
        var current = initial

        for (redirect in 0..MAX_REDIRECTS) {
            val conn = current.openConnection() as? HttpURLConnection
                ?: error("Unsupported subscription URL")
            conn.connectTimeout = 15_000
            conn.readTimeout = 20_000
            conn.instanceFollowRedirects = false
            conn.setRequestProperty("User-Agent", userAgent.ifBlank { "NexoVPN/${BuildConfig.VERSION_NAME}" })
            conn.setRequestProperty("Accept", "*/*")

            // Device identifiers are sent only after explicit opt-in and only to the
            // original origin. A redirect to another host/port/scheme never receives them.
            if (shouldSendDeviceInfo(sendDeviceInfo, initial, current)) {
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

    internal fun shouldSendDeviceInfo(optedIn: Boolean, initial: URL, current: URL): Boolean =
        optedIn && sameOrigin(initial, current)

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
     * Панели с лимитом устройств (например, Remnawave) отказывают или отдают пустую подписку,
     * если клиент не прислал HWID. В этом случае стоит предложить включить передачу данных устройства.
     */
    fun mayNeedDeviceInfo(error: Throwable, sendDeviceInfo: Boolean): Boolean =
        !sendDeviceInfo && (
            (error is SubscriptionHttpException && error.code in 400..499) ||
                error is EmptySubscriptionException
            )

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

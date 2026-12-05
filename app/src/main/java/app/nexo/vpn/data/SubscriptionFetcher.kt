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

/**
 * Загружает подписку. Понимает стандартные заголовки панелей (Marzban, 3x-ui, Remnawave и др.):
 * profile-title, subscription-userinfo, profile-update-interval, support-url, announce.
 */
object SubscriptionFetcher {

    suspend fun fetch(context: Context, url: String, subId: String, userAgent: String): FetchResult =
        withContext(Dispatchers.IO) {
            val conn = URL(url).openConnection() as HttpURLConnection
            try {
                conn.connectTimeout = 15_000
                conn.readTimeout = 20_000
                conn.instanceFollowRedirects = true
                conn.setRequestProperty("User-Agent", userAgent.ifBlank { "NexoVPN/${BuildConfig.VERSION_NAME}" })
                conn.setRequestProperty("Accept", "*/*")
                conn.setRequestProperty("x-hwid", hwid(context))
                conn.setRequestProperty("x-device-os", "Android")
                conn.setRequestProperty("x-ver-os", Build.VERSION.RELEASE)
                conn.setRequestProperty("x-device-model", Build.MODEL)

                val code = conn.responseCode
                if (code !in 200..299) error("HTTP $code")
                val body = conn.inputStream.bufferedReader().use { it.readText() }

                val headers = mutableMapOf<String, String>()
                conn.headerFields.forEach { (k, v) -> if (k != null && v.isNotEmpty()) headers[k.lowercase()] = v.first() }
                // Некоторые панели дублируют метаданные строками вида "#profile-title: ..." в теле
                LinkParser.decodeMaybeBase64(body).lineSequence()
                    .filter { it.startsWith("#") && it.contains(':') }
                    .forEach {
                        val key = it.removePrefix("#").substringBefore(':').trim().lowercase()
                        headers.putIfAbsent(key, it.substringAfter(':').trim())
                    }

                val info = parseUserInfo(headers["subscription-userinfo"].orEmpty())
                val servers = LinkParser.parseMany(body, subId)
                if (servers.isEmpty()) error("В подписке нет поддерживаемых серверов")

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

    fun defaultName(url: String): String = runCatching { Uri.parse(url).host }.getOrNull() ?: "Подписка"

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

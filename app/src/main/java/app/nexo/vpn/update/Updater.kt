package app.nexo.vpn.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import app.nexo.vpn.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

/** Новая версия из GitHub Releases. */
data class AppRelease(
    val version: String,
    val notes: String,
    val apkUrl: String,
    val apkName: String,
    val size: Long,
    /** SHA-256 файла из GitHub (поле digest), если есть. */
    val sha256: String?,
    val pageUrl: String,
)

/**
 * Обновление внутри приложения: проверка последнего релиза на GitHub, загрузка APK под
 * архитектуру устройства и запуск системного установщика. Android установит обновление,
 * только если оно подписано тем же ключом, что и установленное приложение.
 */
object Updater {
    const val REPO = "stickmann/nexo"
    private const val API = "https://api.github.com/repos/$REPO/releases/latest"
    private const val MAX_APK = 200L * 1024 * 1024
    private val allowedHosts = setOf("github.com", "api.github.com", "objects.githubusercontent.com",
        "release-assets.githubusercontent.com")

    /** Последний релиз, если он новее установленной версии; null — обновлений нет. */
    suspend fun check(current: String = BuildConfig.VERSION_NAME): AppRelease? = withContext(Dispatchers.IO) {
        val body = get(URL(API)).use { it.readBytes().toString(Charsets.UTF_8) }
        parseRelease(body, Build.SUPPORTED_ABIS.toList())?.takeIf { isNewer(it.version, current) }
    }

    fun parseRelease(json: String, abis: List<String>): AppRelease? {
        val o = JSONObject(json)
        if (o.optBoolean("draft") || o.optBoolean("prerelease")) return null
        val version = o.optString("tag_name").removePrefix("v").ifBlank { return null }
        val assets = o.optJSONArray("assets") ?: return null
        val apks = (0 until assets.length()).map { assets.getJSONObject(it) }
            .filter { it.optString("name").endsWith(".apk") }
        val name = pickAsset(apks.map { it.getString("name") }, abis) ?: return null
        val a = apks.first { it.getString("name") == name }
        return AppRelease(
            version = version,
            notes = o.optString("body").trim(),
            apkUrl = a.getString("browser_download_url"),
            apkName = name,
            size = a.optLong("size"),
            sha256 = a.optString("digest").takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:"),
            pageUrl = o.optString("html_url"),
        )
    }

    /** APK под основную архитектуру устройства, иначе универсальный. */
    fun pickAsset(names: List<String>, abis: List<String>): String? {
        // Архитектура — отдельная часть имени: «x86» не должно совпасть с «x86_64»
        fun has(name: String, part: String) = Regex("(^|[-_.])${Regex.escape(part)}([-.]|$)").containsMatchIn(name)
        for (abi in abis) names.firstOrNull { has(it, abi) }?.let { return it }
        return names.firstOrNull { has(it, "universal") }
    }

    /** Сравнение версий вида 1.2.3 (суффиксы вроде -beta игнорируются). */
    fun isNewer(remote: String, local: String): Boolean {
        fun parts(v: String) = v.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
        val r = parts(remote); val l = parts(local)
        for (i in 0 until maxOf(r.size, l.size)) {
            val d = r.getOrElse(i) { 0 } - l.getOrElse(i) { 0 }
            if (d != 0) return d > 0
        }
        return false
    }

    suspend fun download(ctx: Context, release: AppRelease, onProgress: (Float) -> Unit): File =
        withContext(Dispatchers.IO) {
            val dir = File(ctx.cacheDir, "updates").apply { mkdirs() }
            dir.listFiles()?.forEach { it.delete() } // старые загрузки
            val target = File(dir, "nexo-${release.version}.apk")
            val tmp = File(dir, "${target.name}.part")
            val md = MessageDigest.getInstance("SHA-256")
            get(URL(release.apkUrl)).use { input ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        coroutineContext.ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        done += n
                        if (done > MAX_APK) throw IOException("Файл обновления слишком большой")
                        out.write(buf, 0, n)
                        md.update(buf, 0, n)
                        if (release.size > 0) onProgress((done.toFloat() / release.size).coerceAtMost(1f))
                    }
                }
            }
            val hash = md.digest().joinToString("") { "%02x".format(it) }
            if (release.sha256 != null && !hash.equals(release.sha256, ignoreCase = true)) {
                tmp.delete()
                throw IOException("Файл обновления повреждён (контрольная сумма не совпала)")
            }
            if (!tmp.renameTo(target)) throw IOException("Не удалось сохранить обновление")
            target
        }

    /** Разрешена ли установка из этого приложения (Android 8+ спрашивает пользователя). */
    fun canInstall(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || ctx.packageManager.canRequestPackageInstalls()

    fun openInstallPermission(ctx: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ctx.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    fun install(ctx: Context, apk: File) {
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.updates", apk)
        ctx.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    /** GET только по HTTPS и только к GitHub; редиректы проверяются вручную. */
    private fun get(start: URL): java.io.InputStream {
        var url = start
        repeat(5) {
            require(url.protocol == "https" && url.host in allowedHosts) { "Недопустимый адрес обновления: ${url.host}" }
            val c = url.openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = 15_000
            c.readTimeout = 30_000
            c.setRequestProperty("Accept", if (url.host == "api.github.com") "application/vnd.github+json" else "application/octet-stream")
            c.setRequestProperty("User-Agent", "Nexo/${BuildConfig.VERSION_NAME}")
            when (val code = c.responseCode) {
                in 200..299 -> return c.inputStream
                301, 302, 303, 307, 308 -> {
                    val loc = c.getHeaderField("Location") ?: throw IOException("HTTP $code без адреса")
                    c.disconnect()
                    url = URL(url, loc)
                }
                404 -> throw IOException("Релизы не найдены")
                else -> throw IOException("HTTP $code")
            }
        }
        throw IOException("Слишком много перенаправлений")
    }
}

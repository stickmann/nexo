package app.nexo.vpn.core

import android.content.Context
import android.util.Log
import java.io.File

/** Копирует geoip.dat / geosite.dat из assets в каталог ядра (если они собраны в APK). */
object Geo {
    private val files = listOf("geoip.dat", "geosite.dat")

    fun prepare(context: Context) {
        Thread {
            val assets = runCatching { context.assets.list("")?.toSet() }.getOrNull().orEmpty()
            for (name in files) {
                if (name !in assets) continue
                runCatching {
                    val target = File(context.filesDir, name)
                    val size = context.assets.openFd(name).use { it.length }
                    if (!target.exists() || target.length() != size) {
                        context.assets.open(name).use { input -> target.outputStream().use { input.copyTo(it) } }
                    }
                }.onFailure { Log.w("Nexo", "geo copy $name", it) }
            }
        }.start()
    }

    fun available(context: Context): Boolean =
        File(context.filesDir, "geoip.dat").exists() ||
            runCatching { context.assets.list("")?.contains("geoip.dat") == true }.getOrDefault(false)
}

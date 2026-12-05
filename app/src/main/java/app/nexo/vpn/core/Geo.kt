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
                    val stamp = File(context.filesDir, "$name.version")
                    val version = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime.toString()
                    // копируем при первом запуске и после каждого обновления приложения
                    if (!target.exists() || stamp.takeIf { it.exists() }?.readText() != version) {
                        val tmp = File(context.filesDir, "$name.tmp")
                        context.assets.open(name).use { input -> tmp.outputStream().use { input.copyTo(it) } }
                        tmp.renameTo(target)
                        stamp.writeText(version)
                    }
                }.onFailure { Log.w("Nexo", "geo copy $name", it) }
            }
        }.start()
    }

    /** geo-файлы реально лежат в каталоге ядра (если их нет, правило geoip:ru сломает запуск). */
    fun available(context: Context): Boolean = File(context.filesDir, "geoip.dat").exists()
}

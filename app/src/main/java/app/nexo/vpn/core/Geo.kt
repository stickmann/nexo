package app.nexo.vpn.core

import android.content.Context
import android.util.Log
import android.system.Os
import java.io.File
import java.io.FileOutputStream

/** Устанавливает geoip.dat / geosite.dat из assets в каталог ядра. */
object Geo {
    private val files = listOf("geoip.dat", "geosite.dat")

    /**
     * Фоновая предварительная подготовка при старте приложения.
     * Перед запуском ядра вызывающий код всё равно должен вызвать ensurePrepared():
     * этот фоновый запуск не является гарантией готовности файлов.
     */
    fun prepare(context: Context) {
        Thread({
            runCatching { ensurePrepared(context) }
                .onFailure { Log.w("Nexo", "geo preparation failed", it) }
        }, "nexo-geo-prepare").start()
    }

    /**
     * Синхронно проверяет и устанавливает файлы. Вызывать с IO-потока.
     * Сериализация защищает от гонок между Application и VPN service.
     */
    @Synchronized
    fun ensurePrepared(context: Context): Boolean {
        val assets = context.assets.list("")?.toSet().orEmpty()
        val version = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime.toString()

        for (name in files) {
            if (name !in assets) continue
            val target = File(context.filesDir, name)
            val stamp = File(context.filesDir, "$name.version")
            val installedVersion = runCatching { stamp.takeIf { it.isFile }?.readText() }.getOrNull()
            if (target.isFile && target.length() > 0L && installedVersion == version) continue

            val temp = File(context.filesDir, "$name.tmp")
            try {
                context.assets.open(name).use { input ->
                    FileOutputStream(temp).use { output ->
                        input.copyTo(output)
                        output.fd.sync()
                    }
                }
                check(temp.isFile && temp.length() > 0L) { "Empty geo asset: $name" }
                // Never mark an update complete unless the new file was actually installed.
                Os.rename(temp.absolutePath, target.absolutePath)
                writeStampAtomically(stamp, version)
            } finally {
                if (temp.exists()) temp.delete()
            }
        }
        return available(context)
    }

    private fun writeStampAtomically(target: File, value: String) {
        val temp = File(target.parentFile, target.name + ".tmp")
        try {
            FileOutputStream(temp).use { output ->
                output.write(value.toByteArray(Charsets.UTF_8))
                output.fd.sync()
            }
            Os.rename(temp.absolutePath, target.absolutePath)
        } finally {
            if (temp.exists()) temp.delete()
        }
    }

    /** Оба geo-файла установлены и не пусты (правила geoip:/geosite: без них не дадут ядру запуститься). */
    fun available(context: Context): Boolean = files.all {
        val file = File(context.filesDir, it)
        file.isFile && file.length() > 0L
    }
}

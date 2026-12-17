package app.nexo.vpn.core

import android.os.Build
import android.os.Process
import app.nexo.vpn.BuildConfig

/**
 * Журнал приложения и ядра Xray для экрана «Журнал».
 *
 * Ядро (gomobile) пишет в logcat под тегом GoLog, сервис VPN — под NexoVpn. Приложение без
 * особых разрешений видит в logcat только записи своего процесса, их и читаем.
 */
object CoreLog {
    /** Сколько последних строк читать из logcat. */
    private const val MAX_LINES = 2000

    /** Предел для буфера обмена и «Поделиться»: большие тексты там не проходят. */
    const val MAX_SHARE_CHARS = 200_000

    val LEVELS = listOf("none", "error", "warning", "info", "debug")

    /** Читает журнал (блокирующий вызов: только из фонового потока). */
    fun read(): List<String> {
        val cmd = arrayOf("logcat", "-d", "-v", "time", "-t", MAX_LINES.toString(), "--pid", Process.myPid().toString())
        val proc = Runtime.getRuntime().exec(cmd)
        return try {
            proc.inputStream.bufferedReader().useLines { lines -> lines.filter { it.isNotBlank() }.toList() }
        } finally {
            proc.destroy()
        }
    }

    /** Шапка отчёта: без неё по журналу трудно понять, на чём он снят. */
    fun header(coreVersion: String): String =
        "Nexo ${BuildConfig.VERSION_NAME} · Xray $coreVersion · Android ${Build.VERSION.RELEASE} " +
            "(API ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL}"

    /** Текст для копирования: шапка и последние строки, не длиннее [max] символов. */
    fun report(header: String, lines: List<String>, max: Int = MAX_SHARE_CHARS): String {
        val sb = StringBuilder()
        var budget = max - header.length - 1
        val tail = ArrayDeque<String>()
        for (line in lines.asReversed()) {
            if (line.length + 1 > budget) break
            budget -= line.length + 1
            tail.addFirst(line)
        }
        sb.append(header).append('\n')
        tail.forEach { sb.append(it).append('\n') }
        return sb.toString().trimEnd()
    }
}

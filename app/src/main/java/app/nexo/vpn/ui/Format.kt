package app.nexo.vpn.ui

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun formatBytes(b: Long): String {
    if (b < 1024) return "$b Б"
    val units = listOf("КБ", "МБ", "ГБ", "ТБ")
    var v = b.toDouble() / 1024
    var i = 0
    while (v >= 1024 && i < units.lastIndex) { v /= 1024; i++ }
    return String.format(Locale.US, if (v >= 100) "%.0f %s" else "%.1f %s", v, units[i])
}

fun formatSpeed(bps: Long) = formatBytes(bps) + "/с"

fun formatDuration(ms: Long): String {
    val s = ms / 1000
    return String.format(Locale.US, "%02d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60)
}

fun formatDate(unixSec: Long): String =
    SimpleDateFormat("dd.MM.yyyy", Locale.getDefault()).format(Date(unixSec * 1000))

/** Выделяет эмодзи-флаг в начале имени: "🇩🇪 Germany" -> ("🇩🇪", "Germany") */
fun splitFlag(remark: String): Pair<String?, String> {
    val cps = remark.codePoints().toArray()
    if (cps.size >= 2 && cps[0] in 0x1F1E6..0x1F1FF && cps[1] in 0x1F1E6..0x1F1FF) {
        val flag = String(cps, 0, 2)
        return flag to String(cps, 2, cps.size - 2).trim().trimStart('|', '-', ' ').ifBlank { remark }
    }
    return null to remark
}

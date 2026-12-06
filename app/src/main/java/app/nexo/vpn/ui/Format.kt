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

/** Флаг страны и имя без флага: "🇩🇪 Germany" -> ("🇩🇪", "Germany"), "Германия 1" -> ("🇩🇪", "Германия 1") */
fun splitFlag(remark: String): Pair<String?, String> = CountryFlags.split(remark)

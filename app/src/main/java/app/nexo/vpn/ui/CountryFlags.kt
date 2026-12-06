package app.nexo.vpn.ui

import java.util.Locale

/**
 * Флаг страны для имени сервера из подписки.
 * 1) эмодзи-флаг в любом месте имени: «🇩🇪 Germany», «[VLESS] 🇩🇪 Frankfurt», «Germany 🇩🇪»;
 * 2) иначе — страна по названию (en/ru), крупному городу или коду: «Германия 1», «NL-2», «Amsterdam».
 */
object CountryFlags {
    fun flagOf(iso: String): String {
        val cc = iso.uppercase(Locale.ROOT)
        return String(intArrayOf(0x1F1E6 + (cc[0] - 'A'), 0x1F1E6 + (cc[1] - 'A')), 0, 2)
    }

    private fun isRegional(cp: Int) = cp in 0x1F1E6..0x1F1FF

    // Невидимые символы, которые провайдеры оставляют в названиях (BOM, zero-width, variation selector)
    private val invisible = Regex("[\\uFEFF\\u200B-\\u200F\\u2060\\uFE0E\\uFE0F]")
    private val edgeJunk = "|-–—:•·,;/\\ \t"

    fun split(remark: String): Pair<String?, String> {
        val clean = invisible.replace(remark, "").trim()
        val cps = clean.codePoints().toArray()
        for (i in 0 until cps.size - 1) {
            if (isRegional(cps[i]) && isRegional(cps[i + 1])) {
                val before = String(cps, 0, i)
                val after = String(cps, i + 2, cps.size - i - 2)
                val name = tidy("$before $after").ifBlank { clean }
                return String(cps, i, 2) to name
            }
        }
        return detectByName(clean)?.let(::flagOf) to clean.ifBlank { remark }
    }

    private fun tidy(s: String): String {
        var r = s.replace(Regex("\\s+"), " ")
            // «1 | | Germany» после удаления флага между разделителями -> «1 | Germany»
            .replace(Regex("\\s*([|•·])(\\s*[|•·])+\\s*"), " $1 ")
            .trim().trim { it in edgeJunk }
        // Пустые скобки, оставшиеся от «[🇩🇪]» или «(🇩🇪)»
        r = r.replace(Regex("\\[\\s*]|\\(\\s*\\)"), "").replace(Regex("\\s+"), " ").trim().trim { it in edgeJunk }
        return r
    }

    /** ISO-код страны по словам имени или null. */
    fun detectByName(remark: String): String? {
        val raw = remark.split(Regex("[^\\p{L}]+")).filter { it.isNotEmpty() }
        val words = raw.map { it.lowercase(Locale.ROOT).replace('ё', 'е') }
        for (i in words.indices) {
            if (i + 1 < words.size) names["${words[i]} ${words[i + 1]}"]?.let { return it }
            names[words[i]]?.let { return it }
            ruStems.firstOrNull { (stem, _) -> words[i].startsWith(stem) && words[i].length - stem.length <= 2 }
                ?.let { return it.second }
            // Код страны пишут заглавными: «DE-1», «NL | Fast», «USA»
            val w = raw[i]
            if (w.length in 2..3 && w.all { it in 'A'..'Z' }) codes[w]?.let { return it }
        }
        return null
    }

    private val codes: Map<String, String> = buildMap {
        listOf(
            // Без NO, IN, IS, ID, AM: в названиях это чаще слова («NO LIMIT», «ID 5»)
            "RU", "DE", "NL", "FI", "SE", "DK", "PL", "FR", "GB", "US", "CA", "TR", "KZ", "UA", "BY",
            "LV", "LT", "EE", "CH", "AT", "IT", "ES", "PT", "CZ", "RO", "BG", "HU", "RS", "GE", "MD",
            "IL", "AE", "JP", "KR", "CN", "HK", "SG", "TW", "AU", "BR", "AR", "MX", "ZA", "TH",
            "VN", "IE", "BE", "LU", "CY", "GR", "HR", "SK", "SI", "AZ", "UZ", "KG", "MY", "PH", "NZ",
        ).forEach { put(it, it) }
        put("UK", "GB"); put("USA", "US"); put("UAE", "AE"); put("RUS", "RU"); put("GER", "DE")
    }

    private val names: Map<String, String> = buildMap {
        fun add(iso: String, vararg n: String) = n.forEach { put(it, iso) }
        add("RU", "russia", "moscow", "москва", "питер", "petersburg")
        add("DE", "germany", "deutschland", "frankfurt", "berlin", "munich", "nuremberg", "falkenstein", "dusseldorf")
        add("NL", "netherlands", "holland", "amsterdam", "rotterdam")
        add("FI", "finland", "helsinki")
        add("SE", "sweden", "stockholm")
        add("NO", "norway", "oslo")
        add("DK", "denmark", "copenhagen", "дания", "дании")
        add("PL", "poland", "warsaw", "варшава")
        add("FR", "france", "paris", "париж", "marseille", "gravelines", "roubaix")
        add("GB", "united kingdom", "great britain", "britain", "england", "london", "лондон", "manchester")
        add("US", "united states", "america", "сша", "new york", "los angeles", "нью йорк", "miami", "dallas",
            "chicago", "seattle", "ashburn", "virginia", "california", "atlanta", "san jose")
        add("CA", "canada", "toronto", "montreal", "vancouver")
        add("TR", "turkey", "turkiye", "istanbul", "стамбул")
        add("KZ", "kazakhstan", "almaty", "astana", "алматы", "астана")
        add("UA", "ukraine", "kyiv", "kiev")
        add("BY", "belarus", "minsk", "минск")
        add("LV", "latvia", "riga", "рига")
        add("LT", "lithuania", "vilnius", "вильнюс")
        add("EE", "estonia", "tallinn")
        add("CH", "switzerland", "zurich", "geneva")
        add("AT", "austria", "vienna", "вена")
        add("IT", "italy", "milan", "rome", "милан")
        add("ES", "spain", "madrid", "мадрид", "barcelona")
        add("PT", "portugal", "lisbon")
        add("CZ", "czech", "czechia", "prague", "прага")
        add("RO", "romania", "bucharest")
        add("BG", "bulgaria", "sofia")
        add("HU", "hungary", "budapest")
        add("RS", "serbia", "belgrade")
        add("GE", "грузия", "грузии", "georgia", "tbilisi", "тбилиси")
        add("AM", "armenia", "yerevan", "ереван")
        add("MD", "moldova", "chisinau")
        add("IL", "israel", "tel aviv")
        add("AE", "emirates", "united arab", "dubai", "дубай")
        add("IN", "индия", "индии", "india", "mumbai")
        add("JP", "japan", "tokyo", "токио", "osaka")
        add("KR", "корея", "кореи", "корее", "korea", "south korea", "seoul")
        add("CN", "китай", "китая", "китае", "china")
        add("HK", "hong kong", "hongkong", "гонконг")
        add("SG", "singapore")
        add("TW", "taiwan")
        add("AU", "australia", "sydney", "melbourne")
        add("BR", "brazil", "sao paulo")
        add("AR", "argentina")
        add("MX", "mexico")
        add("ZA", "south africa")
        add("ID", "indonesia", "jakarta")
        add("TH", "thailand", "bangkok")
        add("VN", "vietnam")
        add("IE", "ireland", "dublin")
        add("BE", "belgium", "brussels")
        add("LU", "luxembourg")
        add("IS", "iceland")
        add("CY", "cyprus", "кипр")
        add("GR", "greece", "athens")
        add("HR", "croatia")
        add("SK", "slovakia")
        add("SI", "slovenia")
        add("AZ", "azerbaijan", "baku", "баку")
        add("UZ", "uzbekistan", "tashkent", "ташкент")
        add("KG", "kyrgyzstan", "bishkek", "бишкек")
        add("MY", "malaysia")
        add("PH", "philippines")
        add("NZ", "new zealand")
    }

    // Русские названия во всех падежах: основа + до двух букв окончания («Германия», «Германии»)
    private val ruStems: List<Pair<String, String>> = listOf(
        "росси" to "RU", "герман" to "DE", "франкфурт" to "DE", "берлин" to "DE",
        "нидерланд" to "NL", "голланд" to "NL", "амстердам" to "NL",
        "финлянд" to "FI", "хельсинк" to "FI", "швеци" to "SE", "стокгольм" to "SE", "норвеги" to "NO",
        "польш" to "PL", "франци" to "FR", "великобритани" to "GB", "британи" to "GB", "англи" to "GB",
        "америк" to "US", "канад" to "CA", "турци" to "TR", "казахстан" to "KZ", "украин" to "UA",
        "беларус" to "BY", "белорус" to "BY", "латви" to "LV", "литв" to "LT", "эстони" to "EE",
        "таллин" to "EE", "швейцари" to "CH", "австри" to "AT", "итали" to "IT", "испани" to "ES",
        "португали" to "PT", "чехи" to "CZ", "румыни" to "RO", "болгари" to "BG", "венгри" to "HU",
        "серби" to "RS", "армени" to "AM", "молдов" to "MD", "израил" to "IL",
        "эмират" to "AE", "япони" to "JP", 
        "сингапур" to "SG", "тайван" to "TW", "австрали" to "AU", "бразил" to "BR", "аргентин" to "AR",
        "мексик" to "MX", "индонези" to "ID", "таиланд" to "TH", "вьетнам" to "VN", "ирланди" to "IE",
        "бельги" to "BE", "люксембург" to "LU", "исланди" to "IS", "греци" to "GR", "хорвати" to "HR",
        "словаки" to "SK", "словени" to "SI", "азербайджан" to "AZ", "узбекистан" to "UZ",
        "киргиз" to "KG", "кыргыз" to "KG", "малайзи" to "MY", "филиппин" to "PH",
    )
}

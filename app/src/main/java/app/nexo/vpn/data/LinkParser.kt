package app.nexo.vpn.data

import android.net.Uri
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

/** Разбор ссылок vless://, vmess://, trojan://, ss://, socks://, wireguard://, hysteria2:// и подписок. */
object LinkParser {

    fun parseMany(text: String, subId: String? = null): List<ServerProfile> =
        parseManyInternal(text, subId, null)

    /**
     * Parses a subscription while rejecting it if it contains more than [maxProfiles]
     * supported server links. This avoids silently accepting a truncated subscription.
     */
    internal fun parseManyLimited(
        text: String,
        subId: String? = null,
        maxProfiles: Int,
    ): List<ServerProfile> {
        require(maxProfiles > 0) { "maxProfiles must be positive" }
        return parseManyInternal(text, subId, maxProfiles)
    }

    private fun parseManyInternal(
        text: String,
        subId: String?,
        maxProfiles: Int?,
    ): List<ServerProfile> {
        val parsed = decodeMaybeBase64(text.trim())
            .lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") && !it.startsWith("//") }
            .mapNotNull { line -> runCatching { parse(line, subId) }.getOrNull() }
            .let { sequence -> if (maxProfiles == null) sequence else sequence.take(maxProfiles + 1) }
            .toList()

        if (maxProfiles != null && parsed.size > maxProfiles) {
            error("Subscription contains more than $maxProfiles supported profiles")
        }
        return parsed
    }

    fun parse(link: String, subId: String? = null): ServerProfile? {
        val lower = link.lowercase()
        return when {
            lower.startsWith("vless://") -> parseStandard(link, Protocol.VLESS, subId)
            lower.startsWith("trojan://") -> parseStandard(link, Protocol.TROJAN, subId)
            lower.startsWith("vmess://") -> parseVmess(link, subId)
            lower.startsWith("ss://") -> parseShadowsocks(link, subId)
            lower.startsWith("socks://") -> parseSocks(link, subId)
            lower.startsWith("socks5://") -> parseSocks(link, subId)
            lower.startsWith("wireguard://") -> parseWireGuard(link, subId)
            lower.startsWith("hysteria2://") -> parseHysteria2(link, subId)
            lower.startsWith("hy2://") -> parseHysteria2(link, subId)
            else -> null
        }
    }

    fun decodeMaybeBase64(s: String): String {
        if (s.contains("://")) return s
        return runCatching { base64(s) }.getOrNull()?.takeIf { it.contains("://") } ?: s
    }

    fun base64(s: String): String {
        val norm = s.trim().filterNot { it.isWhitespace() }
            .replace('-', '+').replace('_', '/').trimEnd('=')
        val padded = norm + "=".repeat((4 - norm.length % 4) % 4)
        return String(Base64.decode(padded, Base64.DEFAULT), Charsets.UTF_8)
    }

    private class Parts(
        val user: String,
        val host: String,
        val port: Int,
        val query: Map<String, String>,
        val fragment: String,
    )

    private fun split(link: String): Parts {
        var rest = link.substringAfter("://")
        var fragment = ""
        rest.indexOf('#').takeIf { it >= 0 }?.let {
            fragment = Uri.decode(rest.substring(it + 1)).trim()
            rest = rest.substring(0, it)
        }
        var query = emptyMap<String, String>()
        rest.indexOf('?').takeIf { it >= 0 }?.let {
            query = parseQuery(rest.substring(it + 1))
            rest = rest.substring(0, it)
        }
        rest = rest.trimEnd('/')
        val at = rest.lastIndexOf('@')
        val user = if (at >= 0) Uri.decode(rest.substring(0, at)) else ""
        val (host, port) = splitHostPort(if (at >= 0) rest.substring(at + 1) else rest)
        return Parts(user, host, port, query, fragment)
    }

    private fun splitHostPort(hp: String): Pair<String, Int> =
        if (hp.startsWith("[")) {
            val end = hp.indexOf(']')
            hp.substring(1, end) to hp.substring(end + 2).toInt()
        } else {
            val i = hp.lastIndexOf(':')
            hp.substring(0, i) to hp.substring(i + 1).toInt()
        }

    private fun parseQuery(q: String): Map<String, String> =
        q.split('&').filter { it.isNotEmpty() }.associate { kv ->
            val i = kv.indexOf('=')
            if (i < 0) kv to "" else kv.substring(0, i) to Uri.decode(kv.substring(i + 1))
        }

    /**
     * Фрагмент ссылки `title?serverDescription=...` → (title, описание). Отделяем только этот
     * параметр: знак «?» в обычном имени сервера («Есть вопросы?») имя не обрезает.
     */
    private fun splitFragment(fragment: String): Pair<String, String> {
        val marker = Regex("""\?serverdescription=""", RegexOption.IGNORE_CASE).find(fragment)
            ?: return fragment.trim() to ""
        val title = fragment.substring(0, marker.range.first).trim()
        val raw = fragment.substring(marker.range.last + 1).substringBefore('&')
        return title to decodeServerDescription(raw).trim()
    }

    /**
     * serverDescription может прийти в base64 (как в Happ) или обычным текстом. Декодируем, только
     * если строка похожа на base64 и результат — корректный UTF-8 без управляющих символов:
     * иначе обычное слово вроде «test» превратилось бы в мусор.
     */
    internal fun decodeServerDescription(s: String): String {
        val v = s.trim()
        if (v.length < 4 || !Regex("""^[A-Za-z0-9+/_-]+={0,2}$""").matches(v)) return v
        val bytes = runCatching {
            val norm = v.replace('-', '+').replace('_', '/').trimEnd('=')
            Base64.decode(norm + "=".repeat((4 - norm.length % 4) % 4), Base64.DEFAULT)
        }.getOrNull() ?: return v
        val text = runCatching {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes)).toString()
        }.getOrNull() ?: return v
        val clean = text.isNotBlank() && text.all { it == '\n' || !it.isISOControl() }
        return if (clean) text else v
    }

    private fun parseStandard(link: String, protocol: Protocol, subId: String?): ServerProfile {
        val p = split(link)
        val q = p.query
        val network = q["type"]?.takeIf { it.isNotBlank() } ?: "tcp"
        val defaultTls = if (protocol == Protocol.TROJAN) "tls" else ""
        val tls = (q["security"] ?: defaultTls).let { if (it == "none") "" else it }
        val (title, description) = splitFragment(p.fragment)
        return ServerProfile(
            subId = subId,
            remark = title.ifBlank { "${p.host}:${p.port}" },
            serverDescription = description,
            protocol = protocol,
            address = p.host,
            port = p.port,
            secret = p.user,
            security = q["encryption"] ?: if (protocol == Protocol.VLESS) "none" else "",
            flow = q["flow"].orEmpty(),
            network = network,
            headerType = q["headerType"].orEmpty(),
            host = q["host"].orEmpty(),
            path = when (network) {
                "grpc" -> q["serviceName"] ?: q["path"]
                "kcp" -> q["seed"] ?: q["path"]
                else -> q["path"]
            }.orEmpty(),
            mode = q["mode"].orEmpty(),
            tls = tls,
            sni = (q["sni"] ?: q["peer"]).orEmpty(),
            alpn = q["alpn"].orEmpty(),
            fingerprint = q["fp"].orEmpty(),
            publicKey = q["pbk"].orEmpty(),
            shortId = q["sid"].orEmpty(),
            spiderX = q["spx"].orEmpty(),
            allowInsecure = q["allowInsecure"] in setOf("1", "true") || q["insecure"] in setOf("1", "true"),
            pinnedCertSha256 = q["pcs"].orEmpty(),
            verifyCertName = q["vcn"].orEmpty(),
            rawLink = link,
        )
    }

    private fun parseVmess(link: String, subId: String?): ServerProfile {
        val j = JSONObject(base64(link.substringAfter("://")))
        val host = j.optString("add")
        val port = j.optString("port").toInt()
        val tls = j.optString("tls").let { if (it == "none") "" else it }
        return ServerProfile(
            subId = subId,
            remark = j.optString("ps").ifBlank { "$host:$port" },
            serverDescription = j.optString("serverDescription").let(::decodeServerDescription),
            protocol = Protocol.VMESS,
            address = host,
            port = port,
            secret = j.optString("id"),
            alterId = j.optString("aid").toIntOrNull() ?: 0,
            security = j.optString("scy").ifBlank { "auto" },
            network = j.optString("net").ifBlank { "tcp" },
            headerType = j.optString("type").let { if (it == "none") "" else it },
            host = j.optString("host"),
            path = j.optString("path"),
            tls = tls,
            sni = j.optString("sni"),
            alpn = j.optString("alpn"),
            fingerprint = j.optString("fp"),
            rawLink = link,
        )
    }

    private fun parseShadowsocks(link: String, subId: String?): ServerProfile {
        var body = link.substringAfter("://")
        val fragment = body.substringAfter('#', "").let { Uri.decode(it).trim() }
        val (title, description) = splitFragment(fragment)
        body = body.substringBefore('#').substringBefore('?').trimEnd('/')

        val (userInfo, host, port) = if (body.contains('@')) {
            val p = split("ss://$body")
            val user = if (p.user.contains(':')) p.user else base64(p.user)
            Triple(user, p.host, p.port)
        } else {
            // Старый формат: ss://base64(method:password@host:port)
            val decoded = base64(body)
            val at = decoded.lastIndexOf('@')
            val (h, pt) = splitHostPort(decoded.substring(at + 1))
            Triple(decoded.substring(0, at), h, pt)
        }
        val method = userInfo.substringBefore(':')
        val password = userInfo.substringAfter(':')
        return ServerProfile(
            subId = subId,
            remark = title.ifBlank { "$host:$port" },
            serverDescription = description,
            protocol = Protocol.SHADOWSOCKS,
            address = host,
            port = port,
            secret = password,
            security = method,
            rawLink = link,
        )
    }

    private fun parseSocks(link: String, subId: String?): ServerProfile {
        val p = split(link)
        val (title, description) = splitFragment(p.fragment)
        // v2rayN кодирует «логин:пароль» в base64: socks://dXNlcjpwYXNz@host:port
        val userInfo = when {
            p.user.isEmpty() || ':' in p.user -> p.user
            else -> runCatching { base64(p.user) }.getOrNull()?.takeIf { ':' in it } ?: p.user
        }
        return ServerProfile(
            subId = subId,
            remark = title.ifBlank { "${p.host}:${p.port}" },
            serverDescription = description,
            protocol = Protocol.SOCKS,
            address = p.host,
            port = p.port,
            secret = userInfo.substringAfter(':', ""),
            socksUser = userInfo.substringBefore(':'),
            network = "tcp",
            rawLink = link,
        )
    }

    /** wireguard://<приватный ключ>@host:port?publickey=..&address=..&reserved=..&mtu=..#имя */
    private fun parseWireGuard(link: String, subId: String?): ServerProfile {
        val p = split(link)
        val q = p.query.mapKeys { it.key.lowercase() }
        val (title, description) = splitFragment(p.fragment)
        return ServerProfile(
            subId = subId,
            remark = title.ifBlank { "${p.host}:${p.port}" },
            serverDescription = description,
            protocol = Protocol.WIREGUARD,
            address = p.host,
            port = p.port,
            secret = p.user.ifBlank { q["privatekey"].orEmpty() },
            publicKey = q["publickey"].orEmpty(),
            wgPreSharedKey = (q["presharedkey"] ?: q["psk"]).orEmpty(),
            wgAddress = (q["address"] ?: q["ip"]).orEmpty(),
            wgReserved = q["reserved"].orEmpty(),
            wgMtu = q["mtu"]?.toIntOrNull()?.takeIf { it in 1280..1500 } ?: 0,
            rawLink = link,
        )
    }

    /** hysteria2://<auth>@host:port/?sni=..&obfs=salamander&obfs-password=..&pinSHA256=..#имя */
    private fun parseHysteria2(link: String, subId: String?): ServerProfile {
        val p = split(link)
        val q = p.query.mapKeys { it.key.lowercase() }
        val (title, description) = splitFragment(p.fragment)
        return ServerProfile(
            subId = subId,
            remark = title.ifBlank { "${p.host}:${p.port}" },
            serverDescription = description,
            protocol = Protocol.HYSTERIA2,
            address = p.host,
            port = p.port,
            secret = p.user,
            sni = q["sni"].orEmpty(),
            alpn = q["alpn"].orEmpty(),
            tls = "tls",
            pinnedCertSha256 = q["pinsha256"].orEmpty(),
            allowInsecure = q["insecure"] in setOf("1", "true"),
            security = q["obfs"].orEmpty().lowercase(),
            obfsPassword = q["obfs-password"].orEmpty(),
            rawLink = link,
        )
    }

    /**
     * Подписка — готовый JSON-конфиг Xray (один объект или массив объектов, как в v2rayN/Happ),
     * а не список ссылок. Берём только конфиги с непустыми outbounds; входы приложение
     * подставит своё (см. XrayConfigBuilder).
     */
    fun parseCustomConfigs(body: String, subId: String? = null, limit: Int = Int.MAX_VALUE): List<ServerProfile> {
        val trimmed = body.trim()
        val configs: List<JSONObject> = runCatching {
            when {
                trimmed.startsWith("{") -> listOf(JSONObject(trimmed))
                trimmed.startsWith("[") -> JSONArray(trimmed).let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }
                else -> emptyList()
            }
        }.getOrDefault(emptyList())
        return configs
            .filter { (it.optJSONArray("outbounds")?.length() ?: 0) > 0 }
            .take(limit)
            .mapIndexed { i, c ->
                val remark = c.optString("remarks").trim()
                ServerProfile(
                    subId = subId,
                    remark = remark.ifBlank { if (configs.size > 1) "Custom JSON ${i + 1}" else "Custom JSON" },
                    protocol = Protocol.CUSTOM,
                    address = "",
                    port = 0,
                    customConfig = c.toString(),
                )
            }
    }
}

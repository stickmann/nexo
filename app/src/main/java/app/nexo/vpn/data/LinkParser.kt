package app.nexo.vpn.data

import android.net.Uri
import android.util.Base64
import org.json.JSONObject

/** Разбор ссылок vless://, vmess://, trojan://, ss:// и содержимого подписок. */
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

    /** Фрагмент ссылки `title?serverDescription=...` → (title, описание). */
    private fun splitFragment(fragment: String): Pair<String, String> {
        val q = fragment.indexOf('?')
        if (q < 0) return fragment.trim() to ""
        val title = fragment.substring(0, q).trim()
        val query = parseQuery(fragment.substring(q + 1))
        val desc = listOf("serverDescription", "serverdescription")
            .firstNotNullOfOrNull { query[it] }
            ?.let(::decodeServerDescription)
            .orEmpty()
        return title to desc
    }

    /** serverDescription может прийти base64 (как в Happ) или обычным текстом. */
    private fun decodeServerDescription(s: String): String {
        val decoded = runCatching { base64(s) }.getOrNull()
        return decoded?.takeIf { it.all { c -> c.code >= 0x20 || c == '\n' } } ?: s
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
        return ServerProfile(
            subId = subId,
            remark = title.ifBlank { "${p.host}:${p.port}" },
            serverDescription = description,
            protocol = Protocol.SOCKS,
            address = p.host,
            port = p.port,
            secret = p.user.substringAfter(':', ""),
            socksUser = p.user.substringBefore(':'),
            network = "tcp",
            rawLink = link,
        )
    }

    private fun parseWireGuard(link: String, subId: String?): ServerProfile {
        val p = split(link)
        val (title, description) = splitFragment(p.fragment)
        return ServerProfile(
            subId = subId,
            remark = title.ifBlank { "${p.host}:${p.port}" },
            serverDescription = description,
            protocol = Protocol.WIREGUARD,
            address = p.host,
            port = p.port,
            secret = p.user,
            publicKey = p.query["publickey"] ?: p.query["publicKey"].orEmpty(),
            rawLink = link,
        )
    }

    private fun parseHysteria2(link: String, subId: String?): ServerProfile {
        val p = split(link)
        val (title, description) = splitFragment(p.fragment)
        return ServerProfile(
            subId = subId,
            remark = title.ifBlank { "${p.host}:${p.port}" },
            serverDescription = description,
            protocol = Protocol.HYSTERIA2,
            address = p.host,
            port = p.port,
            secret = p.user,
            sni = p.query["sni"].orEmpty(),
            allowInsecure = p.query["insecure"] in setOf("1", "true"),
            security = p.query["obfs"].orEmpty(),
            obfsPassword = p.query["obfs-password"].orEmpty(),
            rawLink = link,
        )
    }

    /** Подписка целиком является JSON-конфигом Xray, а не списком ссылок. */
    fun parseCustomConfig(body: String, subId: String? = null): ServerProfile? {
        val trimmed = body.trim()
        if (!trimmed.startsWith("{")) return null
        return runCatching {
            JSONObject(trimmed)
            ServerProfile(
                subId = subId,
                remark = "Custom JSON",
                protocol = Protocol.CUSTOM,
                address = "",
                port = 0,
                customConfig = trimmed,
            )
        }.getOrNull()
    }
}

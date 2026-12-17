package app.nexo.vpn

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.nexo.vpn.core.XrayConfigBuilder
import app.nexo.vpn.data.AppSettings
import app.nexo.vpn.data.LinkParser
import app.nexo.vpn.data.RoutingMode
import app.nexo.vpn.data.RoutingProfileParser
import libv2ray.CoreCallbackHandler
import libv2ray.Libv2ray
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Ядро Xray загружается на этой версии Android и принимает все конфиги, которые генерирует приложение. */
@RunWith(AndroidJUnit4::class)
class CoreTest {

    private val uuid = "b831381d-6324-4d53-ad4f-8cda48b30811"
    private val ss = android.util.Base64.encodeToString(
        "chacha20-ietf-poly1305:pw".toByteArray(), android.util.Base64.NO_WRAP or android.util.Base64.URL_SAFE
    )

    private val samples = mapOf(
        "vless-reality-vision" to "vless://$uuid@r.example.com:443?type=tcp&security=reality&pbk=7l0YAsIDxOT5S5wJhtGdWLZiXJyMGh91R_tXxC-p3Ag&sid=6ba85179e30d4fc2&sni=www.microsoft.com&fp=chrome&flow=xtls-rprx-vision#r",
        "vless-ws-tls" to "vless://$uuid@w.example.com:443?type=ws&security=tls&host=w.example.com&path=%2Fws&alpn=h2%2Chttp%2F1.1&fp=chrome#w",
        "vless-grpc" to "vless://$uuid@g.example.com:443?type=grpc&serviceName=svc&mode=multi&security=tls#g",
        "vless-xhttp" to "vless://$uuid@x.example.com:443?type=xhttp&path=%2Fx&mode=auto&security=tls#x",
        "vless-httpupgrade" to "vless://$uuid@10.0.0.1:80?type=httpupgrade&path=%2Fu&host=u.example.com#u",
        "vless-kcp" to "vless://$uuid@10.0.0.1:80?type=kcp&headerType=wechat-video&seed=s#k",
        "vless-tcp-http" to "vless://$uuid@10.0.0.1:80?type=tcp&headerType=http&host=a.com&path=%2F#h",
        "trojan-pinned-cert" to "trojan://pw@t.example.com:443?sni=t.example.com&allowInsecure=1&pcs=0000000000000000000000000000000000000000000000000000000000000000#t",
        "shadowsocks" to "ss://$ss@s.example.com:8388#s",
    )

    private val callback = object : CoreCallbackHandler {
        override fun startup(): Long = 0
        override fun shutdown(): Long = 0
        override fun onEmitStatus(code: Long, message: String?): Long = 0
    }

    @Test
    fun coreLibraryLoads() {
        val version = Libv2ray.checkVersionX()
        assertTrue("Неожиданная версия: $version", version.contains("Xray"))
    }

    @Test
    fun plainVlessToPublicAddressIsRejectedByCore() {
        // Политика Xray 26; приложение показывает это пользователю понятным текстом
        val p = LinkParser.parse("vless://$uuid@8.8.8.8:80?type=tcp#plain")!!
        val error = startAndStop(XrayConfigBuilder.build(p, AppSettings(), geoAvailable = false))
        assertTrue("Ожидалась ошибка ядра, получено: $error", error?.contains("prohibited") == true)
    }

    @Test
    fun invalidConfigDoesNotCrash() {
        val result = runCatching { Libv2ray.measureOutboundDelay("{not json", "http://127.0.0.1/") }
        assertTrue(result.isFailure || result.getOrThrow() <= 0)
    }

    @Test
    fun coreAcceptsGeneratedConfigs() {
        val failures = mutableListOf<String>()
        samples.forEach { (name, link) ->
            val profile = LinkParser.parse(link)
            if (profile == null) {
                failures += "$name: ссылка не распознана"
                return@forEach
            }
            startAndStop(XrayConfigBuilder.build(profile, AppSettings(mux = name == "vless-ws-tls"), geoAvailable = false))
                ?.let { failures += "$name: $it" }
        }
        if (failures.isNotEmpty()) fail("Ядро отклонило конфиги:\n" + failures.joinToString("\n"))
    }

    @Test
    fun coreAcceptsRussiaBypassWithGeoFiles() {
        waitFor(15_000, "копирование geoip.dat") { File(appContext.filesDir, "geoip.dat").exists() }
        val profile = LinkParser.parse(samples.getValue("vless-reality-vision"))!!
        startAndStop(XrayConfigBuilder.build(profile, AppSettings(routing = RoutingMode.BYPASS_RU), geoAvailable = true))
            ?.let { fail("Режим «Обход РФ»: $it") }
    }

    @Test
    fun coreAcceptsProviderRoutingProfile() {
        waitFor(15_000, "копирование geoip.dat") { File(appContext.filesDir, "geoip.dat").exists() }
        val server = LinkParser.parse(samples.getValue("vless-reality-vision"))!!
        // Полный профиль из экспорта Happ и профиль с DoH, geo-записями и Global Proxy выключенным
        val full = RoutingProfileParser.parse(ProviderProfiles.HAPP_EXPORT)!!
        val custom = RoutingProfileParser.parse(
            """{"name":"T","globalproxy":false,"domainstrategy":"IPOnDemand","routeorder":"proxy-direct-block",""" +
                """"remotednstype":"DoH","remotednsdomain":"https://cloudflare-dns.com/dns-query","remotednsip":"1.1.1.1",""" +
                """"domesticdnstype":"DoH","domesticdnsdomain":"https://dns.google/dns-query","domesticdnsip":"8.8.8.8",""" +
                """"directsites":["geosite:category-ru","domain:example.ru"],"directip":["geoip:ru","10.0.0.0/8"],""" +
                """"blocksites":["keyword:ads"],"proxysites":["full:www.example.com"],"proxyip":["2001:db8::/32"]}"""
        )!!
        listOf(full, custom).forEach { rp ->
            startAndStop(XrayConfigBuilder.build(server, AppSettings(), geoAvailable = true, routingProfile = rp))
                ?.let { fail("Профиль провайдера «${rp.name}»: $it") }
        }
    }

    /** Запускает ядро без TUN (только socks-вход) и останавливает. Возвращает текст ошибки или null. */
    private fun startAndStop(config: String): String? {
        val json = JSONObject(config)
        val inbounds = json.getJSONArray("inbounds")
        val noTun = JSONArray()
        for (i in 0 until inbounds.length()) {
            val inbound = inbounds.getJSONObject(i)
            if (inbound.getString("protocol") != "tun") noTun.put(inbound)
        }
        json.put("inbounds", noTun)
        val controller = Libv2ray.newCoreController(callback)
        return try {
            controller.startLoop(json.toString(), 0)
            null
        } catch (e: Exception) {
            e.message ?: e.toString()
        } finally {
            runCatching { controller.stopLoop() }
        }
    }
}

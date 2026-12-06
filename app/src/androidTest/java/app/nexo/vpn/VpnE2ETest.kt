package app.nexo.vpn

import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import app.nexo.vpn.data.LinkParser
import app.nexo.vpn.ui.MainActivity
import app.nexo.vpn.vpn.VpnStatus
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import kotlin.concurrent.thread

/**
 * Полная проверка VPN для каждого протокола: подключение через кнопку, проверка, что трафик
 * действительно идёт через тестовый Xray-сервер, и отключение.
 */
@RunWith(Parameterized::class)
class VpnE2ETest(@Suppress("unused") private val name: String, private val link: String?) {

    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun data(): List<Array<Any?>> =
            E2E.links.map { arrayOf<Any?>(LinkParser.parse(it)?.remark ?: it.take(24), it) }
                .ifEmpty { listOf(arrayOf<Any?>("e2e-disabled", null)) }
    }

    private val profile by lazy { link?.let { LinkParser.parse(it) } }
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain
        .outerRule(TestEnvRule { listOfNotNull(profile) })
        .around(compose)
        .around(ScreenshotOnFailure())

    @Test
    fun connectsAndRoutesTrafficThroughServer() {
        assumeTrue("Тестовый сервер не передан (аргумент e2eLinks)", link != null)
        assertNotNull("Ссылка не распознана: $link", profile)

        // Подключение — как пользователь, кнопкой на главном экране
        compose.onNodeWithContentDescription("Подключить").performClick()
        val status = awaitStatus(30_000) { it is VpnStatus.Connected || it is VpnStatus.Error }
        if (status is VpnStatus.Error) fail("VPN не подключился: ${status.message}")
        compose.onNodeWithText("Подключено").assertIsDisplayed()

        // 1. В системе появился TUN-интерфейс приложения
        waitFor(10_000, "TUN-интерфейс с адресом 10.10.14.1") { shell("ip addr").contains("10.10.14.1") }

        // 2. Запрос через ядро доходит до HTTP-сервера, который доступен только со стороны прокси-сервера
        val body = retry(5) { httpViaCore() }
        assertTrue("Ответ пришёл не от тестового сервера:\n$body", body.contains(E2E.MARKER))

        // 3. Локальная сеть идёт напрямую, мимо прокси (режим «обход локальных сетей»):
        //    10.0.2.2:8000 — HTTP-сервер на компьютере с эмулятором
        val lan = retry(3) { httpViaCore("10.0.2.2", 8000) }
        assertTrue("Прямой доступ к локальной сети не работает:\n$lan", lan.contains(E2E.MARKER))

        // 4. Трафик другого процесса (adb shell) перехватывается TUN-интерфейсом и тоже идёт через прокси
        tunTrafficFromShell()?.let {
            assertTrue("Трафик через TUN не дошёл до тестового сервера:\n$it", it.contains(E2E.MARKER))
        }

        // Отключение
        compose.onNodeWithContentDescription("Подключить").performClick()
        awaitStatus(15_000) { it is VpnStatus.Idle }
        compose.onNodeWithText("Не подключено").assertIsDisplayed()
        waitFor(10_000, "удаление TUN-интерфейса") { !shell("ip addr").contains("10.10.14.1") }
    }

    /** HTTP-запрос через локальный socks-вход ядра (127.0.0.1:10808). */
    private fun httpViaCore(host: String = E2E.TARGET_IP, port: Int = 80): String {
        val proxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", 10808))
        Socket(proxy).use { s ->
            s.soTimeout = 10_000
            s.connect(InetSocketAddress(host, port), 10_000)
            s.getOutputStream().apply {
                write("GET / HTTP/1.0\r\nHost: $host\r\n\r\n".toByteArray())
                flush()
            }
            return s.getInputStream().bufferedReader().readText()
        }
    }

    /**
     * Запрос из процесса shell через nc. Приложение само исключено из туннеля (иначе трафик ядра
     * зациклится), поэтому TUN проверяем трафиком другого процесса. Нужен Android 12+ (stdin для shell).
     * Возвращает null, если проверка на этом устройстве невозможна.
     */
    private fun tunTrafficFromShell(): String? {
        if (Build.VERSION.SDK_INT < 31) return null
        if (shell("which nc").isBlank()) return null
        val fds = InstrumentationRegistry.getInstrumentation().uiAutomation
            .executeShellCommandRw("nc -w 10 ${E2E.TARGET_IP} 80")
        var result = ""
        val reader = thread {
            result = ParcelFileDescriptor.AutoCloseInputStream(fds[0]).bufferedReader().use { it.readText() }
        }
        ParcelFileDescriptor.AutoCloseOutputStream(fds[1]).use { out ->
            out.write("GET / HTTP/1.0\r\nHost: ${E2E.TARGET_IP}\r\n\r\n".toByteArray())
            out.flush()
            reader.join(15_000)
        }
        reader.join(5_000)
        return result
    }
}

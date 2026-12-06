package app.nexo.vpn

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.nexo.vpn.data.Store
import app.nexo.vpn.ui.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/** Загрузка подписки с тестового сервера: метаданные панели, список серверов, пинг через каждый. */
@RunWith(AndroidJUnit4::class)
class SubscriptionE2ETest {

    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(TestEnvRule()).around(compose).around(ScreenshotOnFailure())

    @Test
    fun downloadsSubscriptionAndPingsAllServers() {
        assumeTrue("Тестовый сервер не передан (аргумент e2eLinks)", E2E.enabled)

        compose.onNodeWithText("Серверы").performClick()
        compose.onNodeWithText("Добавить подписку").performClick()
        compose.onNodeWithText("URL подписки").performTextInput(E2E.SUB_URL)
        compose.onNodeWithText("Добавить").performClick()

        waitFor(30_000, "загрузка подписки") { (Store.state.value.subscriptions.firstOrNull()?.lastUpdated ?: 0) > 0 }
        val sub = Store.state.value.subscriptions.single()
        assertEquals("Nexo E2E", sub.name) // profile-title в base64
        assertEquals(10L * 1024 * 1024 * 1024, sub.total)
        assertEquals(3L * 1024 * 1024 * 1024, sub.used)
        assertEquals(12, sub.updateIntervalHours)
        assertTrue("Дата окончания не распознана", sub.expire * 1000 > System.currentTimeMillis())
        assertEquals(E2E.links.size, Store.state.value.servers.size)
        compose.onNodeWithText("Nexo E2E").assertIsDisplayed()

        // Пинг всех серверов через их протоколы (URL проверки — тестовый HTTP-сервер за прокси)
        compose.onNodeWithContentDescription("Проверить пинг").performClick()
        val servers = Store.state.value.servers
        waitFor(90_000, "окончание проверки пинга") {
            val pings = Store.pings.value
            servers.all { (pings[it.id] ?: Store.PING_TESTING) != Store.PING_TESTING }
        }
        val failed = servers.filter { (Store.pings.value[it.id] ?: -1) <= 0 }.map { it.remark }
        if (failed.isNotEmpty()) fail("Пинг не прошёл: $failed")

        // Карточка подписки на главном экране
        compose.onNodeWithText("Главная").performClick()
        compose.onNodeWithText("Nexo E2E").assertIsDisplayed()
        compose.onNodeWithText("Трафик: 3.0 ГБ из 10.0 ГБ").assertIsDisplayed()
        // Кнопка продления из заголовка profile-web-page-url
        assertEquals("https://example.com/renew", sub.webPageUrl.ifBlank { Store.state.value.subscriptions.single().webPageUrl })
        compose.onNodeWithText("Продлить подписку").assertIsDisplayed()
    }
}

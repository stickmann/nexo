package app.nexo.vpn

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.nexo.vpn.data.RoutingMode
import app.nexo.vpn.data.Store
import app.nexo.vpn.ui.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/** Запуск приложения и основные экраны — без сети. */
@RunWith(AndroidJUnit4::class)
class AppLaunchTest {

    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(TestEnvRule()).around(compose).around(ScreenshotOnFailure())

    @Test
    fun navigatesBetweenTabs() {
        compose.onNodeWithText("Nexo VPN").assertIsDisplayed()
        compose.onNodeWithText("Добавьте подписку или сервер").assertIsDisplayed()

        compose.onNodeWithText("Серверы").performClick()
        compose.onNodeWithText("Нет серверов").assertIsDisplayed()

        compose.onNodeWithText("Настройки").performClick()
        compose.onNodeWithText("Маршрутизация").assertIsDisplayed()

        compose.onNodeWithText("Главная").performClick()
        compose.onNodeWithText("Не подключено").assertIsDisplayed()
    }

    @Test
    fun addSubscriptionDialogValidatesUrl() {
        compose.onNodeWithText("Серверы").performClick()
        compose.onNodeWithText("Добавить подписку").performClick()
        compose.onNodeWithText("Новая подписка").assertIsDisplayed()
        compose.onNodeWithText("Добавить").assertIsNotEnabled()

        compose.onNodeWithText("URL подписки").performTextInput("https://example.com/sub")
        compose.onNodeWithText("Добавить").assertIsEnabled()

        compose.onNodeWithText("Отмена").performClick()
        compose.onNodeWithText("Новая подписка").assertDoesNotExist()
        assertEquals(0, Store.state.value.subscriptions.size)
    }

    @Test
    fun importsServerFromClipboard() {
        val link = "vless://b831381d-6324-4d53-ad4f-8cda48b30811@example.com:443" +
            "?type=tcp&security=reality&pbk=PK&sid=ab&sni=www.microsoft.com#%F0%9F%87%A9%F0%9F%87%AA%20Germany"
        compose.runOnUiThread {
            appContext.getSystemService(ClipboardManager::class.java)
                .setPrimaryClip(ClipData.newPlainText("link", link))
        }
        compose.onNodeWithText("Серверы").performClick()
        compose.onNodeWithText("Вставить из буфера").performClick()

        compose.waitUntil(5_000) { Store.state.value.servers.size == 1 }
        compose.onNodeWithText("Germany").assertIsDisplayed()

        compose.onNodeWithText("Главная").performClick()
        compose.onNodeWithText("Germany").assertIsDisplayed()
        compose.onNodeWithText("VLESS · REALITY · TCP").assertIsDisplayed()
    }

    @Test
    fun externalImportNeedsConfirmationAndSurvivesRotation() {
        val link = "vless://b831381d-6324-4d53-ad4f-8cda48b30811@example.com:443?type=tcp#Shared"
        compose.activityRule.scenario.onActivity { activity ->
            activity.startActivity(
                Intent(activity, MainActivity::class.java)
                    .setAction(Intent.ACTION_SEND)
                    .setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, link)
            )
        }
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("Импортировать данные?").fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals("без подтверждения ничего не импортируется", 0, Store.state.value.servers.size)

        // поворот экрана / пересоздание Activity не должны терять запрос
        compose.activityRule.scenario.recreate()
        compose.onNodeWithText("Импортировать данные?").assertIsDisplayed()

        compose.onNodeWithText("Импортировать").performClick()
        compose.waitUntil(5_000) { Store.state.value.servers.size == 1 }
        compose.onNodeWithText("Импортировать данные?").assertDoesNotExist()
    }

    @Test
    fun externalImportCanBeCancelled() {
        compose.activityRule.scenario.onActivity { activity ->
            activity.startActivity(
                Intent(activity, MainActivity::class.java)
                    .setAction(Intent.ACTION_SEND)
                    .setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, "trojan://pw@example.com:443#Shared")
            )
        }
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("Импортировать данные?").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Отмена").performClick()
        compose.onNodeWithText("Импортировать данные?").assertDoesNotExist()
        assertEquals(0, Store.state.value.servers.size)
    }

    @Test
    fun settingsAreSaved() {
        compose.onNodeWithText("Настройки").performClick()
        compose.onNodeWithText("Глобально").performClick()
        assertEquals(RoutingMode.GLOBAL, Store.state.value.settings.routing)
    }
}

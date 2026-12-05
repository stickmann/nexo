package app.nexo.vpn

import android.Manifest
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.services.storage.TestStorage
import app.nexo.vpn.data.AppSettings
import app.nexo.vpn.data.AppState
import app.nexo.vpn.data.LinkParser
import app.nexo.vpn.data.ServerProfile
import app.nexo.vpn.data.Store
import app.nexo.vpn.vpn.NexoVpnService
import app.nexo.vpn.vpn.VpnStatus
import org.junit.rules.ExternalResource
import org.junit.rules.TestWatcher
import org.junit.runner.Description

/** Параметры тестового окружения, которое поднимает CI (scripts/ci/start-test-server.sh). */
object E2E {
    /** Ответ тестового HTTP-сервера: доказывает, что трафик прошёл через прокси. */
    const val MARKER = "nexo-e2e-ok"

    /** Адрес, который тестовый Xray-сервер перенаправляет на свой локальный HTTP-сервер. */
    const val TARGET_IP = "198.18.0.1"

    /** 10.0.2.2 — адрес компьютера, на котором запущен эмулятор. */
    const val SUB_URL = "http://10.0.2.2:8000/sub"

    /** Ссылки на тестовые серверы: аргумент инструментации e2eLinks (base64url, по одной на строку). */
    val links: List<String> by lazy {
        val raw = InstrumentationRegistry.getArguments().getString("e2eLinks").orEmpty()
        if (raw.isBlank()) emptyList()
        else LinkParser.base64(raw).lines().map { it.trim() }.filter { it.isNotEmpty() }
    }

    val enabled: Boolean get() = links.isNotEmpty()
}

val appContext: Context get() = ApplicationProvider.getApplicationContext()

fun shell(cmd: String): String {
    val pfd = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(cmd)
    return ParcelFileDescriptor.AutoCloseInputStream(pfd).bufferedReader().use { it.readText() }
}

fun waitFor(timeoutMs: Long, what: String, condition: () -> Boolean) {
    val end = SystemClock.uptimeMillis() + timeoutMs
    while (SystemClock.uptimeMillis() < end) {
        if (condition()) return
        Thread.sleep(200)
    }
    throw AssertionError("Не дождались за ${timeoutMs / 1000} с: $what")
}

fun awaitStatus(timeoutMs: Long, predicate: (VpnStatus) -> Boolean): VpnStatus {
    waitFor(timeoutMs, "статус VPN (сейчас ${NexoVpnService.status.value})") { predicate(NexoVpnService.status.value) }
    return NexoVpnService.status.value
}

fun <T> retry(times: Int, delayMs: Long = 1000, block: () -> T): T {
    var last: Throwable? = null
    repeat(times) {
        try {
            return block()
        } catch (e: Throwable) {
            last = e
            Thread.sleep(delayMs)
        }
    }
    throw last!!
}

fun stopVpnAndWait() {
    val st = NexoVpnService.status.value
    if (st is VpnStatus.Connected || st is VpnStatus.Connecting) {
        NexoVpnService.stop(appContext)
        awaitStatus(15_000) { it is VpnStatus.Idle }
    }
}

/**
 * Готовит чистое окружение перед каждым тестом: выдаёт разрешения (VPN без системного диалога,
 * уведомления), сбрасывает сохранённые данные и задаёт нужные серверы.
 */
class TestEnvRule(private val servers: () -> List<ServerProfile> = { emptyList() }) : ExternalResource() {
    override fun before() {
        val pkg = appContext.packageName
        shell("appops set $pkg ACTIVATE_VPN allow")
        if (Build.VERSION.SDK_INT >= 33) {
            InstrumentationRegistry.getInstrumentation().uiAutomation
                .grantRuntimePermission(pkg, Manifest.permission.POST_NOTIFICATIONS)
        }
        stopVpnAndWait()
        NexoVpnService.clearError()
        val list = servers()
        Store.update {
            AppState(
                servers = list,
                selectedId = list.firstOrNull()?.id,
                settings = AppSettings(autoUpdateSubs = false, pingUrl = "http://${E2E.TARGET_IP}/", logLevel = "debug"),
            )
        }
        Store.pings.value = emptyMap()
    }

    override fun after() {
        runCatching { stopVpnAndWait() }
    }
}

/** Снимок экрана при падении теста; CI забирает его в артефакты. */
class ScreenshotOnFailure : TestWatcher() {
    override fun failed(e: Throwable?, description: Description) {
        runCatching {
            val bmp = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot() ?: return
            val name = "${description.testClass.simpleName}-${description.methodName}"
                .replace(Regex("[^A-Za-z0-9._-]"), "_") + ".png"
            TestStorage().openOutputFile(name).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
}

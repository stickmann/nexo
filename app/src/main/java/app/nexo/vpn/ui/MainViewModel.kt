package app.nexo.vpn.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import app.nexo.vpn.core.XrayConfigBuilder
import app.nexo.vpn.data.AutoConnectType
import app.nexo.vpn.data.AppSettings
import app.nexo.vpn.data.LinkParser
import app.nexo.vpn.data.ServerProfile
import app.nexo.vpn.data.Store
import app.nexo.vpn.data.Subscription
import app.nexo.vpn.data.SubscriptionFetcher
import app.nexo.vpn.data.SubscriptionMeta
import app.nexo.vpn.data.SubscriptionUpdatePolicy
import app.nexo.vpn.data.effectiveUserAgent
import app.nexo.vpn.BuildConfig
import app.nexo.vpn.update.AppRelease
import app.nexo.vpn.update.Updater
import app.nexo.vpn.vpn.NexoVpnService
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import libv2ray.Libv2ray

/** Состояние обновления приложения. */
sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data class Available(val release: AppRelease) : UpdateState
    data class Downloading(val release: AppRelease, val progress: Float) : UpdateState
}

/** Сообщение внизу экрана; при наличии action показывается кнопка. */
data class UiMessage(
    val text: String,
    val actionLabel: String? = null,
    val action: (() -> Unit)? = null,
)

class MainViewModel(
    app: Application,
    private val savedState: SavedStateHandle,
) : AndroidViewModel(app) {

    private val _messages = MutableSharedFlow<UiMessage>(extraBufferCapacity = 8)
    val messages: SharedFlow<UiMessage> = _messages.asSharedFlow()

    /**
     * Данные из внешней ссылки (deep link / «Поделиться»), ждущие подтверждения пользователя.
     * Хранятся в SavedStateHandle: диалог переживает поворот экрана и пересоздание процесса.
     */
    val pendingImport: StateFlow<String?> = savedState.getStateFlow(KEY_PENDING_IMPORT, null)

    fun requestImport(raw: String) {
        val text = raw.trim()
        if (text.isNotEmpty()) savedState[KEY_PENDING_IMPORT] = text
    }

    fun confirmImport() {
        val text = pendingImport.value ?: return
        savedState[KEY_PENDING_IMPORT] = null
        importText(text)
    }

    fun cancelImport() {
        savedState[KEY_PENDING_IMPORT] = null
    }

    /**
     * «Продлить подписку»: открывает страницу провайдера и запоминает подписку, чтобы при
     * возвращении в приложение сразу обновить её и показать новый срок. Хранится в
     * SavedStateHandle — переживает выгрузку процесса, пока пользователь платит в браузере.
     */
    fun openRenewal(context: android.content.Context, sub: Subscription) {
        val url = app.nexo.vpn.data.RenewalPolicy.safeUrl(sub.webPageUrl) ?: return toast("Некорректный адрес страницы продления")
        val opened = runCatching {
            context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)))
        }.isSuccess
        if (opened) savedState[KEY_PENDING_RENEWAL] = sub.id else toast("Не удалось открыть страницу продления")
    }

    /** Вызывается при возвращении на экран: обновляет подписку после продления. */
    fun onResumeAfterRenewal() {
        val id = savedState.get<String>(KEY_PENDING_RENEWAL) ?: return
        savedState[KEY_PENDING_RENEWAL] = null
        val sub = Store.state.value.subscriptions.firstOrNull { it.id == id } ?: return
        val before = sub.expire to sub.total
        viewModelScope.launch {
            update(sub, silent = true)
            val after = Store.state.value.subscriptions.firstOrNull { it.id == id } ?: return@launch
            when {
                after.lastUpdated == sub.lastUpdated -> toast("Не удалось обновить «${sub.name}». Потяните обновление вручную позже")
                (after.expire to after.total) != before && after.expire > 0 ->
                    toast("Подписка продлена до ${formatDate(after.expire)}")
                (after.expire to after.total) != before -> toast("Подписка «${after.name}» обновлена")
                else -> toast("Подписка обновлена. Если оплата прошла, срок изменится в течение нескольких минут")
            }
        }
    }

    val updating = MutableStateFlow(false)

    /** Обновление приложения (объявлено до init: там запускается автопроверка). */
    val appUpdate = MutableStateFlow<UpdateState>(UpdateState.Idle)
    private var downloadJob: Job? = null


    // A refresh for one subscription must not overlap another refresh for the same ID.
    private val subscriptionLocks = ConcurrentHashMap<String, Mutex>()
    private val activeSubscriptionUpdates = AtomicInteger(0)

    init {
        val s = Store.state.value
        if (s.settings.autoUpdateSubs && s.subscriptions.isNotEmpty()) {
            val now = System.currentTimeMillis()
            val due = s.subscriptions.filter {
                val hours = it.updateIntervalHours.takeIf { h -> h > 0 } ?: 12
                now - it.lastUpdated > hours * 3_600_000L
            }
            if (due.isNotEmpty()) viewModelScope.launch { due.forEach { update(it, silent = true) } }
        }
        if (s.settings.checkAppUpdates && System.currentTimeMillis() - s.lastAppUpdateCheck > 12 * 3_600_000L) {
            checkAppUpdate(manual = false)
        }
    }

    private fun toast(msg: String) { _messages.tryEmit(UiMessage(msg)) }

    // ---- Обновление приложения ----

    /** manual = true — по кнопке в настройках: сообщаем и об отсутствии обновлений, и об ошибках. */
    fun checkAppUpdate(manual: Boolean) {
        if (!BuildConfig.UPDATES_ENABLED) {
            if (manual) toast("Обновления доступны только в релизной сборке")
            return
        }
        if (appUpdate.value != UpdateState.Idle) return
        appUpdate.value = UpdateState.Checking
        viewModelScope.launch {
            try {
                val release = Updater.check()
                Store.update { it.copy(lastAppUpdateCheck = System.currentTimeMillis()) }
                appUpdate.value = if (release != null) UpdateState.Available(release) else UpdateState.Idle
                if (release == null && manual) toast("Установлена последняя версия ${BuildConfig.VERSION_NAME}")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                appUpdate.value = UpdateState.Idle
                if (manual) toast("Не удалось проверить обновления: ${e.message}")
            }
        }
    }

    fun startAppUpdate() {
        val release = (appUpdate.value as? UpdateState.Available)?.release ?: return
        val ctx = getApplication<Application>()
        if (!Updater.canInstall(ctx)) {
            _messages.tryEmit(
                UiMessage(
                    "Разрешите Nexo устанавливать приложения, затем нажмите «Обновить» ещё раз",
                    actionLabel = "Разрешить",
                    action = { Updater.openInstallPermission(ctx) },
                )
            )
            return
        }
        appUpdate.value = UpdateState.Downloading(release, 0f)
        downloadJob = viewModelScope.launch {
            try {
                val apk = Updater.download(ctx, release) { p ->
                    appUpdate.value = UpdateState.Downloading(release, p)
                }
                appUpdate.value = UpdateState.Available(release)
                Updater.install(ctx, apk)
            } catch (e: CancellationException) {
                appUpdate.value = UpdateState.Available(release)
                throw e
            } catch (e: Exception) {
                appUpdate.value = UpdateState.Available(release)
                toast("Не удалось загрузить обновление: ${e.message}")
            }
        }
    }

    fun cancelAppUpdateDownload() { downloadJob?.cancel() }

    fun dismissAppUpdate() {
        downloadJob?.cancel()
        appUpdate.value = UpdateState.Idle
    }

    /** Вставка из буфера, deep link, QR: ссылка на подписку или ссылки серверов. */
    fun importText(raw: String) {
        val text = raw.trim()
        if (text.isEmpty()) return toast("Пусто")
        if ((text.startsWith("http://") || text.startsWith("https://")) && !text.contains('\n')) {
            addSubscription(text)
            return
        }
        val servers = LinkParser.parseMany(text)
        if (servers.isEmpty()) return toast("Не найдено поддерживаемых ссылок")
        Store.update { st ->
            st.copy(servers = st.servers + servers, selectedId = st.selectedId ?: servers.first().id)
        }
        toast("Добавлено серверов: ${servers.size}")
    }

    fun addSubscription(url: String, name: String = "") {
        val trimmed = url.trim()
        if (Store.state.value.subscriptions.any { it.url == trimmed }) return toast("Подписка уже добавлена")
        if (!SubscriptionFetcher.isSupportedUrl(trimmed)) {
            return toast(
                if (trimmed.startsWith("http://", ignoreCase = true)) "Подписки по HTTP не поддерживаются: нужен адрес https://"
                else "Неверный адрес подписки"
            )
        }
        val sub = Subscription(name = name.ifBlank { SubscriptionFetcher.defaultName(trimmed) }, url = trimmed)
        Store.update { it.copy(subscriptions = it.subscriptions + sub) }
        viewModelScope.launch { update(sub, silent = false) }
    }

    fun updateAll() {
        viewModelScope.launch {
            Store.state.value.subscriptions.forEach { update(it, silent = false) }
        }
    }

    fun updateSubscription(id: String) {
        val sub = Store.state.value.subscriptions.firstOrNull { it.id == id } ?: return
        viewModelScope.launch { update(sub, silent = false) }
    }

    private suspend fun update(sub: Subscription, silent: Boolean) {
        val lock = subscriptionLocks.getOrPut(sub.id) { Mutex() }
        // Skip duplicate refreshes instead of queuing stale requests behind an in-flight one.
        if (!lock.tryLock()) {
            // Обновление уже идёт (например, автообновление при запуске): сообщаем, а не молчим
            if (!silent) toast("«${sub.name}» уже обновляется")
            return
        }
        updating.value = activeSubscriptionUpdates.incrementAndGet() > 0
        try {
            // The subscription may have been deleted or edited before this coroutine started.
            val current = Store.state.value.subscriptions.firstOrNull { it.id == sub.id }
            if (!SubscriptionUpdatePolicy.canApply(current, sub)) return

            val settings = Store.state.value.settings
            val r = SubscriptionFetcher.fetch(
                getApplication(), current!!.url, current.id, settings.effectiveUserAgent,
                current.requestTimeoutSec, current.fallbackUrl,
            )
            var applied = false
            Store.update { st ->
                val active = st.subscriptions.firstOrNull { it.id == sub.id }
                // A delete or URL change while the network request was running invalidates its result.
                if (!SubscriptionUpdatePolicy.canApply(active, current)) return@update st

                applied = true
                val old = st.selected
                val newSelected = when {
                    r.meta.autoConnect && old?.subId != sub.id ->
                        autoConnectServer(r.servers, r.meta.autoConnectType, Store.pings.value) ?: r.servers.first().id
                    old == null -> r.servers.first().id
                    old.subId == sub.id -> (r.servers.firstOrNull { it.remark == old.remark } ?: r.servers.first()).id
                    else -> old.id
                }
                st.copy(
                    servers = st.servers.filter { it.subId != sub.id } + r.servers,
                    subscriptions = st.subscriptions.map {
                        if (it.id != sub.id) it else it.copy(
                            name = r.meta.title.ifBlank { it.name },
                            lastUpdated = System.currentTimeMillis(),
                            upload = r.meta.upload, download = r.meta.download,
                            total = r.meta.total, expire = r.meta.expire,
                            updateIntervalHours = SubscriptionUpdatePolicy.updateInterval(it.updateIntervalHours, r.meta.updateIntervalHours),
                            supportUrl = r.meta.supportUrl, announce = r.meta.announce,
                            webPageUrl = r.meta.webPageUrl, sortType = r.meta.sortType,
                            autoConnect = r.meta.autoConnect, autoConnectType = r.meta.autoConnectType,
                            pingType = r.meta.pingType, proxyPingMode = r.meta.proxyPingMode,
                            proxyPingTimeoutSec = r.meta.proxyPingTimeoutSec,
                            preferredIpType = r.meta.preferredIpType, muxQuic = r.meta.muxQuic,
                            requestTimeoutSec = r.meta.requestTimeoutSec, routingEnabled = r.meta.routingEnabled ?: it.routingEnabled,
                            routingProfile = r.meta.routingProfile ?: it.routingProfile,
                            pinned = r.meta.pinned,
                            fallbackUrl = r.meta.fallbackUrl,
                            subInfoText = r.meta.subInfoText, subInfoColor = r.meta.subInfoColor,
                            subInfoButtonText = r.meta.subInfoButtonText, subInfoButtonLink = r.meta.subInfoButtonLink,
                            subExpire = r.meta.subExpire, subExpireButtonLink = r.meta.subExpireButtonLink,
                            excludeRoutes = r.meta.excludeRoutes,
                            perAppMode = r.meta.perAppMode,
                            perAppPackages = r.meta.perAppPackages,
                            perAppPackagesAdd = r.meta.perAppPackagesAdd,
                            xrayTunMtu = r.meta.xrayTunMtu,
                        )
                    },
                    selectedId = newSelected,
                )
            }
            if (applied) {
                if (!silent) toast("«${r.meta.title.ifBlank { current.name }}»: ${r.servers.size} серверов")
                offerUrlChange(sub.id, current.url, r.meta)
            }
        } catch (e: CancellationException) {
            // Отмена (например, закрытие экрана) — не ошибка: не показываем сообщение и не глотаем её
            throw e
        } catch (e: Exception) {
            if (!silent) showUpdateError(sub, e)
        } finally {
            updating.value = activeSubscriptionUpdates.decrementAndGet() > 0
            lock.unlock()
        }
    }

    private fun showUpdateError(sub: Subscription, e: Exception) {
        toast("Ошибка обновления «${sub.name}»: ${e.message}")
    }

    /** Провайдер просит сменить адрес подписки (new-url/new-domain) — подтверждаем у пользователя. */
    private fun offerUrlChange(subId: String, currentUrl: String, meta: SubscriptionMeta) {
        val target = SubscriptionUpdatePolicy.resolveUrlChange(currentUrl, meta.newUrl, meta.newDomain) ?: return
        _messages.tryEmit(
            UiMessage(
                text = "Провайдер просит сменить адрес подписки",
                actionLabel = "Применить",
                action = { applyUrlChange(subId, target) },
            )
        )
    }

    private fun applyUrlChange(subId: String, target: String) {
        Store.update { st ->
            st.copy(subscriptions = st.subscriptions.map {
                if (it.id != subId) it else it.copy(url = target)
            })
        }
        toast("Адрес подписки обновлён")
    }

    fun deleteSubscription(id: String) {
        Store.update { st ->
            st.copy(
                subscriptions = st.subscriptions.filter { it.id != id },
                servers = st.servers.filter { it.subId != id },
            )
        }
    }

    fun deleteServer(id: String) {
        Store.update { st -> st.copy(servers = st.servers.filter { it.id != id }) }
    }

    fun select(server: ServerProfile) {
        if (Store.state.value.selectedId == server.id) return
        Store.update { it.copy(selectedId = server.id) }
        if (NexoVpnService.running) NexoVpnService.start(getApplication()) // переподключение
    }

    fun updateSettings(block: (AppSettings) -> AppSettings) {
        Store.update { it.copy(settings = block(it.settings)) }
    }

    fun pingAll(servers: List<ServerProfile> = Store.state.value.servers) {
        val settings = Store.state.value.settings
        val sem = Semaphore(8)
        servers.forEach { Store.setPing(it.id, Store.PING_TESTING) }
        servers.forEach { p ->
            viewModelScope.launch(Dispatchers.IO) {
                sem.withPermit {
                    val d = runCatching {
                        Libv2ray.measureOutboundDelay(XrayConfigBuilder.buildForPing(p, settings), settings.pingUrl)
                    }.onFailure { android.util.Log.w("Nexo", "ping ${p.remark}: ${it.message}") }.getOrDefault(-1L)
                    Store.setPing(p.id, if (d > 0) d else Store.PING_FAILED)
                }
            }
        }
    }

    /** Выбрать сервер с минимальной задержкой. */
    fun selectFastest() {
        val pings = Store.pings.value
        val best = Store.state.value.servers
            .mapNotNull { s -> pings[s.id]?.takeIf { it > 0 }?.let { s to it } }
            .minByOrNull { it.second }?.first
        if (best == null) toast("Сначала проверьте пинг") else select(best)
    }

    /** Сервер для авто-подключения по subscription-autoconnect-type. */
    private fun autoConnectServer(
        servers: List<ServerProfile>,
        type: AutoConnectType,
        pings: Map<String, Long>,
    ): String? = when (type) {
        AutoConnectType.RANDOM -> servers.randomOrNull()?.id
        AutoConnectType.LOWEST_DELAY -> servers
            .mapNotNull { s -> pings[s.id]?.takeIf { it > 0 }?.let { s to it } }
            .minByOrNull { it.second }?.first?.id
            ?: servers.firstOrNull()?.id
        AutoConnectType.LASTUSED -> servers.firstOrNull()?.id
    }

    fun coreVersion(): String = runCatching { Libv2ray.checkVersionX() }.getOrDefault("—")

    suspend fun loadApps(): List<AppInfo> = withContext(Dispatchers.IO) {
        val pm = getApplication<Application>().packageManager
        val self = getApplication<Application>().packageName
        // Только приложения с иконкой на рабочем столе: их видно без QUERY_ALL_PACKAGES
        val launcher = android.content.Intent(android.content.Intent.ACTION_MAIN)
            .addCategory(android.content.Intent.CATEGORY_LAUNCHER)
        pm.queryIntentActivities(launcher, 0)
            .map { it.activityInfo.applicationInfo }
            .distinctBy { it.packageName }
            .filter { it.packageName != self }
            .map { AppInfo(it.packageName, pm.getApplicationLabel(it).toString(), (it.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0) }
            .sortedBy { it.label.lowercase() }
    }
}

private const val KEY_PENDING_IMPORT = "pending_import"
private const val KEY_PENDING_RENEWAL = "pending_renewal"

data class AppInfo(val packageName: String, val label: String, val system: Boolean)

package app.nexo.vpn.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.nexo.vpn.core.XrayConfigBuilder
import app.nexo.vpn.data.AppSettings
import app.nexo.vpn.data.LinkParser
import app.nexo.vpn.data.ServerProfile
import app.nexo.vpn.data.Store
import app.nexo.vpn.data.Subscription
import app.nexo.vpn.data.SubscriptionFetcher
import app.nexo.vpn.data.SubscriptionUpdatePolicy
import app.nexo.vpn.vpn.NexoVpnService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import libv2ray.Libv2ray

class MainViewModel(app: Application) : AndroidViewModel(app) {

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    val updating = MutableStateFlow(false)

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
    }

    private fun toast(msg: String) { _messages.tryEmit(msg) }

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
        if (!lock.tryLock()) return
        updating.value = activeSubscriptionUpdates.incrementAndGet() > 0
        try {
            // The subscription may have been deleted or edited before this coroutine started.
            val current = Store.state.value.subscriptions.firstOrNull { it.id == sub.id }
            if (!SubscriptionUpdatePolicy.canApply(current, sub)) return

            val settings = Store.state.value.settings
            val r = SubscriptionFetcher.fetch(
                getApplication(), current!!.url, current.id, settings.userAgent, settings.sendDeviceInfo
            )
            var applied = false
            Store.update { st ->
                val active = st.subscriptions.firstOrNull { it.id == sub.id }
                // A delete or URL change while the network request was running invalidates its result.
                if (!SubscriptionUpdatePolicy.canApply(active, current)) return@update st

                applied = true
                val old = st.selected
                val newSelected = when {
                    old == null -> r.servers.first().id
                    old.subId == sub.id -> (r.servers.firstOrNull { it.remark == old.remark } ?: r.servers.first()).id
                    else -> old.id
                }
                st.copy(
                    servers = st.servers.filter { it.subId != sub.id } + r.servers,
                    subscriptions = st.subscriptions.map {
                        if (it.id != sub.id) it else it.copy(
                            name = r.title ?: it.name,
                            lastUpdated = System.currentTimeMillis(),
                            upload = r.upload, download = r.download, total = r.total, expire = r.expire,
                            updateIntervalHours = r.updateIntervalHours,
                            supportUrl = r.supportUrl, announce = r.announce,
                        )
                    },
                    selectedId = newSelected,
                )
            }
            if (applied && !silent) toast("«${r.title ?: current.name}»: ${r.servers.size} серверов")
        } catch (e: Exception) {
            if (!silent) toast("Ошибка обновления «${sub.name}»: ${e.message}")
        } finally {
            updating.value = activeSubscriptionUpdates.decrementAndGet() > 0
            lock.unlock()
        }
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

    fun coreVersion(): String = runCatching { Libv2ray.checkVersionX() }.getOrDefault("—")

    suspend fun loadApps(): List<AppInfo> = withContext(Dispatchers.IO) {
        val pm = getApplication<Application>().packageManager
        val self = getApplication<Application>().packageName
        @Suppress("DEPRECATION")
        pm.getInstalledApplications(0)
            .filter { it.packageName != self }
            .map { AppInfo(it.packageName, pm.getApplicationLabel(it).toString(), (it.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0) }
            .sortedBy { it.label.lowercase() }
    }
}

data class AppInfo(val packageName: String, val label: String, val system: Boolean)

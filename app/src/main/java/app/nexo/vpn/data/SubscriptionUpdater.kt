package app.nexo.vpn.data

import android.content.Context
import kotlinx.coroutines.sync.Mutex
import java.util.concurrent.ConcurrentHashMap

/**
 * Загрузка подписки и применение результата к хранилищу. Общая для экрана и фонового
 * обновления (SubscriptionWorker): блокировки здесь не дают двум обновлениям одной
 * подписки идти одновременно, откуда бы они ни были запущены.
 */
object SubscriptionUpdater {

    sealed interface Outcome {
        /** Результат применён. */
        data class Applied(val title: String, val serverCount: Int, val previousUrl: String, val meta: SubscriptionMeta) : Outcome
        /** Эта подписка уже обновляется. */
        data object Busy : Outcome
        /** Подписку удалили или изменили, пока шла загрузка: результат отброшен. */
        data object Discarded : Outcome
    }

    /** Интервал по умолчанию, если провайдер его не прислал. */
    const val DEFAULT_INTERVAL_HOURS = 12

    private val locks = ConcurrentHashMap<String, Mutex>()

    /** Подписки, которым пора обновиться по интервалу провайдера. */
    fun due(subs: List<Subscription>, nowMs: Long = System.currentTimeMillis()): List<Subscription> =
        subs.filter {
            val hours = it.updateIntervalHours.takeIf { h -> h > 0 } ?: DEFAULT_INTERVAL_HOURS
            nowMs - it.lastUpdated > hours * 3_600_000L
        }

    /** Ошибки сети и разбора пробрасываются вызывающему. */
    suspend fun update(context: Context, sub: Subscription): Outcome {
        val lock = locks.getOrPut(sub.id) { Mutex() }
        // Повторный запрос не ставим в очередь за идущим: его результат был бы уже устаревшим.
        if (!lock.tryLock()) return Outcome.Busy
        try {
            val current = Store.state.value.subscriptions.firstOrNull { it.id == sub.id }
            if (!SubscriptionUpdatePolicy.canApply(current, sub)) return Outcome.Discarded

            val settings = Store.state.value.settings
            val r = SubscriptionFetcher.fetch(
                context, current!!.url, current.id, settings.effectiveUserAgent,
                current.requestTimeoutSec, current.fallbackUrl,
            )
            var applied = false
            Store.update { st ->
                val active = st.subscriptions.firstOrNull { it.id == sub.id }
                // Удаление или смена адреса во время загрузки делает её результат недействительным.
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
            return if (applied) {
                Outcome.Applied(r.meta.title.ifBlank { current.name }, r.servers.size, current.url, r.meta)
            } else {
                Outcome.Discarded
            }
        } finally {
            lock.unlock()
        }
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
}

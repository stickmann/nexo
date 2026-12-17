package app.nexo.vpn.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.TrafficStats
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.Process
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.nexo.vpn.R
import app.nexo.vpn.core.Geo
import app.nexo.vpn.core.XrayConfigBuilder
import app.nexo.vpn.data.AppSettings
import app.nexo.vpn.data.MuxQuic
import app.nexo.vpn.data.PreferredIpType
import app.nexo.vpn.data.PerAppMode
import app.nexo.vpn.data.PerAppPolicy
import app.nexo.vpn.data.ProviderRouting
import app.nexo.vpn.data.Store
import app.nexo.vpn.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import libv2ray.CoreCallbackHandler
import libv2ray.CoreController
import libv2ray.Libv2ray

sealed interface VpnStatus {
    data object Idle : VpnStatus
    data object Connecting : VpnStatus
    data class Connected(val serverId: String, val since: Long) : VpnStatus
    data class Error(val message: String) : VpnStatus
}

data class Traffic(
    val rxSpeed: Long = 0,
    val txSpeed: Long = 0,
    val rxTotal: Long = 0,
    val txTotal: Long = 0,
    /** время замера, обновляется раз в секунду */
    val timestamp: Long = 0,
)

class NexoVpnService : VpnService() {

    companion object {
        private const val TAG = "NexoVpn"
        private const val ACTION_START = "app.nexo.vpn.START"
        private const val ACTION_STOP = "app.nexo.vpn.STOP"
        private const val CHANNEL = "vpn"
        private const val NOTIFICATION_ID = 1

        private val _status = MutableStateFlow<VpnStatus>(VpnStatus.Idle)
        val status: StateFlow<VpnStatus> = _status.asStateFlow()

        private val _traffic = MutableStateFlow(Traffic())
        val traffic: StateFlow<Traffic> = _traffic.asStateFlow()

        val running: Boolean
            get() = _status.value is VpnStatus.Connected || _status.value is VpnStatus.Connecting

        /** Запуск или перезапуск (например, после смены сервера). Разрешение VPN должно быть уже выдано. */
        fun start(context: Context) {
            ContextCompat.startForegroundService(
                context, Intent(context, NexoVpnService::class.java).setAction(ACTION_START)
            )
        }

        /** Сбросить показанную ошибку (например, перед новой попыткой). */
        fun clearError() {
            if (_status.value is VpnStatus.Error) _status.value = VpnStatus.Idle
        }

        fun stop(context: Context) {
            runCatching {
                context.startService(Intent(context, NexoVpnService::class.java).setAction(ACTION_STOP))
            }.onFailure { _status.value = VpnStatus.Idle }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    @Volatile private var destroyed = false
    private var tun: ParcelFileDescriptor? = null
    private var controller: CoreController? = null
    private var trafficJob: Job? = null
    private var watchdogJob: Job? = null
    private var reconnectJob: Job? = null
    @Volatile private var networkCallback: ConnectivityManager.NetworkCallback? = null
    /** Сеть, через которую ядро подключалось в последний раз; смена — повод переподключиться. */
    @Volatile private var activeNetwork: Network? = null
    /** Времена недавних автоматических перезапусков: ограничение, чтобы не уйти в цикл. */
    private val autoRestarts = ArrayDeque<Long>()

    private val callback = object : CoreCallbackHandler {
        override fun startup(): Long = 0
        override fun shutdown(): Long = 0
        override fun onEmitStatus(code: Long, message: String?): Long {
            Log.d(TAG, "core: $code $message")
            return 0
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopVpn()
            return START_NOT_STICKY
        }
        // ACTION_START или null (перезапуск системой / always-on VPN)
        startVpn()
        return START_STICKY
    }

    private fun startVpn(auto: Boolean = false) {
        if (destroyed) return
        if (!auto) synchronized(autoRestarts) { autoRestarts.clear() }
        val profile = Store.selected
        startForegroundCompat(buildNotification(profile?.remark ?: "", connecting = true))
        if (profile == null) {
            _status.value = VpnStatus.Error("Сервер не выбран")
            stopVpn()
            return
        }
        _status.value = VpnStatus.Connecting
        scope.launch {
            lock.withLock {
                if (destroyed) return@withLock
                try {
                    teardown()
                    val settings = Store.state.value.settings
                    val sub = profile.subId?.let { id -> Store.state.value.subscriptions.firstOrNull { it.id == id } }
                    val (perAppMode, perAppPackages) = PerAppPolicy.effective(settings, sub, ::isInstalled)
                    val mtu = sub?.xrayTunMtu ?: 1500
                    val pfd = establishTun(settings, profile.remark, perAppMode, perAppPackages, mtu)
                        ?: throw IllegalStateException("Нет разрешения на VPN")
                    tun = pfd
                    // Geo.prepare() is asynchronous; wait for a complete, verified install before
                    // building a geoip-based routing config.
                    val geoAvailable = Geo.ensurePrepared(this@NexoVpnService)
                    val (routingEnabled, routingProfile) = ProviderRouting.resolve(settings, sub)
                    val config = XrayConfigBuilder.build(
                        profile, settings, geoAvailable,
                        sub?.muxQuic ?: MuxQuic.REJECT, routingEnabled,
                        sub?.preferredIpType ?: PreferredIpType.AUTO, sub?.excludeRoutes ?: emptyList(),
                        mtu, routingProfile,
                    )
                    val core = Libv2ray.newCoreController(callback)
                    controller = core
                    core.startLoop(config, pfd.fd)
                    _status.value = VpnStatus.Connected(profile.id, System.currentTimeMillis())
                    notify(buildNotification(profile.remark, connecting = false))
                    startTrafficMonitor()
                    startWatchdog()
                    watchNetwork()
                } catch (e: Throwable) {
                    Log.e(TAG, "start failed", e)
                    teardown()
                    _status.value = VpnStatus.Error(humanError(e.message ?: e.javaClass.simpleName))
                    ServiceCompat.stopForeground(this@NexoVpnService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        }
    }

    /** Ядро возвращает цепочку "a > b > c": показываем суть, известные случаи — по-русски. */
    private fun humanError(raw: String): String = when {
        "prohibited unless the server address is a private" in raw ->
            "Ядро Xray запрещает VLESS без шифрования к публичному адресу: нужен TLS или REALITY"
        "allowInsecure" in raw -> "Сервер требует allowInsecure, который удалён в Xray 26: нужен параметр pcs"
        else -> raw.substringAfterLast(" > ").ifBlank { raw }
    }

    private fun establishTun(settings: AppSettings, session: String, perAppMode: PerAppMode, perAppPackages: Set<String>, mtu: Int): ParcelFileDescriptor? {
        val b = Builder()
            .setSession(session)
            .setMtu(mtu)
            .addAddress("10.10.14.1", 30)
            .addRoute("0.0.0.0", 0)
            .addDnsServer("1.1.1.1")
        // IPv6 объявляется в VPN только если он включён. Если нет, Android сам блокирует
        // IPv6 для приложений внутри VPN (без allowFamily трафик семейства без адресов не уходит
        // мимо туннеля), и приложения сразу переходят на IPv4. Если же объявить IPv6 и
        // отбрасывать его в ядре, браузеры с собственным DNS (Chrome, DoH) выбирают IPv6 и
        // получают обрыв: ERR_CONNECTION_CLOSED / ERR_QUIC_PROTOCOL_ERROR.
        if (settings.ipv6) b.addAddress("fd66:6e78::1", 126).addRoute("::", 0)
        b.setMetered(false)
        b.setConfigureIntent(
            PendingIntent.getActivity(
                this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
            )
        )
        // Собственное приложение всегда вне туннеля, иначе трафик ядра зациклится.
        when (perAppMode) {
            PerAppMode.OFF -> b.addDisallowedApplication(packageName)
            PerAppMode.BYPASS -> {
                b.addDisallowedApplication(packageName)
                perAppPackages.filter { it != packageName }.forEach { pkg ->
                    try { b.addDisallowedApplication(pkg) } catch (_: PackageManager.NameNotFoundException) {}
                }
            }
            PerAppMode.PROXY_ONLY -> {
                val pkgs = PerAppPolicy.requireProxyOnlyPackages(perAppPackages, packageName)
                var added = 0
                pkgs.forEach { pkg ->
                    try {
                        b.addAllowedApplication(pkg)
                        added++
                    } catch (_: PackageManager.NameNotFoundException) {
                        Log.w(TAG, "Ignoring unavailable allowlisted package: $pkg")
                    }
                }
                // If every saved package was uninstalled, do not let an empty Android
                // allowlist silently fall back to routing all applications through VPN.
                check(added > 0) {
                    "Ни одно выбранное приложение не установлено. Обновите список приложений."
                }
            }
        }
        return b.establish()
    }

    private fun isInstalled(pkg: String): Boolean = try {
        packageManager.getApplicationInfo(pkg, 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    private fun startTrafficMonitor() {
        trafficJob?.cancel()
        trafficJob = scope.launch {
            val uid = Process.myUid()
            val rx0 = TrafficStats.getUidRxBytes(uid)
            val tx0 = TrafficStats.getUidTxBytes(uid)
            var lastRx = rx0
            var lastTx = tx0
            _traffic.value = Traffic(timestamp = System.currentTimeMillis())
            while (isActive) {
                delay(1000)
                val rx = TrafficStats.getUidRxBytes(uid)
                val tx = TrafficStats.getUidTxBytes(uid)
                _traffic.value = Traffic(rx - lastRx, tx - lastTx, rx - rx0, tx - tx0, System.currentTimeMillis())
                lastRx = rx; lastTx = tx
            }
        }
    }

    /**
     * Проверка, что соединение живо. Бывает, что значок VPN горит, а трафик не идёт: ядро
     * остановилось или соединения с сервером «повисли». Раз в минуту запрашиваем URL проверки
     * задержки через само ядро; после трёх неудач подряд (с короткими повторами) перезапускаемся.
     */
    private fun startWatchdog() {
        watchdogJob?.cancel()
        watchdogJob = scope.launch {
            var failures = 0
            while (isActive) {
                delay(if (failures == 0) 60_000 else 10_000)
                val core = controller ?: continue
                if (_status.value !is VpnStatus.Connected) continue
                if (!core.isRunning) {
                    Log.w(TAG, "core stopped unexpectedly, restarting")
                    autoRestart("ядро остановилось")
                    return@launch
                }
                // Без сети проверять нечего: перезапуск не поможет, дождёмся её появления
                if (!hasUnderlyingNetwork()) { failures = 0; continue }
                val ok = runCatching { core.measureDelay(Store.state.value.settings.pingUrl) > 0 }.getOrDefault(false)
                failures = if (ok) 0 else failures + 1
                if (failures >= 3) {
                    Log.w(TAG, "health check failed 3 times, restarting")
                    autoRestart("сервер не отвечает")
                    return@launch
                }
            }
        }
    }

    private fun hasUnderlyingNetwork(): Boolean {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return true
        // Nexo вне туннеля, поэтому activeNetwork для него — настоящая сеть, а не VPN
        val caps = cm.getNetworkCapabilities(cm.activeNetwork ?: return false) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    /**
     * Следим за основной сетью (Wi-Fi, мобильная). Nexo исключён из туннеля, поэтому для него
     * основная сеть — настоящая, а не VPN. При переходе на другую сеть старые соединения ядра
     * остаются привязаны к исчезнувшему интерфейсу: перезапускаем ядро на новой сети.
     */
    private fun watchNetwork() {
        if (networkCallback != null) return
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = onNetworkChanged(network)
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                // Отмечаем исходную сеть, если onAvailable пришёл раньше Connected
                if (activeNetwork == null) activeNetwork = network
            }
        }
        runCatching { cm.registerDefaultNetworkCallback(cb) }
            .onSuccess { networkCallback = cb }
            .onFailure { Log.w(TAG, "registerDefaultNetworkCallback", it) }
    }

    private fun unwatchNetwork() {
        reconnectJob?.cancel()
        reconnectJob = null
        val cb = networkCallback ?: return
        networkCallback = null
        activeNetwork = null
        runCatching { getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(cb) }
    }

    private fun onNetworkChanged(network: Network) {
        runCatching { setUnderlyingNetworks(arrayOf(network)) }
        val previous = activeNetwork
        activeNetwork = network
        // Первый вызов сразу после регистрации сообщает текущую сеть — это не смена
        if (previous == null || previous == network) return
        if (!Store.state.value.settings.reconnectOnNetworkChange) return
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            // Переключение сетей приходит пачкой событий: ждём, пока сеть устоится
            delay(1_500)
            if (_status.value is VpnStatus.Connected) {
                Log.i(TAG, "network changed, reconnecting")
                autoRestart("сменилась сеть")
            }
        }
    }

    /** Не больше 5 автоматических перезапусков за 5 минут, дальше — ошибка вместо цикла. */
    private fun autoRestart(reason: String) {
        val now = System.currentTimeMillis()
        val allowed = synchronized(autoRestarts) {
            while (autoRestarts.isNotEmpty() && now - autoRestarts.first() > 5 * 60_000L) autoRestarts.removeFirst()
            if (autoRestarts.size >= 5) false else { autoRestarts.addLast(now); true }
        }
        if (allowed) {
            startVpn(auto = true)
        } else {
            Log.e(TAG, "too many automatic restarts ($reason), giving up")
            _status.value = VpnStatus.Error("Соединение постоянно обрывается ($reason). Попробуйте другой сервер")
            stopVpnKeepingError()
        }
    }

    private fun stopVpnKeepingError() {
        unwatchNetwork()
        scope.launch {
            lock.withLock {
                teardown()
                if (!destroyed) {
                    ServiceCompat.stopForeground(this@NexoVpnService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        }
    }

    private fun teardown() {
        trafficJob?.cancel()
        trafficJob = null
        watchdogJob?.cancel()
        watchdogJob = null
        _traffic.value = Traffic()
        runCatching { controller?.stopLoop() }.onFailure { Log.w(TAG, "stopLoop", it) }
        controller = null
        runCatching { tun?.close() }
        tun = null
    }

    private fun stopVpn() {
        unwatchNetwork()
        scope.launch {
            lock.withLock {
                teardown()
                if (!destroyed) {
                    _status.value = VpnStatus.Idle
                    ServiceCompat.stopForeground(this@NexoVpnService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        }
    }

    override fun onRevoke() {
        stopVpn()
    }

    override fun onDestroy() {
        // Prevent queued starts from acquiring the lock after destruction begins.
        // Wait for any in-flight start/stop transition before releasing native core and TUN.
        destroyed = true
        unwatchNetwork()
        runBlocking(Dispatchers.IO) {
            lock.withLock { teardown() }
        }
        if (_status.value !is VpnStatus.Error) _status.value = VpnStatus.Idle
        scope.cancel()
        super.onDestroy()
    }

    // ---- уведомления ----

    private fun startForegroundCompat(n: Notification) {
        createChannel()
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        ServiceCompat.startForeground(this, NOTIFICATION_ID, n, type)
    }

    private fun notify(n: Notification) {
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, n)
    }

    private fun createChannel() {
        val ch = NotificationChannel(CHANNEL, "VPN", NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
    }

    private fun buildNotification(server: String, connecting: Boolean): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, NexoVpnService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_shield)
            .setContentTitle(if (connecting) "Подключение…" else "Подключено")
            .setContentText(server)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(0, "Отключить", stop)
            .build()
    }
}

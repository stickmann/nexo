package app.nexo.vpn.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.nexo.vpn.BuildConfig
import app.nexo.vpn.data.defaultUserAgent
import app.nexo.vpn.data.effectiveUserAgent
import app.nexo.vpn.core.Geo
import app.nexo.vpn.data.PerAppMode
import app.nexo.vpn.data.PingSetting
import app.nexo.vpn.data.RoutingMode
import app.nexo.vpn.data.Store

private class EditField(val title: String, val value: String, val apply: (String) -> Unit)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(vm: MainViewModel, openAppPicker: () -> Unit, openLogs: () -> Unit, modifier: Modifier = Modifier) {
    val state by Store.state.collectAsStateWithLifecycle()
    val s = state.settings
    val context = LocalContext.current
    val geo = remember { Geo.available(context) }
    var edit by remember { mutableStateOf<EditField?>(null) }
    val itemColors = ListItemDefaults.colors(containerColor = Bg)

    Column(modifier.fillMaxSize()) {
        TopAppBar(title = { Text("Настройки") }, colors = TopAppBarDefaults.topAppBarColors(containerColor = Bg))
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Section("Маршрутизация")
            SwitchItem(
                "Маршрутизация от провайдера",
                "Применять правила, которые присылает подписка",
                !s.ignoreProviderRouting,
            ) { v -> vm.updateSettings { it.copy(ignoreProviderRouting = !v) } }
            if (!s.ignoreProviderRouting) {
                state.subscriptions.filter { it.routingEnabled && it.routingProfile != null }.forEach { sub ->
                    ListItem(
                        headlineContent = { Text("«${sub.name}»: профиль «${sub.routingProfile!!.name}»") },
                        supportingContent = { Text("Для серверов этой подписки действует профиль провайдера, а не режим ниже") },
                        colors = itemColors,
                    )
                }
            }
            RoutingMode.entries.forEach { mode ->
                val enabled = mode != RoutingMode.BYPASS_RU || geo
                ListItem(
                    headlineContent = { Text(mode.title) },
                    supportingContent = { Text(if (enabled) mode.hint else "geoip.dat не найден в сборке") },
                    leadingContent = { RadioButton(selected = s.routing == mode, onClick = null, enabled = enabled) },
                    colors = itemColors,
                    modifier = Modifier.clickable(enabled = enabled) { vm.updateSettings { it.copy(routing = mode) } },
                )
            }

            Section("Раздельное туннелирование")
            PerAppMode.entries.forEach { mode ->
                ListItem(
                    headlineContent = { Text(mode.title) },
                    leadingContent = { RadioButton(selected = s.perAppMode == mode, onClick = null) },
                    colors = itemColors,
                    modifier = Modifier.clickable { vm.updateSettings { it.copy(perAppMode = mode) } },
                )
            }
            if (s.perAppMode != PerAppMode.OFF) {
                ListItem(
                    headlineContent = { Text("Выбрать приложения") },
                    supportingContent = { Text("Выбрано: ${s.perAppPackages.size}") },
                    trailingContent = { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null) },
                    colors = itemColors,
                    modifier = Modifier.clickable(onClick = openAppPicker),
                )
            }

            Section("Соединение")
            ListItem(
                headlineContent = { Text("DNS-серверы") },
                supportingContent = { Text(s.dns) },
                colors = itemColors,
                modifier = Modifier.clickable {
                    edit = EditField("DNS-серверы (через запятую)", s.dns) { v -> vm.updateSettings { it.copy(dns = v) } }
                },
            )
            SwitchItem("IPv6", "Маршрутизировать IPv6-трафик", s.ipv6) { v -> vm.updateSettings { it.copy(ipv6 = v) } }
            SwitchItem("Mux", "Мультиплексирование (не для XTLS Vision)", s.mux) { v -> vm.updateSettings { it.copy(mux = v) } }
            SwitchItem(
                "Переподключаться при смене сети",
                "При переходе между Wi-Fi и мобильной сетью соединение восстанавливается само",
                s.reconnectOnNetworkChange,
            ) { v -> vm.updateSettings { it.copy(reconnectOnNetworkChange = v) } }
            Section("Проверка задержки")
            PingSetting.entries.forEach { mode ->
                ListItem(
                    headlineContent = { Text(mode.title) },
                    supportingContent = { Text(mode.hint) },
                    leadingContent = { RadioButton(selected = s.pingType == mode, onClick = null) },
                    colors = itemColors,
                    modifier = Modifier.clickable { vm.updateSettings { it.copy(pingType = mode) } },
                )
            }
            ListItem(
                headlineContent = { Text("URL проверки задержки") },
                supportingContent = { Text(s.pingUrl) },
                colors = itemColors,
                modifier = Modifier.clickable {
                    edit = EditField("URL проверки задержки", s.pingUrl) { v -> vm.updateSettings { it.copy(pingUrl = v) } }
                },
            )

            Section("Подписки")
            SwitchItem("Автообновление", "Обновлять подписки в фоне по интервалу провайдера (по умолчанию раз в 12 часов)", s.autoUpdateSubs) { v ->
                vm.updateSettings { it.copy(autoUpdateSubs = v) }
            }
            ListItem(
                headlineContent = { Text("User-Agent") },
                supportingContent = { Text(s.effectiveUserAgent) },
                colors = itemColors,
                modifier = Modifier.clickable {
                    edit = EditField("User-Agent (пусто — по умолчанию)", s.effectiveUserAgent) { v ->
                        // Значение по умолчанию не сохраняем: тогда номер версии обновляется вместе с приложением
                        vm.updateSettings { it.copy(userAgent = if (v == defaultUserAgent()) "" else v) }
                    }
                },
            )

            Section("Диагностика")
            ListItem(
                headlineContent = { Text("Журнал") },
                supportingContent = { Text("Сообщения ядра и приложения · уровень ${s.logLevel}") },
                trailingContent = { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null) },
                colors = itemColors,
                modifier = Modifier.clickable(onClick = openLogs),
            )

            Section("О приложении")
            ListItem(
                headlineContent = { Text("Nexo ${BuildConfig.VERSION_NAME}") },
                supportingContent = { Text(remember { vm.coreVersion() }) },
                colors = itemColors,
            )
            val appUpdate by vm.appUpdate.collectAsStateWithLifecycle()
            ListItem(
                headlineContent = { Text("Проверить обновления") },
                supportingContent = {
                    Text(
                        when (appUpdate) {
                            UpdateState.Checking -> "Проверка…"
                            is UpdateState.Available -> "Доступна версия ${(appUpdate as UpdateState.Available).release.version}"
                            is UpdateState.Downloading -> "Загрузка обновления…"
                            else -> "Новые версии загружаются с GitHub"
                        }
                    )
                },
                colors = itemColors,
                modifier = Modifier.clickable {
                    if (appUpdate is UpdateState.Available) vm.startAppUpdate() else vm.checkAppUpdate(manual = true)
                },
            )
            SwitchItem("Проверять при запуске", "Сообщать о новой версии приложения", s.checkAppUpdates) { v ->
                vm.updateSettings { it.copy(checkAppUpdates = v) }
            }
            Text(
                "Настройки применяются при следующем подключении или обновлении подписки.",
                color = Muted, fontSize = 12.sp, modifier = Modifier.padding(16.dp),
            )
        }
    }

    edit?.let { f ->
        var text by remember(f) { mutableStateOf(f.value) }
        AlertDialog(
            onDismissRequest = { edit = null },
            title = { Text(f.title) },
            text = { OutlinedTextField(text, { text = it }, singleLine = true) },
            confirmButton = { TextButton(onClick = { f.apply(text.trim()); edit = null }) { Text("Сохранить") } },
            dismissButton = { TextButton(onClick = { edit = null }) { Text("Отмена") } },
        )
    }
}

@Composable
private fun Section(title: String) {
    HorizontalDivider(color = Surface1)
    Text(
        title, color = Accent, fontWeight = FontWeight.SemiBold, fontSize = 13.sp,
        modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
    )
}

@Composable
private fun SwitchItem(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(subtitle) },
        trailingContent = { Switch(checked = checked, onCheckedChange = onChange) },
        colors = ListItemDefaults.colors(containerColor = Bg),
        modifier = Modifier.clickable { onChange(!checked) },
    )
}

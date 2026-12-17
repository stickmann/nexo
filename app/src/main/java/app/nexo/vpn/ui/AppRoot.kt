package app.nexo.vpn.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.ui.unit.dp
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.compose.collectAsStateWithLifecycle

private enum class Tab(val title: String, val icon: ImageVector) {
    HOME("Главная", Icons.Rounded.Home),
    SERVERS("Серверы", Icons.Rounded.Dns),
    SETTINGS("Настройки", Icons.Rounded.Settings),
}

@Composable
fun AppRoot(vm: MainViewModel, onToggleVpn: () -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var showAppPicker by rememberSaveable { mutableStateOf(false) }
    var showLogs by rememberSaveable { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(Unit) {
        vm.messages.collect { msg ->
            val result = snackbar.showSnackbar(
                message = msg.text,
                actionLabel = msg.actionLabel,
                withDismissAction = msg.actionLabel != null,
                duration = if (msg.actionLabel != null) SnackbarDuration.Long else SnackbarDuration.Short,
            )
            if (result == SnackbarResult.ActionPerformed) msg.action?.invoke()
        }
    }

    val pendingImport by vm.pendingImport.collectAsStateWithLifecycle()
    pendingImport?.let { text ->
        ImportConfirmDialog(text, onConfirm = vm::confirmImport, onDismiss = vm::cancelImport)
    }

    val appUpdate by vm.appUpdate.collectAsStateWithLifecycle()
    AppUpdateDialog(appUpdate, onUpdate = vm::startAppUpdate, onCancelDownload = vm::cancelAppUpdateDownload,
        onDismiss = vm::dismissAppUpdate)

    if (showAppPicker) {
        BackHandler { showAppPicker = false }
        AppPickerScreen(vm = vm, onBack = { showAppPicker = false })
        return
    }
    if (showLogs) {
        BackHandler { showLogs = false }
        LogScreen(vm = vm, onBack = { showLogs = false })
        return
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            NavigationBar(containerColor = Surface1) {
                Tab.entries.forEachIndexed { i, t ->
                    NavigationBarItem(
                        selected = tab == i,
                        onClick = { tab = i },
                        icon = { Icon(t.icon, null) },
                        label = { Text(t.title) },
                        colors = NavigationBarItemDefaults.colors(indicatorColor = Accent.copy(alpha = 0.25f)),
                    )
                }
            }
        },
    ) { padding ->
        val m = Modifier.padding(padding)
        when (Tab.entries[tab]) {
            Tab.HOME -> HomeScreen(vm, onToggleVpn, openServers = { tab = 1 }, modifier = m)
            Tab.SERVERS -> ServersScreen(vm, modifier = m)
            Tab.SETTINGS -> SettingsScreen(vm, openAppPicker = { showAppPicker = true }, openLogs = { showLogs = true }, modifier = m)
        }
    }
}

@Composable
private fun ImportConfirmDialog(text: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val preview = remember(text) { text.replace(Regex("\\s+"), " ").take(180) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Импортировать данные?") },
        text = {
            Text(
                "Nexo получит данные из внешней ссылки. Если это подписка, приложение загрузит её " +
                    "с указанного сервера только после вашего подтверждения.\n\n$preview"
            )
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text("Импортировать") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

/** Диалог обновления: описание версии, загрузка с прогрессом, затем системный установщик. */
@Composable
private fun AppUpdateDialog(
    state: UpdateState,
    onUpdate: () -> Unit,
    onCancelDownload: () -> Unit,
    onDismiss: () -> Unit,
) {
    val release = when (state) {
        is UpdateState.Available -> state.release
        is UpdateState.Downloading -> state.release
        else -> return
    }
    val downloading = state as? UpdateState.Downloading
    AlertDialog(
        onDismissRequest = { if (downloading == null) onDismiss() },
        title = { Text("Доступна версия ${release.version}") },
        text = {
            Column {
                if (release.notes.isNotBlank()) {
                    Text(
                        release.notes,
                        modifier = Modifier.heightIn(max = 240.dp).verticalScroll(rememberScrollState()),
                    )
                }
                if (downloading != null) {
                    Text("Загрузка… ${(downloading.progress * 100).toInt()}%", modifier = Modifier.padding(top = 12.dp))
                    LinearProgressIndicator(
                        progress = { downloading.progress },
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    )
                } else if (release.size > 0) {
                    Text("Размер: ${formatBytes(release.size)}", modifier = Modifier.padding(top = 12.dp))
                }
            }
        },
        confirmButton = {
            if (downloading == null) TextButton(onClick = onUpdate) { Text("Обновить") }
        },
        dismissButton = {
            if (downloading != null) TextButton(onClick = onCancelDownload) { Text("Отмена") }
            else TextButton(onClick = onDismiss) { Text("Позже") }
        },
    )
}

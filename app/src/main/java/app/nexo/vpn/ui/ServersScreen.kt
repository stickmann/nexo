package app.nexo.vpn.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.nexo.vpn.data.ServerProfile
import app.nexo.vpn.data.ServerSort
import app.nexo.vpn.data.Store
import app.nexo.vpn.data.SubscriptionFetcher
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServersScreen(vm: MainViewModel, modifier: Modifier = Modifier) {
    val state by Store.state.collectAsStateWithLifecycle()
    val pings by Store.pings.collectAsStateWithLifecycle()
    val updating by vm.updating.collectAsStateWithLifecycle()
    val clipboard = LocalClipboardManager.current

    var menu by remember { mutableStateOf(false) }
    var addSubDialog by remember { mutableStateOf(false) }
    var actionsFor by remember { mutableStateOf<ServerProfile?>(null) }

    val scanner = rememberLauncherForActivityResult(ScanContract()) { r ->
        r.contents?.let(vm::importText)
    }
    val scan = {
        scanner.launch(
            ScanOptions().setPrompt("Наведите камеру на QR-код").setBeepEnabled(false)
                .setOrientationLocked(false).setDesiredBarcodeFormats(ScanOptions.QR_CODE)
        )
    }
    val paste = { vm.importText(clipboard.getText()?.text.orEmpty()) }

    Column(modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("Серверы") },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = Bg),
            actions = {
                IconButton(onClick = { vm.pingAll() }) { Icon(Icons.Rounded.Speed, "Проверить пинг") }
                IconButton(onClick = vm::selectFastest) { Icon(Icons.Rounded.Bolt, "Самый быстрый") }
                IconButton(onClick = vm::updateAll, enabled = !updating) { Icon(Icons.Rounded.Sync, "Обновить подписки") }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.Add, "Добавить") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(
                            text = { Text("Вставить из буфера") },
                            leadingIcon = { Icon(Icons.Rounded.ContentPaste, null) },
                            onClick = { menu = false; paste() },
                        )
                        DropdownMenuItem(
                            text = { Text("Добавить подписку") },
                            leadingIcon = { Icon(Icons.Rounded.Link, null) },
                            onClick = { menu = false; addSubDialog = true },
                        )
                        DropdownMenuItem(
                            text = { Text("Сканировать QR-код") },
                            leadingIcon = { Icon(Icons.Rounded.QrCodeScanner, null) },
                            onClick = { menu = false; scan() },
                        )
                    }
                }
            },
        )
        if (updating) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Accent, trackColor = Surface1)

        if (state.servers.isEmpty()) {
            EmptyState(onPaste = paste, onAddSub = { addSubDialog = true }, onScan = scan)
        } else {
            LazyColumn(
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val groups = state.subscriptions
                    .sortedByDescending { it.pinned }
                    .map { it.id to it.name } + (null to "Добавленные вручную")
                groups.forEach { (subId, title) ->
                    val sub = state.subscriptions.firstOrNull { it.id == subId }
                    val list = sortServers(
                        state.servers.filter { it.subId == subId },
                        sub?.sortType ?: ServerSort.WITHOUT,
                        pings,
                    )
                    if (list.isEmpty() && subId == null) return@forEach
                    item(key = "h_$subId") {
                        GroupHeader(
                            title = title,
                            count = list.size,
                            onPing = { vm.pingAll(list) },
                            onRefresh = subId?.let { id -> { vm.updateSubscription(id) } },
                            onDelete = subId?.let { id -> { vm.deleteSubscription(id) } },
                        )
                    }
                    items(list, key = { it.id }) { s ->
                        ServerItem(
                            server = s,
                            selected = s.id == state.selected?.id,
                            ping = pings[s.id],
                            onClick = { vm.select(s) },
                            onLongClick = { actionsFor = s },
                        )
                    }
                }
            }
        }
    }

    if (addSubDialog) {
        AddSubscriptionDialog(
            onDismiss = { addSubDialog = false },
            onAdd = { url, name -> addSubDialog = false; vm.addSubscription(url, name) },
        )
    }
    actionsFor?.let { s ->
        AlertDialog(
            onDismissRequest = { actionsFor = null },
            title = { Text(s.remark) },
            text = { Text("${s.summary}\n${s.address}:${s.port}") },
            confirmButton = {
                TextButton(onClick = {
                    clipboard.setText(AnnotatedString(s.rawLink)); actionsFor = null
                }, enabled = s.rawLink.isNotBlank()) { Text("Копировать ссылку") }
            },
            dismissButton = {
                TextButton(onClick = { vm.deleteServer(s.id); actionsFor = null }) { Text("Удалить", color = Red) }
            },
        )
    }
}

@Composable
private fun GroupHeader(
    title: String, count: Int, onPing: () -> Unit, onRefresh: (() -> Unit)?, onDelete: (() -> Unit)?,
) {
    var menu by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("$count серверов", color = Muted, fontSize = 12.sp)
        }
        IconButton(onClick = onPing) { Icon(Icons.Rounded.Speed, "Пинг", tint = Muted) }
        if (onRefresh != null) IconButton(onClick = onRefresh) { Icon(Icons.Rounded.Refresh, "Обновить", tint = Muted) }
        if (onDelete != null) Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, null, tint = Muted) }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(
                    text = { Text("Удалить подписку") },
                    leadingIcon = { Icon(Icons.Rounded.Delete, null) },
                    onClick = { menu = false; confirm = true },
                )
            }
        }
    }
    if (confirm && onDelete != null) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Удалить «$title»?") },
            text = { Text("Подписка и все её серверы будут удалены.") },
            confirmButton = { TextButton(onClick = { confirm = false; onDelete() }) { Text("Удалить", color = Red) } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Отмена") } },
        )
    }
}

/** Сортировка серверов внутри группы по параметру подписки; недоступные/непроверенные — в конец. */
private fun sortServers(list: List<ServerProfile>, sort: ServerSort, pings: Map<String, Long>): List<ServerProfile> =
    when (sort) {
        ServerSort.WITHOUT -> list
        ServerSort.ALPHABET -> list.sortedBy { it.remark.lowercase() }
        ServerSort.PING -> list.sortedBy { s ->
            val p = pings[s.id]
            if (p == null || p < 0) Long.MAX_VALUE else p
        }
    }

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ServerItem(server: ServerProfile, selected: Boolean, ping: Long?, onClick: () -> Unit, onLongClick: () -> Unit) {
    val (flag, name) = splitFlag(server.remark)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) Accent.copy(alpha = 0.12f) else Surface1)
            .border(1.dp, if (selected) Accent else Color.Transparent, RoundedCornerShape(14.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        FlagBadge(flag, server.protocol.title)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(name, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(server.serverDescription.ifBlank { server.summary }, color = Muted, fontSize = 12.sp)
        }
        PingBadge(ping)
        if (selected) {
            Spacer(Modifier.width(8.dp))
            Icon(Icons.Rounded.CheckCircle, null, tint = Accent, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
fun FlagBadge(flag: String?, protocol: String) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.size(40.dp).clip(CircleShape).background(Surface2),
    ) {
        if (flag != null) Text(flag, fontSize = 22.sp)
        else Text(protocol.take(2).uppercase(), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Accent)
    }
}

@Composable
fun PingBadge(ping: Long?) {
    when {
        ping == null -> {}
        ping == Store.PING_TESTING -> Text("···", color = Muted, fontSize = 13.sp)
        ping < 0 -> Text("—", color = Red, fontSize = 13.sp)
        else -> {
            val c = when { ping < 300 -> Green; ping < 800 -> Amber; else -> Red }
            Text("$ping мс", color = c, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
private fun EmptyState(onPaste: () -> Unit, onAddSub: () -> Unit, onScan: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(Icons.Rounded.Link, null, tint = Muted, modifier = Modifier.size(56.dp))
        Spacer(Modifier.height(12.dp))
        Text("Нет серверов", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        Text(
            "Добавьте ссылку на подписку от вашего провайдера или отдельный сервер (vless, vmess, trojan, ss)",
            color = Muted, fontSize = 14.sp, modifier = Modifier.padding(top = 6.dp, bottom = 20.dp),
        )
        Button(onClick = onPaste, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Rounded.ContentPaste, null); Spacer(Modifier.width(8.dp)); Text("Вставить из буфера")
        }
        OutlinedButton(onClick = onAddSub, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Rounded.Link, null); Spacer(Modifier.width(8.dp)); Text("Добавить подписку")
        }
        OutlinedButton(onClick = onScan, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Rounded.QrCodeScanner, null); Spacer(Modifier.width(8.dp)); Text("Сканировать QR-код")
        }
    }
}

@Composable
private fun AddSubscriptionDialog(onDismiss: () -> Unit, onAdd: (String, String) -> Unit) {
    var url by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    val valid = SubscriptionFetcher.isSupportedUrl(url)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Новая подписка") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(url, { url = it }, label = { Text("URL подписки") }, singleLine = true)
                OutlinedTextField(name, { name = it }, label = { Text("Название (необязательно)") }, singleLine = true)
            }
        },
        confirmButton = { TextButton(onClick = { onAdd(url, name) }, enabled = valid) { Text("Добавить") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

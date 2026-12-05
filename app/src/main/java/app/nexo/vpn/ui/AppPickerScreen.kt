package app.nexo.vpn.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.nexo.vpn.data.Store
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppPickerScreen(vm: MainViewModel, onBack: () -> Unit) {
    val state by Store.state.collectAsStateWithLifecycle()
    val selected = state.settings.perAppPackages
    val apps by produceState<List<AppInfo>?>(null) { value = vm.loadApps() }
    var query by remember { mutableStateOf("") }
    var showSystem by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("Приложения (${selected.size})") },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Назад") } },
            actions = {
                FilterChip(selected = showSystem, onClick = { showSystem = !showSystem }, label = { Text("Системные") })
            },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = Bg),
        )
        OutlinedTextField(
            value = query, onValueChange = { query = it },
            leadingIcon = { Icon(Icons.Rounded.Search, null) },
            placeholder = { Text("Поиск") }, singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        )
        val list = apps
        if (list == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        } else {
            AppList(vm, list, query, showSystem, selected)
        }
    }
}

@Composable
private fun AppList(vm: MainViewModel, list: List<AppInfo>, query: String, showSystem: Boolean, selected: Set<String>) {
    run {
        val filtered = remember(list, query, showSystem, selected) {
            list.filter { (showSystem || !it.system || it.packageName in selected) &&
                (query.isBlank() || it.label.contains(query, true) || it.packageName.contains(query, true)) }
                .sortedByDescending { it.packageName in selected }
        }
        LazyColumn {
            items(filtered, key = { it.packageName }) { app ->
                val checked = app.packageName in selected
                val toggle = {
                    vm.updateSettings {
                        it.copy(perAppPackages = if (checked) it.perAppPackages - app.packageName else it.perAppPackages + app.packageName)
                    }
                }
                ListItem(
                    headlineContent = { Text(app.label) },
                    supportingContent = { Text(app.packageName) },
                    leadingContent = { AppIcon(app.packageName) },
                    trailingContent = { Checkbox(checked = checked, onCheckedChange = { toggle() }) },
                    colors = ListItemDefaults.colors(containerColor = Bg),
                    modifier = Modifier.clickable { toggle() },
                )
            }
        }
    }
}

@Composable
private fun AppIcon(pkg: String) {
    val context = LocalContext.current
    val icon by produceState<ImageBitmap?>(null, pkg) {
        value = withContext(Dispatchers.IO) {
            runCatching { context.packageManager.getApplicationIcon(pkg).toBitmap(96, 96).asImageBitmap() }.getOrNull()
        }
    }
    Box(Modifier.size(40.dp)) {
        icon?.let { Image(it, null, Modifier.size(40.dp)) }
    }
}

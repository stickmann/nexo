package app.nexo.vpn.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.nexo.vpn.core.CoreLog
import app.nexo.vpn.data.Store
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Журнал ядра и приложения: просмотр, копирование и отправка для поддержки. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LogScreen(vm: MainViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val state by Store.state.collectAsStateWithLifecycle()
    val level = state.settings.logLevel
    var lines by remember { mutableStateOf<List<String>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    val listState = rememberLazyListState()

    LaunchedEffect(reload) {
        lines = null
        withContext(Dispatchers.IO) {
            runCatching { CoreLog.read() }
                .onSuccess { lines = it; error = null }
                .onFailure { lines = emptyList(); error = "Не удалось прочитать журнал: ${it.message}" }
        }
        lines?.let { if (it.isNotEmpty()) listState.scrollToItem(it.lastIndex) }
    }

    fun report(): String = CoreLog.report(CoreLog.header(vm.coreVersion()), lines.orEmpty())

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("Журнал") },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Назад") } },
            actions = {
                IconButton(onClick = { reload++ }) { Icon(Icons.Rounded.Refresh, "Обновить") }
                IconButton(onClick = {
                    val cm = context.getSystemService(ClipboardManager::class.java)
                    cm.setPrimaryClip(ClipData.newPlainText("Nexo log", report()))
                    Toast.makeText(context, "Журнал скопирован", Toast.LENGTH_SHORT).show()
                }, enabled = !lines.isNullOrEmpty()) { Icon(Icons.Rounded.ContentCopy, "Копировать") }
                IconButton(onClick = {
                    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, report())
                    context.startActivity(Intent.createChooser(send, "Отправить журнал"))
                }, enabled = !lines.isNullOrEmpty()) { Icon(Icons.Rounded.Share, "Поделиться") }
            },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = Bg),
        )
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CoreLog.LEVELS.forEach { l ->
                FilterChip(
                    selected = level == l,
                    onClick = { vm.updateSettings { it.copy(logLevel = l) } },
                    label = { Text(l) },
                )
            }
        }
        Text(
            "Уровень подробности ядра применяется при следующем подключении. Журнал может содержать " +
                "адреса серверов и сайтов: отправляйте его только тем, кому доверяете.",
            color = Muted, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        val list = lines
        when {
            list == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            list.isEmpty() -> Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Text(error ?: "Журнал пуст. Подключитесь и откройте экран снова", color = Muted)
            }
            else -> LazyColumn(state = listState, modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp)) {
                items(list) { line ->
                    Text(
                        line,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        lineHeight = 14.sp,
                        color = lineColor(line),
                        modifier = Modifier.padding(vertical = 1.dp),
                    )
                }
            }
        }
    }
}

/** Формат logcat -v time: «12-17 23:00:01.123 E/Tag( 123): …» — цвет по уровню. */
private fun lineColor(line: String): Color {
    val lvl = line.getOrNull(19)
    return when (lvl) {
        'E', 'F' -> Red
        'W' -> Amber
        else -> Color.White.copy(alpha = 0.85f)
    }
}

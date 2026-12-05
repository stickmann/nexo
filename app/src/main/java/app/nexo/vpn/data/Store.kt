package app.nexo.vpn.data

import android.content.Context
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.Json
import java.io.File

/** Простое хранилище состояния приложения в JSON-файле. */
object Store {
    const val PING_TESTING = -2L
    const val PING_FAILED = -1L

    private lateinit var file: File
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private val _state = MutableStateFlow(AppState())
    val state: StateFlow<AppState> = _state.asStateFlow()

    /** id сервера -> задержка в мс (или PING_*) */
    val pings = MutableStateFlow<Map<String, Long>>(emptyMap())

    fun init(context: Context) {
        file = File(context.filesDir, "state.json")
        if (file.exists()) {
            runCatching { _state.value = json.decodeFromString(AppState.serializer(), file.readText()) }
                .onFailure { Log.e("Nexo", "Cannot read state", it) }
        }
    }

    val selected: ServerProfile? get() = _state.value.selected

    @Synchronized
    fun update(block: (AppState) -> AppState) {
        _state.value = block(_state.value)
        save()
    }

    fun setPing(id: String, value: Long) = pings.update { it + (id to value) }

    private fun save() {
        runCatching {
            val tmp = File(file.parentFile, "state.json.tmp")
            tmp.writeText(json.encodeToString(AppState.serializer(), _state.value))
            if (!tmp.renameTo(file)) {
                file.writeText(tmp.readText()); tmp.delete()
            }
        }.onFailure { Log.e("Nexo", "Cannot save state", it) }
    }
}

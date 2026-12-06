package app.nexo.vpn.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.net.VpnService
import android.app.AlertDialog
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import app.nexo.vpn.vpn.NexoVpnService

class MainActivity : ComponentActivity() {

    private val vm: MainViewModel by viewModels()

    private val vpnPermission =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            if (it.resultCode == RESULT_OK) NexoVpnService.start(this)
        }

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        setContent {
            NexoTheme {
                AppRoot(vm = vm, onToggleVpn = ::toggleVpn)
            }
        }
        if (savedInstanceState == null) window.decorView.post { handleIntent(intent) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun toggleVpn() {
        if (NexoVpnService.running) {
            NexoVpnService.stop(this)
            return
        }
        val prepare = VpnService.prepare(this)
        if (prepare != null) vpnPermission.launch(prepare) else NexoVpnService.start(this)
    }

    private fun confirmImport(raw: String) {
        val text = raw.trim()
        if (text.isEmpty()) return
        val preview = text.replace(Regex("\\s+"), " ").take(180)
        AlertDialog.Builder(this)
            .setTitle("Импортировать данные?")
            .setMessage("Nexo получит данные из внешней ссылки. Если это подписка, приложение подключится к указанному серверу только после вашего подтверждения.\n\n$preview")
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Импортировать") { _, _ -> vm.importText(text) }
            .show()
    }

    private fun handleIntent(intent: Intent?) {
        when (intent?.action) {
            Intent.ACTION_VIEW -> {
                val data = intent.data ?: return
                if (data.scheme == "nexo") {
                    // nexo://add/<ссылка>  или  nexo://<ссылка>
                    val payload = intent.dataString.orEmpty().substringAfter("://").removePrefix("add/")
                    val decoded = if (payload.contains("://")) payload else Uri.decode(payload)
                    confirmImport(decoded)
                }
            }
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)?.let(::confirmImport)
        }
    }
}

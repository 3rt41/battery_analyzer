package app.pila

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.pila.service.MonitorService
import app.pila.ui.Actions
import app.pila.ui.PilaTheme
import app.pila.ui.PilaViewModel
import app.pila.ui.SettingsScreen
import app.pila.ui.Shell
import app.pila.ui.Tab
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val vm: PilaViewModel by viewModels()
    private val notifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        MonitorService.start(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val pila = application as PilaApp
        if (Build.VERSION.SDK_INT >= 33 && !pila.prefs.askedNotifications) {
            pila.prefs.askedNotifications = true
            notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { vm.live() }
                launch { vm.analysis() }
            }
        }
        // Numeri e testo non hanno bisogno di 120 immagini al secondo.
        window.attributes = window.attributes.apply { preferredRefreshRate = 60f }
        setContent {
            PilaTheme {
                val s by vm.state.collectAsStateWithLifecycle()
                var tab by rememberSaveable { mutableStateOf(Tab.NOW) }
                var settings by rememberSaveable { mutableStateOf(false) }
                val actions = remember { Actions(::grantUsage, ::allowBackground, ::openApp, vm::select, vm::normal, vm::explain) }
                Shell(s, tab, settings, { tab = it }, { settings = it }, actions) {
                    SettingsScreen(s, pila.prefs, actions, vm::refresh, vm::report) {
                        lifecycleScope.launch(Dispatchers.IO) { pila.store.clear(); vm.refresh() }
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        (application as PilaApp).opened()
        MonitorService.start(this)
    }

    override fun onStop() {
        (application as PilaApp).closed()
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        vm.resumed() // si torna qui dalle impostazioni di sistema: i permessi possono essere cambiati
    }

    private fun open(vararg intents: Intent) {
        for (i in intents) if (runCatching { startActivity(i) }.isSuccess) return
    }

    private fun self() = "package:$packageName".toUri()

    private fun grantUsage() = open(
        Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, self()),
        Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS),
    )

    @SuppressLint("BatteryLife")
    private fun allowBackground() = open(
        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, self()),
        Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
    )

    private fun openApp(pkg: String) = open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:$pkg".toUri()))
}

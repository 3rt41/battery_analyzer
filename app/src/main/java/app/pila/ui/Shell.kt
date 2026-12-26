package app.pila.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.BatteryStd
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.DonutLarge
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp

enum class Tab(val label: String, val icon: ImageVector) {
    NOW("Ora", Icons.Rounded.BatteryStd),
    DRAIN("Consumi", Icons.Rounded.DonutLarge),
    CHARGE("Ricarica", Icons.Rounded.Bolt),
    HEALTH("Salute", Icons.Rounded.Favorite),
}

@Composable
fun Shell(
    s: UiState,
    tab: Tab,
    settings: Boolean,
    onTab: (Tab) -> Unit,
    onSettings: (Boolean) -> Unit,
    a: Actions,
    settingsContent: @Composable () -> Unit,
) {
    val c = Pila.colors
    BackHandler(settings || tab != Tab.NOW) { if (settings) onSettings(false) else onTab(Tab.NOW) }
    Scaffold(
        containerColor = c.bg,
        bottomBar = {
            if (!settings) NavigationBar(containerColor = c.surface) {
                Tab.entries.forEach { t ->
                    NavigationBarItem(
                        t == tab, { onTab(t) }, { Icon(t.icon, null) }, label = { Text(t.label, style = Pila.tiny) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = c.ink, selectedTextColor = c.ink, indicatorColor = c.raised,
                            unselectedIconColor = c.muted, unselectedTextColor = c.muted,
                        ),
                    )
                }
            }
        },
    ) { inner ->
        key(tab, settings) {
            Column(
                Modifier.fillMaxSize().padding(inner).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Column(Modifier.widthIn(max = 560.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp, start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (settings) IconButton({ onSettings(false) }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Indietro", tint = c.ink) }
                        Text(
                            if (settings) "Impostazioni" else if (tab == Tab.NOW) "Pila" else tab.label,
                            Modifier.weight(1f), style = Pila.screen, color = c.ink,
                        )
                        if (!settings) IconButton({ onSettings(true) }) { Icon(Icons.Rounded.Settings, "Impostazioni", tint = c.muted) }
                    }
                    if (settings) settingsContent() else when (tab) {
                        Tab.NOW -> NowScreen(s, a)
                        Tab.DRAIN -> DrainScreen(s, a)
                        Tab.CHARGE -> ChargeScreen(s, a)
                        Tab.HEALTH -> HealthScreen(s)
                    }
                    Gap(12.dp)
                }
            }
        }
    }
}

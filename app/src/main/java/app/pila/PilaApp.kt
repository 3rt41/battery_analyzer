package app.pila

import android.app.Application
import app.pila.core.Analyzer
import app.pila.core.Health
import app.pila.data.BatteryReader
import app.pila.data.Prefs
import app.pila.data.Store
import app.pila.data.UsageReader

class PilaApp : Application() {
    val prefs by lazy { Prefs(this) }
    val store by lazy { Store(this) }
    val battery by lazy { BatteryReader(this, prefs) }
    val usage by lazy { UsageReader(this) }

    fun health(): Health {
        val f = battery.facts()
        return Analyzer.health(store.samples(), store.capacities().map { it.second }, f.designMah, f.officialHealth)
    }
}

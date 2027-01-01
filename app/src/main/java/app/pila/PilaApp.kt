package app.pila

import android.app.Application
import android.os.Build
import android.os.Process
import android.os.SystemClock
import app.pila.core.Analyzer
import app.pila.core.Cells
import app.pila.core.ChargeForecast
import app.pila.core.Health
import app.pila.core.OwnCost
import app.pila.core.Sample
import app.pila.data.BatteryReader
import app.pila.data.Prefs
import app.pila.data.Store
import app.pila.data.UsageReader
import kotlin.math.max

class PilaApp : Application() {
    val prefs by lazy { Prefs(this) }
    val store by lazy { Store(this, prefs, battery::scale) }
    val battery by lazy { BatteryReader(this, prefs) }
    val usage by lazy { UsageReader(this) }

    override fun onCreate() {
        super.onCreate()
        if (prefs.foreign(Build.MODEL)) store.clear()
    }

    // Processore usato con l'app aperta: il resto è il costo del monitoraggio.
    private var uiCpu = 0L
    private var uiMs = 0L
    private var openCpu = -1L
    private var openAt = 0L

    @Synchronized
    fun opened() { openCpu = Process.getElapsedCpuTime(); openAt = SystemClock.elapsedRealtime() }

    @Synchronized
    fun closed() {
        if (openCpu < 0) return
        uiCpu += Process.getElapsedCpuTime() - openCpu; uiMs += SystemClock.elapsedRealtime() - openAt
        openCpu = -1
    }

    /** Costo in background da quando il processo è partito, fino all'ultima apertura. */
    @Synchronized
    fun ownCost(): OwnCost {
        val open = openCpu >= 0
        val cpu = if (open) openCpu else Process.getElapsedCpuTime()
        val at = if (open) openAt else SystemClock.elapsedRealtime()
        return OwnCost(max(0, cpu - uiCpu), max(0, at - Process.getStartElapsedRealtime() - uiMs))
    }

    /** Costo con l'app aperta, da quando il processo è partito. */
    @Synchronized
    fun openCost(): OwnCost {
        val open = openCpu >= 0
        return OwnCost(uiCpu + if (open) Process.getElapsedCpuTime() - openCpu else 0, uiMs + if (open) SystemClock.elapsedRealtime() - openAt else 0)
    }

    /** Ricontrolla con le ricariche lunghe già misurate quante celle leggono corrente e contatore. */
    fun settle() {
        val design = battery.designMah() ?: return
        val k = Cells.decide(store.rawMeasures(), design, battery.scale()) ?: return
        if (k == battery.scale()) return
        prefs.currentFactor = k.current
        prefs.counterFactor = k.counter
    }

    /** Android dimentica le app usate dopo un paio di giorni: il conto di ieri si salva appena il giorno è finito. */
    fun keepYesterday(now: Long = System.currentTimeMillis()) {
        val day = Analyzer.midnight(now, 1)
        val saved = prefs.appDays
        if (day in saved || !usage.granted()) return
        val end = Analyzer.midnight(now)
        // Si parte da prima, per sapere chi era aperto a mezzanotte.
        val t = usage.timeline(Analyzer.midnight(now, 2), end)
        val s = store.samples(Analyzer.midnight(now, 2))
        val lit = Analyzer.without(Analyzer.screen(Analyzer.screenSpans(s), t.screen, t.screenFrom, t.unsure), Analyzer.dark(s))
        val apps = Analyzer.screenByDay(lit, end - 1, 1, apps = t.foreground).single().apps
        if (apps.isNotEmpty()) prefs.appDays = saved.filterKeys { it > now - 9 * 86_400_000L } + (day to apps)
    }

    private var typical: Pair<Long, Map<Int, Double>>? = null

    /** La ricarica in corso, fino a questa lettura. */
    private fun run(now: Sample): List<Sample> {
        val s = store.samples(now.ts - 12 * 3_600_000L).filter { it.ts < now.ts } + now
        var a = s.lastIndex
        while (a > 0 && !s[a - 1].onBattery && s[a - 1].elapsed < s[a].elapsed) a--
        return s.subList(a, s.size)
    }

    /** Collegato, ma la carica non sale. */
    fun stalled(now: Sample) = !now.onBattery && ChargeForecast.stalled(run(now), full())

    /** Quanto manca al 100%, dalle ricariche fatte su questo telefono; finché non bastano, la stima di Android o quella dalla velocità di adesso. */
    @Synchronized
    fun msToFull(now: Sample): Long? {
        val run = run(now)
        // Le ricariche passate non cambiano durante questa: si leggono una volta sola.
        val past = typical?.takeIf { it.first == run.first().ts }?.second
            ?: ChargeForecast.typical(store.samples(now.ts - 30 * 86_400_000L).filter { it.ts < run.first().ts }).also { typical = run.first().ts to it }
        return ChargeForecast.toFull(past, run) ?: battery.msToFull() ?: ChargeForecast.rough(run, full())
    }

    fun health(): Health {
        val f = battery.facts()
        return Analyzer.health(store.measures(), f.designMah, f.officialHealth)
    }

    /** I mAh di una carica piena: misurati, o quelli di fabbrica finché non si sa. */
    fun full(): Double? = health().run { fullMah ?: designMah }
}

package app.pila.ui

import android.app.Application
import android.os.PowerManager
import androidx.lifecycle.AndroidViewModel
import app.pila.PilaApp
import app.pila.core.Analyzer
import app.pila.core.AppDrain
import app.pila.core.BackgroundUse
import app.pila.core.ChargeSession
import app.pila.core.DayScreen
import app.pila.core.ChargeLog
import app.pila.core.DrainStats
import app.pila.core.Habits
import app.pila.core.Health
import app.pila.core.HourScreen
import app.pila.core.LevelCheck
import app.pila.core.Sample
import app.pila.core.Verdict
import app.pila.data.BatteryFacts
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import android.util.Log

enum class Period(val label: String) { SINCE_CHARGE("Ultima scarica"), DAY("24 ore"), WEEK("7 giorni") }

data class Access(val usage: Boolean, val unrestricted: Boolean, val precise: Boolean)

data class DrainReport(
    val stats: DrainStats,
    val verdict: Verdict,
    val apps: List<AppDrain>,
    val background: List<BackgroundUse>,
)

data class UiState(
    val now: Long,
    val live: Sample? = null,
    val msToFull: Long? = null,
    val offeredW: Double? = null,
    val access: Access = Access(false, false, false),
    val period: Period = Period.SINCE_CHARGE,
    val current: DrainReport? = null,
    val selected: DrainReport? = null,
    /** %/h di riferimento per l'autonomia: scarica in corso, o ultimi 7 giorni se è appena iniziata. */
    val mixedRate: Double? = null,
    val onRate: Double? = null,
    val offRate: Double? = null,
    val timeline: List<Sample> = emptyList(),
    /** Schermo acceso ora per ora, nelle stesse 24 ore di [timeline]. */
    val hours: List<HourScreen> = emptyList(),
    val sessions: List<ChargeSession> = emptyList(),
    /** Riguarda l'ultima ricarica, in corso o conclusa. */
    val check: LevelCheck? = null,
    val days: List<DayScreen> = emptyList(),
    val health: Health? = null,
    val capacityTrend: List<Pair<Long, Double>> = emptyList(),
    val facts: BatteryFacts? = null,
    val habits: Habits? = null,
    /** Le ricariche vere, dalla più recente. */
    val charges: List<ChargeLog> = emptyList(),
) {
    val charging get() = live != null && !live.onBattery

    /** Watt in ingresso: quelli del telefono se reggono al controllo, altrimenti quelli dedotti dal livello. */
    val chargeW get() = if (check?.sensorOk == false) check.recentW else maxOf(0.0, live?.watts ?: 0.0)
}

class PilaViewModel(app: Application) : AndroidViewModel(app) {
    private val pila = app as PilaApp
    private val _state = MutableStateFlow(UiState(System.currentTimeMillis()))
    val state: StateFlow<UiState> = _state
    private val period = MutableStateFlow(Period.SINCE_CHARGE)
    private val refresh = MutableStateFlow(0)

    fun select(p: Period) { period.value = p }
    fun refresh() { refresh.value++ }

    suspend fun diagnostics(): String = withContext(Dispatchers.IO) {
        val all = pila.store.samples()
        val check = pila.battery.designMah()?.let { LevelCheck.of(LevelCheck.lastCharge(all), it) }
        pila.battery.diagnostics(pila.store.rawMeasures(), Analyzer.sessions(all).lastOrNull(), check)
    }

    /** Da tenere attiva solo con l'app visibile. */
    suspend fun live() = withContext(Dispatchers.IO) {
        while (true) {
            val s = pila.battery.read()?.let { pila.battery.scale().apply(it) }
            val plugged = s != null && !s.onBattery
            val full = if (plugged) pila.battery.msToFull() else null
            val offered = if (plugged) pila.battery.offeredWatts() else null
            _state.update { it.copy(now = System.currentTimeMillis(), live = s, msToFull = full, offeredW = offered) }
            delay(1500)
        }
    }

    suspend fun analysis() = withContext(Dispatchers.Default) {
        combine(pila.store.version, period, refresh) { _, p, _ -> p }.conflate().collect { p ->
            try {
                analyze(p)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("Pila", "analisi", e)
            }
        }
    }

    private fun analyze(p: Period) {
        val now = System.currentTimeMillis()
        val all = pila.store.samples()
        val usage = pila.usage.granted()
        val facts = pila.battery.facts()
        val measures = pila.store.measures()
        val health = Analyzer.health(measures, facts.designMah, facts.officialHealth)
        val full = health.fullMah ?: facts.designMah
        val last = Analyzer.lastDischarge(all) ?: (now..now)
        val precise = if (usage) pila.usage.precise() else null

        fun report(from: Long, to: Long): DrainReport {
            val s = Analyzer.slice(all, from, to)
            val stats = Analyzer.drain(s, full)
            val base = Analyzer.drain(Analyzer.slice(all, from - 14 * DAY, from), full)
            val t = if (usage) pila.usage.timeline(from, to) else null
            val apps = if (t != null) Analyzer.apps(s, t.foreground, full, pila.usage::label) else emptyList()
            // I conti di Android partono dall'ultima carica completa: valgono solo per la scarica in corso.
            val official = precise?.takeIf { from == last.first }
            val bg = official?.map { it.copy(pct = if (full != null) it.mah!! / full * 100 else null) }
                ?: if (t != null) Analyzer.background(s, pila.usage.background(from, to, t.service), t.service, full) else emptyList()
            return DrainReport(stats, Analyzer.verdict(stats, base, apps, bg, Analyzer.history(all, to, full)), apps, bg)
        }

        val current = report(last.first, last.last)
        val selected = when (p) {
            Period.SINCE_CHARGE -> current
            Period.DAY -> report(now - DAY, now)
            Period.WEEK -> report(now - 7 * DAY, now)
        }
        val week = Analyzer.drain(Analyzer.slice(all, now - 7 * DAY), full)
        // Lo storico di sistema copre anche i giorni prima dell'installazione, il nostro i vuoti del sistema.
        val own = Analyzer.screenByDay(Analyzer.screenSpans(all), now, 7)
        val sys = if (usage) Analyzer.screenByDay(pila.usage.timeline(now - 7 * DAY, now).screen, now, 7) else own
        val days = own.zip(sys) { a, b -> if (a.ms >= b.ms) a else b }
        val today = (if (usage) pila.usage.timeline(now - DAY, now).screen else emptyList())
            .ifEmpty { Analyzer.screenSpans(Analyzer.slice(all, now - DAY)) }
        val sessions = Analyzer.sessions(all).asReversed().take(20)
        // Il controllo dei watt vale sull'ultima ricarica che ha davvero caricato, o su quella in corso.
        val plugged = all.lastOrNull()?.onBattery == false
        val checked = if (plugged) LevelCheck.lastCharge(all)
        else sessions.firstOrNull { it.gained >= 5 }?.let { Analyzer.slice(all, it.start, it.end) }.orEmpty()
        val access = Access(
            usage, pila.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(pila.packageName),
            pila.usage.preciseGranted(),
        )
        _state.update {
            it.copy(
                now = now, access = access, period = p, current = current, selected = selected,
                mixedRate = current.stats.mixedRate ?: week.mixedRate,
                onRate = current.stats.onRate ?: week.onRate,
                offRate = current.stats.offRate ?: week.offRate,
                timeline = Analyzer.slice(all, now - DAY), hours = Analyzer.screenByHour(today, now - DAY, now),
                check = full?.let { LevelCheck.of(checked, it) },
                sessions = sessions, charges = Analyzer.charges(all, full).take(12),
                days = days, health = health, capacityTrend = measures.mapNotNull { m -> m.full(facts.designMah)?.let { mah -> m.start to mah } }, facts = facts,
                habits = Analyzer.habits(all),
            )
        }
    }

    private companion object { const val DAY = 86_400_000L }
}

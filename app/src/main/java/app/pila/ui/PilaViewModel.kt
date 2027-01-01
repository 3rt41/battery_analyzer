package app.pila.ui

import android.app.Application
import android.os.PowerManager
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import app.pila.PilaApp
import app.pila.data.Accounts
import app.pila.core.Analyzer
import app.pila.core.AppDrain
import app.pila.core.AppEnergy
import app.pila.core.Busy
import app.pila.core.ChargeSession
import app.pila.core.DayScreen
import app.pila.core.ChargeLog
import app.pila.core.DrainStats
import app.pila.core.Hidden
import app.pila.core.Health
import app.pila.core.Fmt
import app.pila.core.LevelCheck
import app.pila.core.LiveLevel
import app.pila.core.Rest
import app.pila.core.Situation
import app.pila.core.Story
import app.pila.core.Stretch
import app.pila.core.UseChunk
import app.pila.data.Explainer
import app.pila.core.Sample
import app.pila.core.Verdict
import app.pila.data.BatteryFacts
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import android.util.Log
import kotlin.math.roundToInt

enum class Period(val label: String) { SINCE_CHARGE("Ultima scarica"), DAY("24 ore"), WEEK("7 giorni") }

data class Access(val usage: Boolean, val unrestricted: Boolean, val precise: Boolean)

data class DrainReport(
    val stats: DrainStats,
    val verdict: Verdict,
    val apps: List<AppDrain>,
    /** I conti di Android, che partono dall'ultima carica completa: solo per la scarica in corso, e con la modalità precisa. */
    val energy: List<AppEnergy>? = null,
    /** Come [stats] ma senza il tempo delle app che per l'utente è normale che consumino: è ciò che si giudica. */
    val judged: DrainStats = stats,
    /** Nomi delle app lasciate fuori dal giudizio, a schermo acceso e spento. */
    val spared: Pair<List<String>, List<String>> = emptyList<String>() to emptyList(),
    /** I conti di Android stanno arrivando: servono secondi, intanto il resto si vede. */
    val waiting: Boolean = false,
    /** Quanto è sceso in tutto il telefono nel periodo di [energy], null se non si sa. */
    val energyPct: Double? = null,
)

/** La curva del livello con i suoi periodi, da [from] ad adesso. */
data class Curve(val from: Long, val level: Int, val samples: List<Sample>, val stretches: List<Stretch>, val rests: List<Rest>, val fullMah: Double? = null)

/** Un'app che l'utente ha segnato come normale. */
data class NormalApp(val pkg: String, val label: String)

data class UiState(
    val now: Long,
    val live: Sample? = null,
    val msToFull: Long? = null,
    val access: Access = Access(false, false, false),
    val period: Period = Period.SINCE_CHARGE,
    val current: DrainReport? = null,
    val selected: DrainReport? = null,
    /** %/h di riferimento per l'autonomia: scarica in corso, o ultimi 7 giorni se è appena iniziata. */
    val mixedRate: Double? = null,
    val onRate: Double? = null,
    val offRate: Double? = null,
    val timeline: List<Sample> = emptyList(),
    /** I periodi d'uso, di pausa e di ricarica nelle stesse 24 ore di [timeline], e quelli di doze. */
    val stretches: List<Stretch> = emptyList(),
    val rests: List<Rest> = emptyList(),
    val sessions: List<ChargeSession> = emptyList(),
    /** Riguarda l'ultima ricarica, in corso o conclusa. */
    val check: LevelCheck? = null,
    val days: List<DayScreen> = emptyList(),
    val health: Health? = null,
    val facts: BatteryFacts? = null,
    /** Giorni coperti dallo storico. */
    val span: Int = 1,
    /** A quando risalgono i conti: [now] avanza a ogni lettura, i grafici no. */
    val asOf: Long = now,
    /** Le ricariche vere, dalla più recente. */
    val charges: List<ChargeLog> = emptyList(),
    val normal: List<NormalApp> = emptyList(),
    /** Percentuale con i decimali, solo mentre sale. */
    val rising: LiveLevel? = null,
    /** Dal distacco dell'ultima ricarica arrivata almeno al 95%. */
    val sinceFull: Curve? = null,
    /** Consumo medio per rete e segnale, su tutto lo storico. */
    val situations: List<Situation> = emptyList(),
    /** Da quando è stato staccato il cavo. */
    val unplugged: DrainStats? = null,
    /** Punti scesi dal distacco per un ricalcolo del telefono: fuori dai consumi. */
    val slipped: Double = 0.0,
    /** Le ultime 12 ore. */
    val half: Curve? = null,
    /** Il nome delle app in [days]. */
    val names: Map<String, String> = emptyMap(),
    /** Chi consuma a schermo spento, null senza accesso ai dati di utilizzo. */
    val hidden: Hidden? = null,
    /** In carica, ma il livello non sale: entra appena quello che il telefono consuma. */
    val stalled: Boolean = false,
    /** Android Auto attivo, letto solo quando la carica è ferma. */
    val car: Boolean = false,
    /** L'uso delle app da sempre, oggi compreso, e i nomi. */
    val uses: List<UseChunk> = emptyList(),
    val useNames: Map<String, String> = emptyMap(),
    val home: String? = null,
    val fullMah: Double? = null,
) {
    val charging get() = live != null && !live.onBattery

    /** Watt in ingresso: quelli del telefono se reggono al controllo, altrimenti quelli dedotti dal livello. */
    val chargeW: Double get() {
        // Se nell'ultima ricarica conclusa la corrente dichiarata non tornava, non le si crede nemmeno all'inizio di questa.
        val doubted = check != null && !check.ready && check.points >= 3 && charges.firstOrNull { now - it.session.end > 5 * 60_000 }?.estimated == true
        return if (check?.sensorOk == false || doubted) check!!.recentW else maxOf(0.0, live?.watts ?: 0.0)
    }
}

class PilaViewModel(app: Application) : AndroidViewModel(app) {
    private val pila = app as PilaApp
    private val _state = MutableStateFlow(UiState(System.currentTimeMillis()))
    val state: StateFlow<UiState> = _state
    private val period = MutableStateFlow(Period.SINCE_CHARGE)
    private val refresh = MutableStateFlow(0)

    fun select(p: Period) { period.value = p }
    fun refresh() { refresh.value++ }

    /** Segna o toglie un'app tra quelle che è normale che consumino. */
    fun normal(pkg: String, yes: Boolean) {
        pila.prefs.normal = pila.prefs.normal.let { if (yes) it + pkg else it - pkg }
        refresh()
    }

    private val explainer = Explainer(pila.store, pila.usage)

    /** Cosa è successo in un tratto della curva. */
    suspend fun explain(x: Stretch): Story? = withContext(Dispatchers.IO) {
        runCatching { explainer.explain(x, pila.full()) }.onFailure { Log.e("Pila", "tratto", it) }.getOrNull()?.also { touched = it.log }
    }

    /** Il registro dell'ultimo tratto toccato sulla curva: se lo si è guardato, probabilmente c'era qualcosa di strano. */
    @Volatile private var touched: String? = null

    /** Tutto quello che serve per capire da lontano, in un testo solo. I dati tecnici per primi: il resto costa e falserebbe i loro conti. */
    suspend fun report(): String {
        val first = runCatching { diagnostics() }.getOrElse { Log.e("Pila", "dati tecnici", it); "Errore nei dati tecnici: $it\n" }
        return first + "\n" + discharges() + touched?.let { "\n\n== Ultimo tratto toccato ==\n$it" }.orEmpty()
    }

    private suspend fun discharges(): String = withContext(Dispatchers.IO) {
        runCatching { explainer.discharges(pila.full()) }.getOrElse { Log.e("Pila", "scariche", it); "Errore: $it" }
    }

    private suspend fun diagnostics(): String = withContext(Dispatchers.IO) {
        val all = pila.store.samples()
        val check = pila.battery.designMah()?.let { LevelCheck.of(LevelCheck.lastCharge(all), it) }
        val cost = pila.ownCost()
        // Prima del controllo qui sotto, che rilegge tutto e costerebbe di suo.
        val open = pila.openCost()
        val same = if (pila.usage.granted()) pila.usage.faithful(System.currentTimeMillis() - 7 * DAY) else null
        pila.battery.diagnostics(pila.store.rawMeasures(), Analyzer.sessions(all).lastOrNull(), check) +
            screens(all, System.currentTimeMillis(), pila.usage.granted()).second +
            "Uso delle app: " + pila.store.uses().let { l -> "${l.size} periodi da ${l.firstOrNull()?.let { Fmt.date(it.start) } ?: "-"}; " + l.takeLast(40).joinToString { "${Fmt.date(it.start)} ${Fmt.dec(it.ms / 8.64e7)}g ${Fmt.hours(it.apps.values.sum())}" } } + "\n" +
            "Risparmio energetico: ${if (pila.battery.saver()) "acceso" else "spento"}, letture col risparmio ${all.count { it.saver }}\n" +
            "Pila in background: ${cost.cpuMs} ms di processore in ${cost.ms / 60_000} min, ${all.count { it.ts > System.currentTimeMillis() - (SystemClock.elapsedRealtime() - android.os.Process.getStartElapsedRealtime()) }} letture dall'avvio, ${all.size} in tutto, ${pila.store.doze().size} passaggi di doze\n" +
            "Pila aperta: ${open.cpuMs} ms di processore in ${open.ms / 1000} s, $analyses calcoli in $analysisMs ms, conti di Android in $officialMs ms. Registro di Android: ${when (same) { null -> "non leggibile"; true -> "identico alla rilettura"; else -> "DIVERSO dalla rilettura" }}\n"
    }

    /** Da tenere attiva solo con l'app visibile. */
    suspend fun live() = withContext(Dispatchers.IO) {
        while (true) {
            val s = pila.battery.read()?.let { pila.battery.scale().apply(it) }
            val plugged = s != null && !s.onBattery
            val stalled = plugged && pila.stalled(s!!)
            val full = if (plugged && !stalled) s?.let(pila::msToFull) else null
            val rising = s?.takeIf { plugged }?.let {
                val v = _state.value
                val past = pila.store.samples(s.ts - 12 * 3_600_000L).filter { it.ts < s.ts }
                LiveLevel.of(past + s, v.health?.fullMah ?: v.facts?.designMah)
            }
            _state.update { it.copy(now = System.currentTimeMillis(), live = s, msToFull = full, stalled = stalled, car = stalled && pila.battery.inCar(), rising = rising) }
            // A batteria si rilegge di rado: ogni lettura ridisegna la schermata. Se cambia qualcosa lo dice il monitoraggio.
            if (plugged) delay(3000) else pila.store.version.value.let { v -> withTimeoutOrNull(30_000) { pila.store.version.first { it != v } } }
        }
    }

    private var analyzed: Triple<Period, Int, Boolean?>? = null
    private var analyzedAt = 0L
    private var analyses = 0
    private var analysisMs = 0L

    /** Tornando nell'app si rifanno i conti solo se intanto è cambiato un permesso. */
    fun resumed() {
        if (analyzed != null && _state.value.access != access()) refresh()
    }

    private fun access() = Access(
        pila.usage.granted(), pila.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(pila.packageName),
        pila.usage.preciseGranted(),
    )

    suspend fun analysis() = withContext(Dispatchers.Default) {
        combine(pila.store.version, period, refresh) { _, p, r -> Triple(p, r, pila.store.last()?.onBattery) }.collectLatest { key ->
            val p = key.first
            // Le nuove letture possono aspettare il minuto; una scelta dell'utente o il cavo no.
            if (key == analyzed) delay(analyzedAt + 60_000 - SystemClock.elapsedRealtime())
            analyzed = key
            analyzedAt = SystemClock.elapsedRealtime()
            try {
                // Una lettura arrivata a metà non butta via il lavoro fatto.
                withContext(NonCancellable) { analyze(p) }
                analyses++
                analysisMs += SystemClock.elapsedRealtime() - analyzedAt
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("Pila", "analisi", e)
            }
        }
    }

    /** Letture di sistema pesanti e che cambiano poco: si rifanno al massimo ogni 10 minuti. */
    private class Slow<T>(private val read: () -> T) {
        private var at = 0L
        private var value: T? = null
        fun get(): T? {
            val now = SystemClock.elapsedRealtime()
            if (at == 0L || now - at > 10 * 60_000) { value = read(); at = now }
            return value
        }
        fun reset() { at = 0 }
    }
    private val official = Slow { SystemClock.elapsedRealtime().let { t -> pila.usage.precise().also { officialMs = SystemClock.elapsedRealtime() - t } } }
    @Volatile private var officialMs = 0L
    private val week = Slow { System.currentTimeMillis().let { pila.usage.timeline(it - 7 * DAY, it) } }

    /** Le app attive in background negli ultimi 7 giorni, confrontate con quando non lo erano. Quelle disinstallate non servono più. */
    private val suspects = Slow {
        week.get()?.let { w ->
            Analyzer.suspects(pila.store.samples(System.currentTimeMillis() - 7 * DAY), w.service.filterKeys(pila.usage::installed), pila.full(), label = pila.usage::label)
        }.orEmpty()
    }

    /** Le ore di schermo degli ultimi 7 giorni, e quelle di oggi secondo Android e secondo noi. */
    private fun screens(all: List<Sample>, now: Long, usage: Boolean): Pair<List<DayScreen>, String> {
        // I giorni passati non cambiano più e bastano quelli già letti; ieri e oggi si rileggono ogni volta.
        val recent = Analyzer.midnight(now, 1)
        val fresh = if (usage) pila.usage.timeline(recent, now) else null
        val past = if (usage) week.get() else null
        val own = Analyzer.screenSpans(all).toMutableList()
        // Chi sta guardando ha lo schermo acceso anche dopo l'ultima lettura.
        all.lastOrNull()?.let { if (it.screenOn && now - it.ts in 1..3 * 60_000) own += it.ts..now }
        val older = Analyzer.screen(own, past?.screen.orEmpty(), past?.screenFrom, past?.unsure.orEmpty())
        val counted = Analyzer.screen(older, fresh?.screen.orEmpty(), fresh?.screenFrom, fresh?.unsure.orEmpty())
        val apps = past?.foreground.orEmpty().filter { it.start < recent }.map { it.copy(end = minOf(it.end, recent)) } + fresh?.foreground.orEmpty()
        // Per Android è acceso anche lo schermo dell'auto: quello del telefono lo guardiamo noi.
        val dark = Analyzer.without(counted, Analyzer.without(counted, Analyzer.dark(all)))
        val lit = Analyzer.without(counted, dark)
        // Android dimentica le app aperte dopo un paio di giorni: quello che se ne è ricavato si conserva.
        val known = listOfNotNull(past?.screenFrom, fresh?.screenFrom).minOrNull() ?: Long.MAX_VALUE
        val saved = pila.prefs.idle.filter { it.last > now - 8 * DAY }
        val unused = saved.filter { it.first < known } + Analyzer.idle(lit, apps, known).filter { x -> saved.none { it.first < known && it.last > x.first } }
        if (unused != pila.prefs.idle) pila.prefs.idle = unused
        val idle = (Analyzer.without(unused, dark) + dark).sortedBy { it.first }
        val full = pila.full()
        if (usage) pila.keepYesterday(now)
        val saved7 = pila.prefs.appDays
        val counting = Analyzer.screenByDay(Analyzer.without(lit, idle), now, 7, apps = apps).map { d ->
            val off = idle.filter { it.first < d.dayStart + DAY && it.last > d.dayStart }.map { maxOf(it.first, d.dayStart)..minOf(it.last, d.dayStart + DAY) }
            if (off.isEmpty()) d else d.copy(idle = off, idlePct = off.sumOf { x -> Analyzer.drain(Analyzer.slice(all, x.first, x.last), full).run { onPct + offPct } })
        }.map { it.copy(longest = Analyzer.longest(it, apps, all, full)) }
        // Il totale è la somma delle app: oggi in diretta, i giorni conclusi come sono stati salvati.
        val days = counting.mapIndexed { i, d -> if (i == counting.lastIndex) d.byApp() else d.byApp(saved7[d.dayStart].orEmpty()) }
        fun today(l: List<LongRange>) = Analyzer.screenByDay(l, now, 1).single().let { "${it.ms / 60_000} min in ${it.spans.size} tratti" }
        val t = days.last()
        val note = buildString {
            appendLine("Schermo oggi: somma app ${t.ms / 60_000} min, senza app ${counting.last().noApp / 60_000}; Pila ${today(own)}; Android ${today(fresh?.screen.orEmpty())}, noto da ${fresh?.screenFrom?.let(Fmt::dayTime)}, settimana da ${past?.screenFrom?.let(Fmt::dayTime)}, incerti ${fresh?.unsure?.size}")
            Analyzer.unplugged(all, full)?.let { appendLine("Dal distacco, ${Fmt.dayTime(it.from)}: acceso ${it.onMs / 60_000} min, spento ${it.offMs / 60_000}") }
            appendLine("Entrati ogni 10%: " + Analyzer.intake(all).joinToString { "${it.from}-${it.to} ${it.mah.toInt()} mAh ${Fmt.watts(it.watts)} W x${it.times}" })
            appendLine("Accesi senza app: " + t.idle.joinToString { "${Fmt.time(it.first)}-${Fmt.time(it.last)}" } + ", batteria ${t.idlePct?.let(Fmt::dec)}%")
            appendLine("Tratti: " + t.longest.joinToString { "${Fmt.time(it.at.first)}-${Fmt.time(it.at.last)} ${it.pkg} ${it.pct?.let(Fmt::dec)}%" })
            appendLine("Dove: " + t.apps.filter { it.second >= 60_000 }.joinToString { "${it.first} ${it.second / 60_000}" })
            appendLine("Tratti più lunghi: " + t.spans.sortedByDescending { it.last - it.first }.take(10).sortedBy { it.first }.joinToString { x ->
                val used = apps.sumOf { a -> maxOf(0L, minOf(a.end, x.last) - maxOf(a.start, x.first)) }
                "${Fmt.time(x.first)}-${Fmt.time(x.last)} (app ${used / 60_000})"
            })
        }
        return days to note
    }

    /**
     * I conti di Android hanno un loro inizio: anche i minuti sullo schermo si contano da lì, o il confronto è falso. Se di quel
     * periodo non si sa abbastanza, restano senza.
     */
    private fun energy(x: Accounts, all: List<Sample>, full: Double?, now: Long): Pair<List<AppEnergy>, Double?> {
        val since = (x.since ?: Analyzer.sinceFull(all)?.ts)?.takeIf { it > now - 7 * DAY }
        val t = since?.let { pila.usage.timeline(it, now) }?.takeIf { Analyzer.covered(all, since, it.screenFrom) }
        val s = if (t != null) Analyzer.slice(all, since) else emptyList()
        val seen = t?.let { Analyzer.apps(s, it.foreground, full, pila.usage::label).associateBy { a -> a.label } }
        val known = x.list.map { u ->
            u.copy(pct = if (full != null) u.mah / full * 100 else null, screenMs = seen?.let { it[u.label]?.ms ?: 0 }, screenPct = seen?.let { it[u.label]?.pct ?: 0.0 })
        }
        // Android può non elencare un'app leggera: se è stata sullo schermo, il display l'ha usato lo stesso.
        val listed = known.mapTo(HashSet()) { it.label }
        val others = if (full == null) emptyList() else seen.orEmpty().values.filter { it.label !in listed }.map { AppEnergy(it.pkg, it.label, 0.0, pct = 0.0, screenMs = it.ms, screenPct = it.pct) }
        return (known + others).sortedByDescending { it.total ?: it.mah } to if (t == null) null else Analyzer.drain(s, full).run { onPct + offPct }
    }

    private suspend fun analyze(p: Period) = coroutineScope {
        val now = System.currentTimeMillis()
        pila.settle()
        val all = pila.store.samples()
        val usage = pila.usage.granted()
        val facts = pila.battery.facts()
        val measures = pila.store.measures()
        val health = Analyzer.health(measures, facts.designMah, facts.officialHealth)
        val full = health.fullMah ?: facts.designMah
        val last = Analyzer.lastDischarge(all) ?: (now..now)
        if (!usage) { official.reset(); week.reset(); suspects.reset() }
        // Android ci mette secondi a prepararli: intanto si fa tutto il resto.
        val accounts = async(Dispatchers.IO) { if (usage) official.get() else null }
        // Il periodo più lungo per primo: gli altri si ritagliano da ciò che è già letto.
        val recent = if (usage) week.get() else null
        val normal = pila.prefs.normal
        val habits = recent?.takeIf { normal.isNotEmpty() }
        val always = habits?.let { w -> Analyzer.alwaysOn(Analyzer.slice(all, now - 7 * DAY), w.service.filterKeys { it in normal }) }.orEmpty()
        val habitual = habits?.busy(normal, always) ?: Busy()

        fun report(from: Long, to: Long): DrainReport {
            val s = Analyzer.slice(all, from, to)
            val stats = Analyzer.drain(s, full)
            val t = if (usage) pila.usage.timeline(from, to) else null
            val skip = if (normal.isEmpty()) Busy() else Analyzer.lenient(s, full, if (t != null) habitual + t.busy(normal, always) else habitual)
            val judged = if (normal.isEmpty()) stats else Analyzer.drain(s, full, skip)
            val base = Analyzer.drain(Analyzer.slice(all, from - 14 * DAY, from), full, skip)
            val apps = if (t != null) Analyzer.apps(s, t.foreground, full, pila.usage::label) else emptyList()
            val verdict = Analyzer.verdict(judged, base, Analyzer.history(all, to, full, skip))
            fun names(pkgs: Collection<String>, less: Boolean) = if (less) pkgs.filter { it in normal }.map(pila.usage::label).distinct().sorted() else emptyList()
            return DrainReport(
                stats, verdict, apps, null, judged,
                names(apps.map { it.pkg }, stats.onMs - judged.onMs > 60_000) to names(t?.service?.keys.orEmpty() - always, stats.offMs - judged.offMs > 60_000),
            )
        }

        val measured = report(last.first, last.last)
        val other = when (p) {
            Period.SINCE_CHARGE -> null
            Period.DAY -> report(now - DAY, now)
            Period.WEEK -> report(now - 7 * DAY, now)
        }
        val usual = Analyzer.drain(Analyzer.slice(all, now - 7 * DAY), full)
        val days = screens(all, now, usage).first
        val uses = if (usage) runCatching { pila.uses(now, days.last().apps) }.onFailure { Log.e("Pila", "uso", it) }.getOrDefault(emptyList()) else emptyList()
        val useNames = if (uses.isEmpty()) emptyMap() else pila.store.useNames().let { old -> uses.flatMapTo(HashSet()) { it.apps.keys }.associateWith { p -> pila.usage.label(p).takeIf { it != p } ?: old[p] ?: p } }
        val day = Analyzer.slice(all, now - DAY)
        val topped = Analyzer.sinceFull(all)
        val doze = Analyzer.doze(pila.store.doze(minOf(now - DAY, topped?.ts ?: now)), all, now)
        val rests = Analyzer.rests(doze, all, now - DAY, now, full)
        fun curve(from: Long, level: Int): Curve {
            val x = Analyzer.slice(all, from)
            val r = Analyzer.rests(doze, all, from, now, full)
            return Curve(from, level, x, Analyzer.stretches(x, r, full), r, full)
        }
        val sinceFull = topped?.let { curve(it.ts, it.level) }
        val sessions = Analyzer.sessions(all).asReversed().take(20)
        // Il controllo dei watt vale sull'ultima ricarica che ha davvero caricato, o su quella in corso.
        val plugged = all.lastOrNull()?.onBattery == false
        val checked = if (plugged) LevelCheck.lastCharge(all)
        else sessions.firstOrNull { it.gained >= 5 }?.let { Analyzer.slice(all, it.start, it.end) }.orEmpty()
        val unplugged = Analyzer.unplugged(all, full)
        val charges = Analyzer.charges(all, full).take(12)
        val situations = Analyzer.situations(all, full)
        // I conti di Android arrivano per ultimi: il resto si mostra subito, e si completa quando ci sono.
        fun show(accounts: Accounts?, waiting: Boolean) {
            val (energy, energyPct) = accounts?.let { energy(it, all, full, now) } ?: (null to null)
            val current = measured.copy(energy = energy, energyPct = energyPct, waiting = waiting)
            val access = access()
            val hidden = if (!usage) null else if (waiting) _state.value.hidden else {
                val x = Analyzer.slice(all, last.first, last.last)
                val d = current.judged.takeIf { it.offReady } ?: usual
                // I conti di Android bastano da soli, se si può dire quanto ogni app è stata aperta intanto.
                val proof = energy?.takeIf { l -> l.any { it.screenPct != null } }
                val found = if (proof == null) suspects.get().orEmpty() else emptyList()
                val active = recent?.service.orEmpty().filterKeys { k -> found.any { it.pkg == k } }
                    .mapValues { (_, l) -> current.stats.offMs - Analyzer.drain(x, null, Busy(off = l)).offMs }
                Analyzer.hidden(d, found, active, proof, normal)
            }
            _state.update {
                it.copy(
                    now = now, asOf = now, access = access, period = p, current = current, selected = other ?: current,
                    hidden = hidden,
                    mixedRate = current.stats.mixedRate ?: usual.mixedRate,
                    onRate = current.stats.takeIf { x -> x.onReady }?.onRate ?: usual.onRate,
                    offRate = current.stats.takeIf { x -> x.offReady }?.offRate ?: usual.offRate,
                    timeline = day, stretches = Analyzer.stretches(day, rests, full), rests = rests, fullMah = full,
                    check = full?.let { LevelCheck.of(checked, it) },
                    sessions = sessions, charges = charges,
                    uses = uses, useNames = useNames, home = pila.usage.home, days = days, names = days.flatMap { d -> d.apps.map { x -> x.first } }.distinct().associateWith(pila.usage::label), health = health, facts = facts,
                    span = all.firstOrNull()?.let { x -> ((now - x.ts) / DAY.toDouble()).roundToInt() }?.coerceAtLeast(1) ?: 1, sinceFull = sinceFull, situations = situations, half = curve(now - DAY / 2, 0), unplugged = unplugged, slipped = unplugged?.let { u -> Analyzer.slice(all, u.from).sumOf { it.slip } } ?: 0.0,
                    normal = normal.map { p -> NormalApp(p, pila.usage.label(p)) }.sortedBy { n -> n.label.lowercase() },
                )
            }
        }
        if (!accounts.isCompleted && _state.value.current?.energy == null && pila.usage.preciseGranted()) show(null, true)
        show(accounts.await(), false)
    }

    private companion object { const val DAY = 86_400_000L }
}

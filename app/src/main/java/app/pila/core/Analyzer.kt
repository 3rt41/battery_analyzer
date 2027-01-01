package app.pila.core

import java.util.Calendar
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Tutti i calcoli, senza dipendenze Android. I campioni sono sempre in ordine di tempo. */
object Analyzer {
    /**
     * Soglie in %/h: sotto la prima è contenuto, poi normale, alto, eccessivo. Vengono da ciò che riportano guide e
     * utenti: a riposo 0,5-1 di notte e fino a 2-3 di giorno, anomalo oltre 3-4; in uso 8-15, fino a 25 con giochi e video.
     */
    val ON_LIMITS = doubleArrayOf(8.0, 15.0, 25.0)
    val OFF_LIMITS = doubleArrayOf(1.0, 2.5, 4.0)
    private const val HOUR = DrainStats.HOUR
    private const val TICK = 30_000L
    private const val TOP_UP = 5
    private const val JOIN = 10 * 60_000L
    private val MARKS = listOf(20, 50, 80)
    private const val COMPARE = 30 * 60_000
    private const val SILENCE = 180_000L
    private const val FULL = 95
    private const val IDLE = 10 * 60_000L
    private const val STRETCH = 15 * 60_000L
    const val PAUSE = 10 * 60_000L
    private const val MAINTENANCE = 20 * 60_000L

    private inline fun intervals(s: List<Sample>, body: (Sample, Sample, Long) -> Unit) {
        for (i in 1 until s.size) {
            val a = s[i - 1]
            val b = s[i]
            val dt = b.elapsed - a.elapsed
            // Riavvio o monitoraggio interrotto: non sappiamo cosa sia successo nel mezzo.
            if (dt <= 0 || b.gap) continue
            body(a, b, dt)
        }
    }

    fun slice(s: List<Sample>, from: Long, to: Long = Long.MAX_VALUE): List<Sample> {
        fun lower(t: Long): Int {
            var lo = 0
            var hi = s.size
            while (lo < hi) {
                val m = (lo + hi) ushr 1
                if (s[m].ts < t) lo = m + 1 else hi = m
            }
            return lo
        }
        val a = lower(from)
        val b = if (to == Long.MAX_VALUE) s.size else lower(to + 1)
        return if (a >= b) emptyList() else s.subList(a, b)
    }

    /** Caricato da spento: il cavo non si è visto, ma alla riaccensione il livello è più alto. */
    fun refilled(a: Sample, b: Sample) = b.gap && a.onBattery && b.onBattery && b.level - a.level >= TOP_UP

    /**
     * L'ultima scarica: quella in corso, o quella finita quando è stato attaccato il caricatore.
     * Un collegamento che aggiunge meno di [TOP_UP] punti non è una ricarica, e non la fa ripartire da zero.
     */
    fun lastDischarge(s: List<Sample>): LongRange? {
        var end = s.lastIndex
        while (end >= 0) {
            while (end >= 0 && !s[end].onBattery) end--
            if (end < 0) return null
            var start = end
            while (start > 0 && !refilled(s[start - 1], s[start])) {
                if (s[start - 1].onBattery) { start--; continue }
                var plug = start - 1
                while (plug > 0 && !s[plug - 1].onBattery) plug--
                if (plug == 0 || s[start].level - s[plug].level >= TOP_UP) break
                start = plug - 1
            }
            val stop = if (end < s.lastIndex && !s[end + 1].gap) end + 1 else end
            val current = end == s.lastIndex
            // Un distacco di pochi minuti durante una ricarica non è una scarica.
            if (current || s[stop].ts - s[start].ts > 10 * 60_000) return s[start].ts..s[stop].ts
            end = start - 1
        }
        return null
    }

    /**
     * Decide se il contatore di carica è credibile su questi campioni, confrontandolo col livello.
     * Su diversi telefoni è fermo, o in un'unità sbagliata.
     * @return quanti punti vale un mAh del contatore, 0 se non gli si può credere
     */
    private fun counterUsable(s: List<Sample>, fullMah: Double?): Double {
        if (fullMah == null || fullMah <= 0) return 0.0
        var levels = 0
        var mah = 0.0
        intervals(s) { a, b, _ ->
            if (a.onBattery) {
                if (a.chargeUah <= 0 || b.chargeUah <= 0) return 0.0
                if (b.slip > 0) return 0.0
                levels += a.level - b.level
                mah += (a.chargeUah - b.chargeUah) / 1000.0
            }
        }
        val pct = mah / fullMah * 100
        // Se si allontana dalla percentuale che l'utente vede scendere, vale la percentuale.
        if (mah <= 0 || abs(pct - levels) > max(2.0, levels * 0.25)) return 0.0
        // Il contatore dice come si divide il calo; il totale resta quello che si è visto scendere.
        // Fino a un punto di scarto è solo l'arrotondamento della percentuale, e il contatore è più preciso.
        return if (levels >= 10 && abs(pct - levels) > 1) levels / mah else 100 / fullMah
    }

    private fun drop(a: Sample, b: Sample, counter: Double): Double =
        if (counter > 0) (a.chargeUah - b.chargeUah) / 1000.0 * counter else a.level - b.level - b.slip

    /** Quanta parte di un intervallo resta fuori da [spans]. Va interrogata in ordine di tempo. */
    private class Outside(spans: List<LongRange>) {
        private val merged = ArrayList<LongRange>()
        private var i = 0

        init {
            for (x in spans.sortedBy { it.first }) {
                val l = merged.lastOrNull()
                if (l != null && x.first <= l.last) merged[merged.lastIndex] = l.first..max(l.last, x.last) else merged += x
            }
        }

        fun share(a: Long, b: Long): Double {
            if (b <= a) return 1.0
            while (i < merged.size && merged[i].last <= a) i++
            var k = i; var busy = 0L
            while (k < merged.size && merged[k].first < b) { busy += min(merged[k].last, b) - max(merged[k].first, a); k++ }
            return 1 - busy.toDouble() / (b - a)
        }
    }

    /**
     * Le app di [service] quasi sempre attive a schermo spento, come una VPN o un'automazione: togliere il loro tempo
     * toglierebbe tutto, quindi si smette solo di indicarle come causa.
     */
    fun alwaysOn(s: List<Sample>, service: Map<String, List<LongRange>>): Set<String> {
        val total = drain(s, null).offMs
        return service.filter { (_, on) -> total > 0 && drain(s, null, Busy(off = on)).offMs < total * .2 }.keys
    }

    /** Di [skip] resta solo ciò che alleggerisce il giudizio: perdonare un'app non deve far sembrare peggiore il resto. */
    fun lenient(s: List<Sample>, fullMah: Double?, skip: Busy): Busy {
        val all = drain(s, fullMah)
        val less = drain(s, fullMah, skip)
        fun worse(a: Double?, b: Double?) = a != null && b != null && b >= a
        return Busy(if (worse(all.onRate, less.onRate)) emptyList() else skip.on, if (worse(all.offRate, less.offRate)) emptyList() else skip.off)
    }

    /** @param skip periodi da non contare, perché l'utente ha detto che lì il consumo è normale */
    fun drain(s: List<Sample>, fullMah: Double?, skip: Busy = Busy()): DrainStats {
        val outOn = Outside(skip.on); val outOff = Outside(skip.off)
        val counter = counterUsable(s, fullMah)
        var onMs = 0L; var offMs = 0L
        var on = 0.0; var off = 0.0
        intervals(s) { a, b, all ->
            if (!a.onBattery) return@intervals
            val share = (if (a.screenOn) outOn else outOff).share(a.ts, b.ts)
            val dt = (all * share).toLong()
            if (dt <= 0) return@intervals
            val pct = drop(a, b, counter) * share
            if (a.screenOn) { onMs += dt; on += pct } else { offMs += dt; off += pct }
        }
        return DrainStats(
            from = s.firstOrNull()?.ts ?: 0, to = s.lastOrNull()?.ts ?: 0,
            onMs = onMs, offMs = offMs, onPct = max(0.0, on), offPct = max(0.0, off),
        )
    }

    /**
     * Assegna il consumo misurato a schermo acceso all'app che in quel momento era in primo piano.
     * [spans] ordinati e senza sovrapposizioni.
     */
    fun apps(s: List<Sample>, spans: List<Span>, fullMah: Double?, label: (String) -> String): List<AppDrain> {
        val counter = counterUsable(s, fullMah)
        val ms = HashMap<String, Long>()
        val pct = HashMap<String, Double>()
        var first = 0
        intervals(s) { a, b, _ ->
            if (!a.onBattery || !a.screenOn) return@intervals
            val wall = b.ts - a.ts
            if (wall <= 0) return@intervals
            val d = drop(a, b, counter)
            while (first < spans.size && spans[first].end <= a.ts) first++
            var i = first
            while (i < spans.size && spans[i].start < b.ts) {
                val sp = spans[i++]
                val o = min(sp.end, b.ts) - max(sp.start, a.ts)
                if (o <= 0) continue
                ms.merge(sp.pkg, o, Long::plus)
                pct.merge(sp.pkg, d * o / wall, Double::plus)
            }
        }
        return ms.map { (p, t) -> AppDrain(p, label(p), t, max(0.0, pct[p] ?: 0.0)) }
            .filter { it.ms >= 30_000 }
            .sortedWith(compareByDescending<AppDrain> { it.pct }.thenByDescending { it.ms })
    }

    fun classify(rate: Double?, limits: DoubleArray): Level = when {
        rate == null -> Level.UNKNOWN
        rate <= limits[0] -> Level.LOW
        rate <= limits[1] -> Level.NORMAL
        rate <= limits[2] -> Level.HIGH
        else -> Level.SEVERE
    }

    /** @param baseline i giorni precedenti: oltre alle soglie conta la tua media, 1,6 volte il solito è comunque un'anomalia */
    fun verdict(d: DrainStats, baseline: DrainStats?, history: History = History()): Verdict {
        fun judge(rate: Double?, base: Double?, limits: DoubleArray): Level {
            val l = classify(rate, limits)
            return if (rate != null && base != null && base > 0 && rate > limits[0] && rate / base >= 1.6) maxOf(l, Level.HIGH) else l
        }
        // Finché i dati sono pochi il ritmo si mostra, ma non si giudica.
        val on = judge(d.onRate.takeIf { d.onReady }, baseline?.takeIf { it.onMs >= 3 * HOUR }?.onRate, ON_LIMITS)
        val off = judge(d.offRate.takeIf { d.offReady }, baseline?.takeIf { it.offMs >= 12 * HOUR }?.offRate, OFF_LIMITS)
        // Uno stato che ha tolto meno di 2 punti non può rendere "eccessivo" il quadro generale.
        val overall = maxOf(
            if (d.onPct >= 2 || off == Level.UNKNOWN) on else Level.UNKNOWN,
            if (d.offPct >= 2 || on == Level.UNKNOWN) off else Level.UNKNOWN,
        ).let { if (it == Level.UNKNOWN) maxOf(minOf(on, Level.NORMAL), minOf(off, Level.NORMAL)) else it }
        // I ritmi restano quelli misurati; il giudizio è severo solo se il problema si ripete da giorni.
        val days = max(if (on >= Level.HIGH) history.onDays else 0, if (off >= Level.HIGH) history.offDays else 0)
        val judged = if (overall < Level.HIGH || days >= History.REPEATED) overall else if (overall == Level.SEVERE) Level.HIGH else Level.NORMAL
        return Verdict(judged, on, off)
    }

    /** Quanti degli ultimi giorni, fino a [until], hanno avuto un consumo sopra la norma misurato abbastanza a lungo. */
    fun history(s: List<Sample>, until: Long, fullMah: Double?, skip: Busy = Busy()): History {
        var on = 0; var off = 0
        repeat(History.DAYS) { k ->
            val end = until - k * History.DAY
            val d = drain(slice(s, end - History.DAY, end), fullMah, skip)
            if (d.onReady && classify(d.onRate, ON_LIMITS) >= Level.HIGH) on++
            if (d.offReady && classify(d.offRate, OFF_LIMITS) >= Level.HIGH) off++
        }
        return History(on, off)
    }

    /** Una pausa a schermo spento da segnalare: ritmo eccessivo, o anche solo alto se dura quanto una notte. */
    fun standbyAnomaly(d: DrainStats): Boolean {
        val rate = d.offRate ?: return false
        return d.offReady && rate > OFF_LIMITS[2] || d.offMs >= 6 * HOUR && rate > OFF_LIMITS[1]
    }

    /** Ore di autonomia residua: mix reale, solo schermo acceso, solo standby. */
    fun hoursLeft(level: Int, rate: Double?): Double? = rate?.takeIf { it > 0.05 }?.let { level / it }

    /** Ore rimaste a schermo sempre acceso e sempre spento. L'uso misto, se noto, sta sempre nel mezzo: i ritmi possono venire da periodi diversi. */
    fun hoursByScreen(level: Int, onRate: Double?, offRate: Double?, mixedRate: Double?): Pair<Double?, Double?> {
        val mixed = hoursLeft(level, mixedRate)
        return hoursLeft(level, onRate)?.let { min(it, mixed ?: it) } to hoursLeft(level, offRate)?.let { max(it, mixed ?: it) }
    }

    fun sessions(s: List<Sample>): List<ChargeSession> {
        val out = ArrayList<ChargeSession>()
        var i = 0
        while (i < s.size) {
            if (s[i].onBattery) { i++; continue }
            val a = i
            while (i + 1 < s.size && !s[i + 1].onBattery && !s[i + 1].gap && s[i + 1].elapsed > s[i].elapsed) i++
            // La lettura al distacco chiude l'intervallo.
            val closing = if (i + 1 < s.size && !s[i + 1].gap && s[i + 1].elapsed > s[i].elapsed) i + 1 else i
            session(s, a, i, closing)?.let(out::add)
            i++
        }
        return out
    }

    private fun session(s: List<Sample>, a: Int, last: Int, closing: Int): ChargeSession? {
        val x = s[a]
        val z = s[closing]
        if (z.ts - x.ts < 2 * 60_000 && last != s.lastIndex) return null
        var longest = 0L // con letture troppo rade la somma della corrente non vale
        var mah = 0.0; var maxW = 0.0
        val pts = ArrayList<Pair<Long, Double>>(last - a + 1)
        for (k in a..last) {
            val w = max(0.0, s[k].watts)
            maxW = max(maxW, w)
            pts += s[k].ts to w
            if (k < closing && s[k].level < 100) {
                val dt = s[k + 1].elapsed - s[k].elapsed
                longest = max(longest, dt)
                mah += max(0, s[k].currentMa) * dt / HOUR
            }
        }
        // Nel tratto finale il livello resta 100 mentre la carica sale ancora: falserebbe la capacità.
        val full = (a..closing).firstOrNull { s[it].level >= 100 } ?: closing
        val added = if (x.chargeUah > 0 && s[full].chargeUah > 0) (s[full].chargeUah - x.chargeUah) / 1000.0 else 0.0
        return ChargeSession(
            x.ts, z.ts, x.level, z.level, maxW, max(0.0, added), pts, if (longest <= 4 * 60_000) mah else 0.0,
        )
    }

    /**
     * Solo da ricariche lunghe: il rapporto istantaneo tra carica residua e livello è troppo facile da falsare.
     * @param measures già riferite a tutta la batteria, dalla più vecchia
     * @param official stato di salute comunicato dal sistema, se accessibile
     */
    fun health(measures: List<CapacityMeasure>, designMah: Double?, official: Int?): Health {
        val valid = measures.mapNotNull { it.full(designMah) }.takeLast(8)
        val full = if (valid.isEmpty()) null else median(valid)
        if (official != null) {
            return Health(official, full ?: designMah?.let { it * official / 100 }, designMah, Confidence.OFFICIAL, valid.size)
        }
        val pct = if (full != null && designMah != null) min(100, (full / designMah * 100).roundToInt()) else null
        val confidence = when {
            pct == null -> Confidence.NONE
            valid.size >= 2 -> Confidence.GOOD
            else -> Confidence.PRELIMINARY
        }
        return Health(pct, full, designMah, confidence, valid.size)
    }

    /**
     * La carica entrata ogni 10%, da corrente e contatore del telefono. Se la batteria è usurata ne entra meno in ogni tratto;
     * se è il sensore a perdere colpi, i tratti a corrente alta e bassa non si somigliano.
     */
    fun intake(s: List<Sample>): List<Intake> {
        class Sum { var mah = 0.0; var wh = 0.0; var ms = 0L; var n = 0 }
        val sums = sortedMapOf<Int, Sum>()
        for (x in sessions(s)) {
            val c = slice(s, x.start, x.end)
            // Il momento esatto in cui scatta un livello: se la ricarica è partita da lì, non si sa a che frazione di punto era.
            fun edge(l: Int) = (1 until c.size).firstOrNull { c[it].level >= l && c[it - 1].level < l }
            for (l in 0..90 step 10) {
                val a = edge(l) ?: continue
                val b = edge(l + 10) ?: continue
                var mah = 0.0; var wh = 0.0; var ms = 0L; var longest = 0L
                for (i in a until b) {
                    val dt = c[i + 1].elapsed - c[i].elapsed
                    longest = max(longest, dt); ms += dt
                    mah += max(0, c[i].currentMa) * dt / HOUR
                    wh += max(0.0, c[i].watts) * dt / HOUR
                }
                val counter = if (c[a].chargeUah > 0) (c[b].chargeUah - c[a].chargeUah) / 1000.0 else 0.0
                // Come per la capacità: le due misure devono somigliarsi.
                if (longest > 4 * 60_000 || mah <= 0 || counter > 0 && abs(counter - mah) / max(counter, mah) > .3) continue
                sums.getOrPut(l) { Sum() }.let { it.mah += if (counter > 0) (mah + counter) / 2 else mah; it.wh += wh; it.ms += ms; it.n++ }
            }
        }
        return sums.map { (l, x) -> Intake(l, l + 10, x.mah / x.n, x.wh / (x.ms / HOUR), x.n) }
    }

    /**
     * Le ricariche vere, dalla più recente. Un collegamento che non fa salire la batteria non è una ricarica, e due
     * tratti attaccati (app aggiornata, cavo mosso) sono una ricarica sola.
     */
    fun charges(s: List<Sample>, fullMah: Double?): List<ChargeLog> {
        val joined = ArrayList<ChargeSession>()
        for (b in sessions(s)) {
            val a = joined.lastOrNull()
            if (a != null && b.start - a.end <= JOIN && b.fromLevel - a.toLevel in -1..3) joined[joined.lastIndex] = join(a, b)
            else joined += b
        }
        return joined.filter { it.gained >= TOP_UP }.map { x ->
            val part = slice(s, x.start, x.end)
            val cuts = listOf(x.fromLevel) + MARKS.filter { it > x.fromLevel && it < x.toLevel } + x.toLevel
            val tens = steps(part, (0..100 step 10).filter { it in x.fromLevel..x.toLevel })
            val measured = tens.map { measuredWatts(part, it) }
            val risen = tens.map { risenWatts(part, it, fullMah) }
            // Un solo metro per tutta la ricarica, così le decine restano confrontabili.
            val both = tens.indices.filter { measured[it] != null && risen[it] != null }
            val ratio = if (both.isEmpty()) null else both.sumOf { measured[it]!! * tens[it].ms } / both.sumOf { risen[it]!! * tens[it].ms }
            val trust = measured.none { it == null } && (ratio == null || ratio in 0.65..1.35)
            val watts = if (trust) measured else risen
            val mah = charged(part, x, fullMah)
            fun full(d: ChargeStep) = d.copy(watts = if (trust) measuredWatts(part, d) else risenWatts(part, d, fullMah), mah = mah(d))
            val first = (x.fromLevel + 9) / 10 * 10; val last = x.toLevel / 10 * 10
            ChargeLog(
                x, steps(part, cuts).filter { it.to - it.from >= 3 }.map { it.copy(mah = mah(it)) }, tens.mapIndexed { i, d -> d.copy(watts = watts[i], mah = mah(d)) },
                !trust && watts.any { it != null },
                head = if (x.fromLevel < min(first, x.toLevel)) steps(part, listOf(x.fromLevel, min(first, x.toLevel))).firstOrNull()?.let(::full) else null,
                tail = if (last >= first && x.toLevel > last) steps(part, listOf(last, x.toLevel)).firstOrNull()?.let(::full) else null,
            )
        }.filter { it.steps.isNotEmpty() }.asReversed()
    }

    private fun ends(charge: List<Sample>, d: ChargeStep): Pair<Int, Int> =
        charge.indexOfFirst { it.level >= d.from } to charge.indexOfFirst { it.level >= d.to }

    /**
     * I mAh entrati tra due livelli, con un solo metro per tutta la ricarica: il contatore del telefono, se no la somma della corrente,
     * se no la salita del livello. I primi due valgono solo se spiegano la salita.
     */
    private fun charged(charge: List<Sample>, x: ChargeSession, fullMah: Double?): (ChargeStep) -> Double? {
        fun counter(d: ChargeStep): Double? = ends(charge, d).let { (a, b) ->
            if (charge[a].chargeUah <= 0 || charge[b].chargeUah <= 0) null else ((charge[b].chargeUah - charge[a].chargeUah) / 1000.0).takeIf { it > 0 }
        }
        fun current(d: ChargeStep): Double? {
            val (a, b) = ends(charge, d)
            var ms = 0L; var mah = 0.0
            for (i in a until b) {
                val dt = charge[i + 1].ts - charge[i].ts
                if (dt <= 0 || dt > SILENCE || charge[i + 1].gap || charge[i].currentMa == 0) continue
                ms += dt; mah += max(0, charge[i].currentMa) * dt / HOUR
            }
            return if (ms >= d.ms * .7 && mah > 0) mah * d.ms / ms else null
        }
        fun level(d: ChargeStep) = fullMah?.takeIf { it > 0 }?.let { (d.to - d.from) / 100.0 * it }
        val all = ChargeStep(x.fromLevel, x.toLevel, charge.first { it.level >= x.toLevel }.ts - charge.first().ts)
        val expected = level(all)
        val meter = listOf(::counter, ::current).firstOrNull { f -> f(all)?.let { expected == null || it / expected in 0.65..1.35 } == true }
        return { d -> meter?.invoke(d) ?: level(d) }
    }

    /** Media dei watt dichiarati dal telefono nel tratto, null se le letture non lo coprono quasi tutto. */
    private fun measuredWatts(charge: List<Sample>, d: ChargeStep): Double? {
        val (a, b) = ends(charge, d)
        var ms = 0L; var sum = 0.0
        for (i in a until b) {
            val dt = charge[i + 1].ts - charge[i].ts
            if (dt <= 0 || dt > SILENCE || charge[i + 1].gap || charge[i].currentMa == 0) continue
            ms += dt; sum += max(0.0, charge[i].watts) * dt
        }
        return if (ms >= d.ms * 0.7) sum / ms else null
    }

    /** Watt che spiegano la salita del livello in quel tempo. */
    private fun risenWatts(charge: List<Sample>, d: ChargeStep, fullMah: Double?): Double? {
        if (fullMah == null || fullMah <= 0) return null
        val (a, b) = ends(charge, d)
        val volt = listOf(charge[a], charge[b]).map { if (it.mv > 5500) it.mv / 2 else it.mv }.average() / 1000
        return (d.to - d.from) / 100.0 * fullMah / 1000 * volt / (d.ms / HOUR)
    }

    private fun join(a: ChargeSession, b: ChargeSession) = a.copy(
        end = b.end, toLevel = b.toLevel, maxW = max(a.maxW, b.maxW), addedMah = a.addedMah + b.addedMah,
        points = a.points + b.points, currentMah = a.currentMah + b.currentMah,
    )

    /** Tempo tra un livello e il successivo di [cuts], dal primo istante in cui ciascuno viene raggiunto. */
    private fun steps(charge: List<Sample>, cuts: List<Int>): List<ChargeStep> {
        val at = cuts.map { l -> charge.firstOrNull { it.level >= l }?.ts }
        return cuts.indices.drop(1).mapNotNull { i ->
            val a = at[i - 1] ?: return@mapNotNull null
            val b = at[i] ?: return@mapNotNull null
            ChargeStep(cuts[i - 1], cuts[i], b - a).takeIf { it.ms > 0 }
        }
    }

    /**
     * Per ogni app con un servizio attivo, il ritmo a schermo spento con e senza di lei. Di notte e in Wi-Fi si consuma comunque
     * meno: si confrontano solo ore simili (notte o giorno, Wi-Fi o rete mobile), pesate su quando l'app lavorava.
     */
    fun suspects(s: List<Sample>, service: Map<String, List<LongRange>>, fullMah: Double?, tz: TimeZone = TimeZone.getDefault(), label: (String) -> String = { it }): List<Suspect> {
        val counter = counterUsable(s, fullMah)
        val cal = Calendar.getInstance(tz)
        class Bit(val a: Long, val b: Long, val ms: Long, val pct: Double, val group: Int)
        val bits = ArrayList<Bit>()
        intervals(s) { a, b, dt ->
            if (!a.onBattery || a.screenOn || b.ts <= a.ts) return@intervals
            cal.timeInMillis = a.ts
            bits += Bit(a.ts, b.ts, dt, drop(a, b, counter), (if (cal.get(Calendar.HOUR_OF_DAY) < 8) 2 else 0) + if (a.net == Net.MOBILE) 1 else 0)
        }
        return service.map { (pkg, l) ->
            val out = Outside(l)
            val on = DoubleArray(4); val onPct = DoubleArray(4); val rest = DoubleArray(4); val restPct = DoubleArray(4)
            for (x in bits) {
                val free = out.share(x.a, x.b)
                on[x.group] += x.ms * (1 - free); onPct[x.group] += x.pct * (1 - free)
                rest[x.group] += x.ms * free; restPct[x.group] += x.pct * free
            }
            val g = (0..3).filter { on[it] >= COMPARE && rest[it] >= COMPARE }
            val ms = g.sumOf { on[it] }; val restMs = g.sumOf { rest[it] }
            if (ms < 2 * HOUR || restMs < 2 * HOUR) Suspect(pkg, label(pkg), on.sum().toLong())
            else Suspect(pkg, label(pkg), ms.toLong(), max(0.0, g.sumOf { onPct[it] }) / (ms / HOUR), max(0.0, g.sumOf { on[it] * restPct[it] / rest[it] }) / ms * HOUR, restMs.toLong())
        }.sortedWith(compareByDescending<Suspect> { it.extra }.thenByDescending { it.offMs })
    }

    /**
     * La risposta alla domanda "c'è un'app che consuma di nascosto?".
     * @param d la scarica in corso, o la settimana se è appena iniziata
     * @param active quanto a lungo ogni app ha lavorato a schermo spento in [d]
     * @param official i conti di Android, se confrontabili col tempo sullo schermo: valgono più di ogni confronto
     */
    fun hidden(d: DrainStats, found: List<Suspect>, active: Map<String, Long>, official: List<AppEnergy>?, normal: Set<String>): Hidden {
        val rate = d.offRate.takeIf { d.offReady }
        val level = classify(rate, OFF_LIMITS)
        if (official != null) {
            // Con lei davanti un'app non può aver usato più di quanto è sceso il telefono intero: il resto è per forza background.
            val l = official.filter { it.pkg.isNotEmpty() && it.pkg !in normal }
                .mapNotNull { x -> if (x.pct == null || x.screenPct == null) null else x to x.pct - x.screenPct }.filter { it.second >= 3 }.sortedByDescending { it.second }
            return Hidden(rate, level, l.take(3).map { (x, pct) -> Suspect(x.pkg, x.label, pct = pct, wakeMs = x.wakeMs) }, emptyList(), true)
        }
        val list = found.filter { it.pkg !in normal }
        val maybe = if (level < Level.HIGH) emptyList() else list.filter { it.rate == null }.mapNotNull { x ->
            active[x.pkg]?.takeIf { it >= HOUR && it >= d.offMs * .4 }?.let { x.copy(offMs = it) }
        }.sortedByDescending { it.offMs }
        return Hidden(rate, level, list.filter { it.guilty }.take(3), maybe.take(3), false)
    }

    /**
     * I tratti a schermo acceso, ognuno contato una volta sola: da [from] in poi quelli di Android, che segna l'istante esatto
     * di ogni accensione e spegnimento; prima, e nei tratti [unsure], le nostre letture.
     */
    fun screen(own: List<LongRange>, system: List<LongRange>, from: Long?, unsure: List<LongRange> = emptyList()): List<LongRange> {
        if (from == null) return own
        fun cut(l: List<LongRange>, a: Long, b: Long) = l.filter { it.first < b && it.last > a }.map { max(it.first, a)..min(it.last, b) }
        return cut(own, Long.MIN_VALUE, from) + unsure.flatMap { cut(own, max(it.first, from), it.last) } + cut(system, from, Long.MAX_VALUE)
    }

    /**
     * I tratti lunghi in cui lo schermo risulta acceso ma nessuna app è davanti: per Android il telefono è "in uso" anche col
     * display spento, per esempio dal sensore di prossimità. Solo da [from], da quando si sa quali app erano aperte.
     */
    fun idle(lit: List<LongRange>, apps: List<Span>, from: Long): List<LongRange> {
        val out = ArrayList<LongRange>()
        for (x in lit) {
            var a = max(x.first, from)
            for (u in apps) {
                if (u.end <= a || u.start >= x.last) continue
                if (u.start - a >= IDLE) out += a..u.start
                a = max(a, u.end)
            }
            if (x.last - a >= IDLE) out += a..x.last
        }
        return out
    }

    /** I tratti in cui il telefono era attivo ma con il display spento. */
    fun dark(s: List<Sample>): List<LongRange> {
        val out = ArrayList<LongRange>()
        intervals(s) { a, b, _ ->
            if (!a.dark || b.ts <= a.ts) return@intervals
            val l = out.lastOrNull()
            if (l != null && l.last == a.ts) out[out.lastIndex] = l.first..b.ts else out += a.ts..b.ts
        }
        return out
    }

    /** [l] senza le parti coperte da [off]. */
    fun without(l: List<LongRange>, off: List<LongRange>): List<LongRange> = off.fold(l) { acc, o ->
        acc.flatMap { x ->
            if (o.last <= x.first || o.first >= x.last) listOf(x)
            else listOf(x.first..o.first, o.last..x.last).filter { it.last > it.first }
        }
    }

    /** Tempo a schermo acceso e spento da quando è stato staccato il cavo, anche se non aveva caricato niente. Null alla spina. */
    fun unplugged(s: List<Sample>, fullMah: Double?): DrainStats? {
        if (s.isEmpty() || !s.last().onBattery) return null
        val i = (s.lastIndex downTo 1).firstOrNull { !s[it - 1].onBattery || refilled(s[it - 1], s[it]) } ?: return null
        return drain(s.subList(i, s.size), fullMah)
    }

    /** L'inizio del giorno di [now], o di [back] giorni prima. */
    fun midnight(now: Long, back: Int = 0, tz: TimeZone = TimeZone.getDefault()): Long = Calendar.getInstance(tz).apply {
        timeInMillis = now
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        add(Calendar.DAY_OF_YEAR, -back)
    }.timeInMillis

    /** Tempo a schermo acceso per giorno, spezzato a mezzanotte. */
    fun screenByDay(spans: List<LongRange>, now: Long, days: Int, tz: TimeZone = TimeZone.getDefault(), apps: List<Span> = emptyList()): List<DayScreen> {
        val c = Calendar.getInstance(tz).apply { timeInMillis = midnight(now, days - 1, tz) }
        return List(days) {
            val a = c.timeInMillis
            c.add(Calendar.DAY_OF_YEAR, 1)
            val b = c.timeInMillis
            val lit = spans.filter { it.first < b && it.last > a }.map { max(it.first, a)..min(it.last, b) }.sortedBy { it.first }
            val joined = ArrayList<LongRange>()
            for (x in lit) {
                val l = joined.lastOrNull()
                if (l != null && x.first - l.last < 60_000) joined[joined.lastIndex] = l.first..max(l.last, x.last) else joined += x
            }
            val used = HashMap<String, Long>()
            val times = HashMap<String, ArrayList<LongRange>>()
            for (u in apps) if (u.start < b && u.end > a) {
                for (x in lit) {
                    // Al secondo intero: così le righe mostrate sommano esattamente al totale.
                    val from = max(x.first, u.start) / 1000 * 1000; val to = min(x.last, u.end) / 1000 * 1000
                    if (to <= from) continue
                    used.merge(u.pkg, to - from, Long::plus)
                    val l = times.getOrPut(u.pkg) { ArrayList() }
                    if (l.isNotEmpty() && from == l.last().last) l[l.lastIndex] = l.last().first..to else l += from..to
                }
            }
            DayScreen(a, lit.sumOf { it.last - it.first }, joined, used.toList().sortedByDescending { it.second }, times = times)
        }
    }

    /** I tratti accesi più lunghi di [d], in ordine di orario: servono a riconoscere quelli in cui non lo stava usando nessuno. */
    fun longest(d: DayScreen, apps: List<Span>, s: List<Sample>, fullMah: Double?): List<LitStretch> =
        d.spans.filter { it.last - it.first >= STRETCH }.sortedByDescending { it.last - it.first }.take(5).sortedBy { it.first }.map { x ->
            val used = HashMap<String, Long>()
            for (u in apps) {
                val ms = min(u.end, x.last) - max(u.start, x.first)
                if (ms > 0) used.merge(u.pkg, ms, Long::plus)
            }
            val r = drain(slice(s, x.first, x.last), fullMah)
            // Se era quasi sempre alla spina la batteria usata non dice niente.
            LitStretch(x, used.maxByOrNull { it.value }?.key, if (r.onMs + r.offMs >= (x.last - x.first) * .8) r.onPct + r.offPct else null)
        }

    /**
     * La lettura da inserire tra [a] e [b] quando in mezzo lo schermo si è spento senza avvisare. A schermo acceso si legge
     * almeno ogni 2 minuti: un silenzio più lungo vuol dire che il telefono si è addormentato, o ha congelato l'app, prima di
     * dirci che lo schermo si spegneva. Quel tempo non è schermo acceso.
     */
    fun bridge(a: Sample, b: Sample): Sample? {
        if (!a.screenOn || b.gap || b.elapsed - a.elapsed <= SILENCE || b.ts - a.ts <= SILENCE) return null
        return a.copy(ts = a.ts + TICK, elapsed = a.elapsed + TICK, uptime = min(a.uptime + TICK, b.uptime), screenOn = false)
    }

    /** I tratti di doze. Finiscono al cambio di stato, o prima se lo schermo si accende o si attacca la spina. */
    fun doze(marks: List<DozeMark>, s: List<Sample>, now: Long): List<DozeSpan> = marks.mapIndexedNotNull { i, a ->
        if (a.mode == 0) return@mapIndexedNotNull null
        val next = marks.getOrNull(i + 1)
        val after = slice(s, a.ts + 1, next?.ts ?: now)
        val woke = after.firstOrNull { it.screenOn || !it.onBattery || it.gap }
        val end = when {
            // Pila è stata chiusa nel mezzo: vale solo ciò che ha visto.
            woke?.gap == true || (woke == null && next?.start == true) -> after.lastOrNull { !it.gap && it.ts < (woke?.ts ?: Long.MAX_VALUE) }?.ts ?: a.ts
            woke != null -> woke.ts
            else -> next?.ts ?: now
        }
        DozeSpan(a.ts, end, a.mode == 2).takeIf { end > a.ts }
    }

    /** I periodi di riposo tra [from] e [to], dal più recente. */
    fun rests(spans: List<DozeSpan>, s: List<Sample>, from: Long, to: Long, fullMah: Double?): List<Rest> {
        val groups = ArrayList<ArrayList<DozeSpan>>()
        for (x in spans) {
            val d = DozeSpan(max(x.start, from), min(x.end, to), x.deep)
            if (d.end <= d.start) continue
            val g = groups.lastOrNull()
            val prev = g?.last()
            if (prev != null && d.start - prev.end <= MAINTENANCE && slice(s, prev.end, d.start).none { it.screenOn || !it.onBattery }) g += d
            else groups += arrayListOf(d)
        }
        return groups.map { g ->
            Rest(
                g.first().start, g.last().end, g.filter { it.deep }.sumOf { it.end - it.start }, g.filter { !it.deep }.sumOf { it.end - it.start },
                drain(slice(s, g.first().start, g.last().end), fullMah).offPct,
            )
        }.filter { it.ms >= 5 * 60_000 }.asReversed()
    }

    /**
     * Quanto si consuma in media, a schermo acceso e spento, a seconda della rete. Il segnale divide solo il tempo passato con i
     * dati mobili, compreso quello in cui sono caduti perché non c'era campo: in Wi-Fi non spiegherebbe niente.
     */
    fun situations(s: List<Sample>, fullMah: Double?): List<Situation> {
        val counter = counterUsable(s, fullMah)
        val n = Place.entries.size
        val onMs = LongArray(n); val offMs = LongArray(n)
        val on = DoubleArray(n); val off = DoubleArray(n)
        fun bars(x: Sample) = when { x.signal < 0 -> null; x.signal == 0 -> Place.NONE; x.signal == 1 -> Place.WEAK; else -> Place.GOOD }
        intervals(s) { a, b, dt ->
            if (!a.onBattery) return@intervals
            val d = drop(a, b, counter)
            val net = when (a.net) {
                Net.WIFI -> Place.WIFI
                Net.MOBILE -> Place.MOBILE
                Net.OFFLINE -> if (a.signal == 0) Place.MOBILE else Place.OFFLINE
                else -> null
            }
            // Il segnale si legge solo ogni tanto: se è cambiato nel mezzo, quel tratto non si può attribuire.
            for (p in listOfNotNull(Place.ALL, net, bars(a).takeIf { net == Place.MOBILE && it == bars(b) })) {
                if (a.screenOn) { onMs[p.ordinal] += dt; on[p.ordinal] += d } else { offMs[p.ordinal] += dt; off[p.ordinal] += d }
            }
        }
        return Place.entries.map { Situation(it, onMs[it.ordinal], on[it.ordinal], offMs[it.ordinal], off[it.ordinal]) }
    }

    /**
     * Si sa quanto ogni app è stata sullo schermo da [since]? No se Pila non c'era, o se Android ha già dimenticato le app di
     * quei giorni: allora un'app usata tanto sembrerebbe consumare di nascosto.
     * @param known da quando Android ricorda accensioni e app
     */
    fun covered(s: List<Sample>, since: Long, known: Long?): Boolean {
        val x = slice(s, since)
        if (x.isEmpty() || s.first().ts > since + 10 * 60_000) return false
        var blind = 0L
        for (i in 1 until x.size) if (x[i].gap) blind += x[i].ts - x[i - 1].ts
        return blind <= HOUR && drain(slice(s, since, known ?: Long.MAX_VALUE), null).onMs <= 10 * 60_000
    }

    /** I periodi col risparmio energetico acceso. */
    fun savers(s: List<Sample>): List<LongRange> {
        val out = ArrayList<LongRange>()
        intervals(s) { a, b, _ ->
            if (!a.saver || b.ts <= a.ts) return@intervals
            if (out.lastOrNull()?.last == a.ts) out[out.lastIndex] = out.last().first..b.ts else out += a.ts..b.ts
        }
        return out
    }

    /** Con che rete si era, momento per momento. [Place.WEAK] comprende il segnale assente, [Place.MOBILE] è il resto dei dati mobili. */
    fun nets(s: List<Sample>): List<NetSpan> {
        val out = ArrayList<NetSpan>()
        intervals(s) { a, b, _ ->
            if (b.ts <= a.ts) return@intervals
            val p = when (a.net) {
                Net.WIFI -> Place.WIFI
                Net.MOBILE -> if (a.signal in 0..1) Place.WEAK else Place.MOBILE
                Net.OFFLINE -> if (a.signal == 0) Place.WEAK else Place.OFFLINE
                else -> return@intervals
            }
            val l = out.lastOrNull()
            if (l != null && l.place == p && l.end == a.ts) out[out.lastIndex] = l.copy(end = b.ts) else out += NetSpan(p, a.ts, b.ts)
        }
        return out
    }

    /**
     * La lettura al distacco dell'ultima ricarica arrivata almeno a [FULL]. Se da allora la batteria non è ancora scesa e il
     * telefono è di nuovo in carica, era solo il cavo mosso: vale la ricarica prima.
     */
    fun sinceFull(s: List<Sample>): Sample? {
        var low = Int.MAX_VALUE
        for (i in s.lastIndex downTo 1) {
            low = min(low, s[i].level)
            if (!s[i].onBattery) continue
            if (if (s[i - 1].onBattery) !refilled(s[i - 1], s[i]) || s[i].level < FULL else s[i - 1].level < FULL) continue
            if (s.last().onBattery || low <= s[i].level - TOP_UP) return s[i]
        }
        return null
    }

    /**
     * Spezza la curva in periodi d'uso, pause e ricariche. Due usi separati da meno di [pause] sono lo stesso periodo:
     * nessuno distingue una curva fatta di trenta sbloccate. Con zero ogni accensione è un tratto a sé.
     */
    fun stretches(s: List<Sample>, rests: List<Rest>, fullMah: Double?, pause: Long = PAUSE): List<Stretch> {
        val counter = counterUsable(s, fullMah)
        val out = ArrayList<Stretch>()
        for (i in 1 until s.size) {
            val a = s[i - 1]; val b = s[i]
            if (b.gap || b.elapsed <= a.elapsed || b.ts <= a.ts) continue
            val use = if (!a.onBattery) Use.CHARGE else if (a.screenOn) Use.ON else Use.OFF
            val on = if (use == Use.ON) b.ts - a.ts else 0
            val d = if (use == Use.CHARGE) (b.level - a.level).toDouble() else drop(a, b, counter) + b.slip // la curva mostra ciò che si è visto scendere
            val p = out.lastOrNull()?.takeIf { it.end == a.ts }
            if (p?.use == use) { out[out.lastIndex] = p.copy(end = b.ts, toLevel = b.level, pct = p.pct + d, onMs = p.onMs + on); continue }
            val q = out.getOrNull(out.size - 2)
            if (use == Use.ON && p?.use == Use.OFF && p.end - p.start < pause && q?.use == Use.ON && q.end == p.start) {
                out.removeAt(out.lastIndex)
                out[out.lastIndex] = q.copy(end = b.ts, toLevel = b.level, pct = q.pct + p.pct + d, onMs = q.onMs + on)
            } else out += Stretch(use, a.ts, b.ts, a.level, b.level, d, on)
        }
        return out.map { x ->
            val doze = if (x.use != Use.OFF) 0 else rests.sumOf { r -> min(r.ms, max(0L, min(r.end, x.end) - max(r.start, x.start))) }
            x.copy(pct = max(0.0, x.pct), dozeMs = doze)
        }
    }

    /** Le pause da unire quando si guarda un intervallo lungo [span]: solo quelle troppo strette per distinguerle e toccarle. */
    fun pauseFor(span: Long): Long = longArrayOf(10 * 60_000L, 5 * 60_000L, 2 * 60_000L, 60_000L, 30_000L).firstOrNull { it <= span * 3 / 200 } ?: 0

    fun screenSpans(s: List<Sample>): List<LongRange> {
        val out = ArrayList<LongRange>()
        intervals(s) { a, b, _ ->
            if (!a.screenOn || b.ts <= a.ts) return@intervals
            val l = out.lastOrNull()
            if (l != null && l.last == a.ts) out[out.lastIndex] = l.first..b.ts else out += a.ts..b.ts
        }
        return out
    }

    private fun median(v: List<Double>): Double {
        val x = v.sorted()
        return if (x.size % 2 == 1) x[x.size / 2] else (x[x.size / 2 - 1] + x[x.size / 2]) / 2
    }
}

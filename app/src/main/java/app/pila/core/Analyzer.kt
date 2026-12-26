package app.pila.core

import java.util.Calendar
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Tutti i calcoli, senza dipendenze Android. I campioni sono sempre in ordine di tempo. */
object Analyzer {
    /** Soglie in %/h: sotto la prima è contenuto, poi normale, alto, eccessivo. */
    val ON_LIMITS = doubleArrayOf(8.0, 15.0, 22.0)
    val OFF_LIMITS = doubleArrayOf(0.6, 1.5, 3.0)
    private const val HOUR = DrainStats.HOUR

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

    /** L'ultima scarica: quella in corso, o quella finita quando è stato attaccato il caricatore. */
    fun lastDischarge(s: List<Sample>): LongRange? {
        var end = s.lastIndex
        while (end >= 0) {
            while (end >= 0 && !s[end].onBattery) end--
            if (end < 0) return null
            var start = end
            while (start > 0 && s[start - 1].onBattery) start--
            val stop = if (end < s.lastIndex) end + 1 else end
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
     */
    private fun counterUsable(s: List<Sample>, fullMah: Double?): Boolean {
        if (fullMah == null || fullMah <= 0) return false
        var levels = 0
        var mah = 0.0
        intervals(s) { a, b, _ ->
            if (a.onBattery) {
                if (a.chargeUah <= 0 || b.chargeUah <= 0) return false
                levels += a.level - b.level
                mah += (a.chargeUah - b.chargeUah) / 1000.0
            }
        }
        val pct = mah / fullMah * 100
        return if (levels < 3) mah > 0 && abs(pct - levels) <= 2 else pct / levels in 0.6..1.6
    }

    private fun drop(a: Sample, b: Sample, fullMah: Double?, counter: Boolean): Double =
        if (counter) (a.chargeUah - b.chargeUah) / 1000.0 / fullMah!! * 100 else (a.level - b.level).toDouble()

    fun drain(s: List<Sample>, fullMah: Double?): DrainStats {
        val counter = counterUsable(s, fullMah)
        var onMs = 0L; var offMs = 0L; var awake = 0L
        var on = 0.0; var off = 0.0
        var brightSum = 0.0; var brightMs = 0L
        var weakMs = 0L; var signalMs = 0L
        var maxTemp = 0
        intervals(s) { a, b, dt ->
            if (!a.onBattery) return@intervals
            val pct = drop(a, b, fullMah, counter)
            maxTemp = max(maxTemp, max(a.temp, b.temp))
            if (a.signal >= 0) {
                signalMs += dt
                if (a.signal <= 1) weakMs += dt
            }
            if (a.screenOn) {
                onMs += dt; on += pct
                if (a.brightness >= 0) { brightSum += a.brightness.toDouble() * dt; brightMs += dt }
            } else {
                offMs += dt; off += pct
                awake += (b.uptime - a.uptime).coerceIn(0, dt)
            }
        }
        return DrainStats(
            from = s.firstOrNull()?.ts ?: 0, to = s.lastOrNull()?.ts ?: 0,
            onMs = onMs, offMs = offMs, onPct = max(0.0, on), offPct = max(0.0, off), awakeOffMs = awake,
            avgBrightness = if (brightMs > 0) (brightSum / brightMs).roundToInt() else null,
            weakSignalShare = if (signalMs > HOUR) weakMs.toDouble() / signalMs else null,
            maxTemp = maxTemp,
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
            val d = drop(a, b, fullMah, counter)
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

    fun verdict(
        d: DrainStats,
        baseline: DrainStats?,
        apps: List<AppDrain>,
        background: List<BackgroundUse>,
    ): Verdict {
        val out = ArrayList<Finding>()

        // Oltre alle soglie assolute conta la tua media: 1,6 volte il solito è comunque un'anomalia.
        fun judge(rate: Double?, base: Double?, limits: DoubleArray, name: String): Level {
            var l = classify(rate, limits)
            if (rate != null && base != null && base > 0 && rate > limits[0] && rate / base >= 1.6) {
                if (l < Level.HIGH) l = Level.HIGH
                out += Finding(
                    Cause.BASELINE, "Più del tuo solito $name",
                    "${Fmt.dec(rate)}%/h contro una tua media di ${Fmt.dec(base)}%/h",
                )
            }
            return l
        }
        val baseOn = baseline?.takeIf { it.onMs >= 3 * HOUR }?.onRate
        val baseOff = baseline?.takeIf { it.offMs >= 12 * HOUR }?.offRate
        val on = judge(d.onRate, baseOn, ON_LIMITS, "a schermo acceso")
        val off = judge(d.offRate, baseOff, OFF_LIMITS, "a schermo spento")

        if (off >= Level.HIGH) {
            d.awakeOffShare?.takeIf { it >= 0.35 }?.let {
                out += Finding(
                    Cause.AWAKE, "Il telefono non riposa",
                    "A schermo spento è rimasto sveglio il ${(it * 100).roundToInt()}% del tempo: qualcosa lavora in background",
                )
            }
            background.firstOrNull()?.let { out += backgroundFinding(it) }
        }
        if (on >= Level.HIGH || off >= Level.HIGH) {
            d.weakSignalShare?.takeIf { it >= 0.4 }?.let {
                out += Finding(
                    Cause.SIGNAL, "Segnale debole",
                    "Per il ${(it * 100).roundToInt()}% del tempo la rete aveva al massimo una tacca, e la radio consuma di più",
                )
            }
        }
        if (on >= Level.HIGH) {
            val total = apps.sumOf { it.pct }
            apps.firstOrNull()?.takeIf { it.pct >= 1 && it.pct >= total * 0.25 }?.let {
                out += Finding(
                    Cause.APP, "${it.label} è l'app che pesa di più",
                    "${Fmt.dec(it.pct)}% di batteria in ${Fmt.duration(it.ms)}", it.pkg,
                )
            }
            val avg = d.onRate ?: 0.0
            apps.drop(1).filter { it.pct >= 1 && it.ms >= 5 * 60_000 }
                .maxByOrNull { it.rate ?: 0.0 }
                ?.takeIf { (it.rate ?: 0.0) >= avg * 1.4 }?.let {
                    out += Finding(
                        Cause.APP, "${it.label} consuma in fretta",
                        "${Fmt.dec(it.rate!!)}%/h mentre la usi, contro una media di ${Fmt.dec(avg)}%/h", it.pkg,
                    )
                }
            d.avgBrightness?.takeIf { it >= 70 }?.let {
                out += Finding(Cause.BRIGHTNESS, "Luminosità alta", "In media al $it% del massimo")
            }
        }
        if (d.maxTemp >= 420) {
            out += Finding(
                Cause.HEAT, "Batteria calda", "Ha toccato i ${Fmt.dec(d.maxTemp / 10.0)} °C: consuma di più e si usura prima",
            )
        }
        // Uno stato che ha tolto meno di 2 punti non può rendere "eccessivo" il quadro generale.
        val overall = maxOf(
            if (d.onPct >= 2 || off == Level.UNKNOWN) on else Level.UNKNOWN,
            if (d.offPct >= 2 || on == Level.UNKNOWN) off else Level.UNKNOWN,
        ).let { if (it == Level.UNKNOWN) maxOf(minOf(on, Level.NORMAL), minOf(off, Level.NORMAL)) else it }
        // La causa concreta prima del confronto con la media.
        return Verdict(overall, on, off, out.sortedBy { it.cause == Cause.BASELINE })
    }

    private fun backgroundFinding(b: BackgroundUse): Finding {
        val detail = when {
            b.mah != null -> "${b.mah.roundToInt()} mAh secondo Android" +
                if (b.wakeMs > 60_000) ", e ha tenuto sveglio il telefono per ${Fmt.duration(b.wakeMs)}" else ""
            b.serviceMs > 10 * 60_000 -> "È rimasta attiva in background per ${Fmt.duration(b.serviceMs)}"
            else -> "Ha scambiato ${Fmt.bytes(b.bytes)} in background"
        }
        val title = if (b.mah != null) "${b.label} è l'app che consuma di più" else "${b.label} è la prima indiziata"
        return Finding(Cause.BACKGROUND, title, detail, b.pkg)
    }

    /** Ore di autonomia residua: mix reale, solo schermo acceso, solo standby. */
    fun hoursLeft(level: Int, rate: Double?): Double? = rate?.takeIf { it > 0.05 }?.let { level / it }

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
        var wh = 0.0; var mah = 0.0; var ms = 0L; var maxW = 0.0; var maxT = 0
        val pts = ArrayList<Pair<Long, Double>>(last - a + 1)
        for (k in a..last) {
            val w = max(0.0, s[k].watts)
            maxW = max(maxW, w); maxT = max(maxT, s[k].temp)
            pts += s[k].ts to w
            // A 100% la corrente è quasi nulla: non deve abbassare la media.
            if (k < closing && s[k].level < 100) {
                val dt = s[k + 1].elapsed - s[k].elapsed
                wh += w * dt / HOUR; ms += dt
                mah += max(0, s[k].currentMa) * dt / HOUR
            }
        }
        // Nel tratto finale il livello resta 100 mentre la carica sale ancora: falserebbe la capacità.
        val full = (a..closing).firstOrNull { s[it].level >= 100 } ?: closing
        val added = if (x.chargeUah > 0 && s[full].chargeUah > 0) (s[full].chargeUah - x.chargeUah) / 1000.0 else 0.0
        return ChargeSession(
            x.ts, z.ts, x.level, z.level, if (ms > 0) wh / (ms / HOUR) else 0.0, maxW, maxT,
            x.plugged, max(0.0, added), pts, mah,
        )
    }

    /**
     * Vero se la corrente misurata spiega solo metà della carica entrata: il telefono riferisce una cella su due.
     * Null se la ricarica è troppo corta per dirlo.
     */
    fun halvedCurrent(c: ChargeSession, designMah: Double): Boolean? {
        val points = c.toLevel - c.fromLevel
        if (points < 12 || c.currentMah <= 0) return null
        return c.currentMah / (points / 100.0 * designMah) in 0.35..0.62
    }

    /** Come sopra per il contatore di carica: a [level]% dovrebbe segnare circa quella quota della capacità. */
    fun halvedCounter(chargeUah: Long, level: Int, designMah: Double): Boolean =
        level >= 20 && chargeUah / 1000.0 / (level / 100.0 * designMah) in 0.3..0.58

    /**
     * @param measured capacità dedotte dalle ricariche passate, dalla più vecchia
     * @param official stato di salute comunicato dal sistema, se accessibile
     */
    fun health(s: List<Sample>, measured: List<Double>, designMah: Double?, official: Int?): Health {
        fun plausible(mah: Double) = if (designMah != null) mah / designMah in 0.4..1.2 else mah in 800.0..12_000.0
        val sessions = measured.filter(::plausible).takeLast(8)
        val instant = s.asReversed().asSequence()
            .filter { it.level in 50..99 && it.chargeUah > 0 }.take(300)
            .map { it.chargeUah / 1000.0 / it.level * 100 }.filter(::plausible).toList()
        val full = when {
            sessions.size >= 2 -> median(sessions)
            instant.isNotEmpty() -> median(instant)
            else -> sessions.firstOrNull()
        }
        val pct = if (full != null && designMah != null) min(100, (full / designMah * 100).roundToInt()) else null
        return when {
            official != null -> Health(official, full ?: designMah?.let { it * official / 100 }, designMah, Confidence.OFFICIAL, sessions.size)
            pct == null -> Health(null, full, designMah, Confidence.NONE, sessions.size)
            sessions.size >= 2 -> Health(pct, full, designMah, Confidence.GOOD, sessions.size)
            else -> Health(pct, full, designMah, Confidence.PRELIMINARY, sessions.size)
        }
    }

    fun habits(s: List<Sample>): Habits {
        var hot = 0L; var full = 0L; var deep = 0
        intervals(s) { a, b, dt ->
            if (a.temp >= 400) hot += dt
            if (!a.onBattery && a.level >= 100) full += dt
            if (a.level > 15 && b.level <= 15 && a.onBattery) deep++
        }
        val span = if (s.size < 2) 0 else s.last().ts - s.first().ts
        return Habits(hot, full, deep, max(1, (span / 86_400_000.0).roundToInt()))
    }

    /** Cicli equivalenti passati per la batteria nel periodo osservato. */
    fun cycles(s: List<Sample>): Double {
        var up = 0
        intervals(s) { a, b, _ -> if (!a.onBattery && b.level > a.level) up += b.level - a.level }
        return up / 100.0
    }

    /** Tempo a schermo acceso per giorno, spezzato a mezzanotte. */
    fun screenByDay(spans: List<LongRange>, now: Long, days: Int, tz: TimeZone = TimeZone.getDefault()): List<DayScreen> {
        val c = Calendar.getInstance(tz).apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            add(Calendar.DAY_OF_YEAR, 1 - days)
        }
        return List(days) {
            val a = c.timeInMillis
            c.add(Calendar.DAY_OF_YEAR, 1)
            val b = c.timeInMillis
            DayScreen(a, spans.sumOf { max(0L, min(it.last, b) - max(it.first, a)) })
        }
    }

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

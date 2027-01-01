package app.pila.data

import app.pila.core.Analyzer
import app.pila.core.Episode
import app.pila.core.Fmt
import app.pila.core.Net
import app.pila.core.Place
import app.pila.core.Sample
import app.pila.core.Story
import app.pila.core.Stretch
import app.pila.core.Use
import kotlin.math.max
import kotlin.math.min

/** Mette insieme letture, app e traffico di un tratto della curva. */
class Explainer(private val store: Store, private val usage: UsageReader) {

    fun explain(x: Stretch, fullMah: Double?): Story? {
        if (x.use == Use.CHARGE) return null
        val near = store.samples(x.start - DAY).takeWhile { it.ts <= x.end }
        val full = Episode.fullCounter(near)
        val e = Episode.of(near.filter { it.ts >= x.start }, x, fullMah, full) ?: return null
        val recount = full?.let { f -> Episode.recount(near.filter { it.ts >= x.start - 3_600_000 }, f) }
        val granted = usage.granted()
        val before = if (granted) usage.timeline(x.start - DAY, x.end) else null
        val service = before?.service.orEmpty().mapValues { (_, l) -> l.sumOf { max(0L, min(it.last, x.end) - max(it.first, x.start)) } }
            .filterValues { it >= 60_000 }.toList().sortedByDescending { it.second }
        val opened = before?.foreground?.lastOrNull { it.start < x.start && it.end > x.start - 30 * 60_000 }
        // Android somma il traffico a blocchi di due ore: più fine di così non si può.
        val from = x.start / BLOCK * BLOCK
        val to = min(System.currentTimeMillis(), (x.end / BLOCK + 1) * BLOCK)
        val traffic = if (granted) usage.traffic(from, to) else emptyList()

        val apps = if (x.use != Use.ON) emptyList() else before?.foreground.orEmpty().groupBy { it.pkg }
            .mapValues { (_, l) -> l.sumOf { max(0L, min(it.end, x.end) - max(it.start, x.start)) } }.filterValues { it >= 1000 }.toList().sortedByDescending { it.second }

        val (title, text) = when (e.kind) {
            Episode.Kind.USE -> "Il telefono era in uso" to (if (apps.isEmpty()) "Le app aperte sono in Consumi, Ore di schermo." else "Le app che avevi davanti, dalla più usata.")
            Episode.Kind.REST -> "Niente di strano" to "A schermo spento questo consumo rientra nella norma."
            Episode.Kind.REAL -> "Consumo vero" to "Il telefono ha lavorato a schermo spento: la corrente uscita spiega il calo."
            Episode.Kind.JUMP -> "Salto dell'indicatore" to (
                if (recount != null) "Alle ${Fmt.time(recount)} il telefono ha ricalcolato la carica al ribasso, e la percentuale è scesa per raggiungere il nuovo valore. Quasi niente di questo calo è consumo."
                else "La percentuale è scesa molto più della carica uscita, e il telefono non scaldava. Quasi niente di questo calo è consumo."
            )
            Episode.Kind.UNCLEAR -> "Causa non chiara" to "Le letture non bastano per dire se il consumo è vero o se è saltato l'indicatore."
        }
        val facts = buildList {
            apps.take(4).forEach { (pkg, ms) -> add(Triple(usage.label(pkg), if (ms < 10 * 60_000) Fmt.exact(ms) else Fmt.duration(ms), null)) }
            if (e.kind == Episode.Kind.JUMP && e.counted != null) add(Triple("Carica uscita davvero", "${Fmt.dec(e.counted)}%", "Secondo il contatore del telefono"))
            if (e.awake) e.watts?.let { add(Triple("Potenza media", "${Fmt.watts(it)} W", null)) }
            add(Triple("Temperatura", if (e.tempMax > e.tempFrom) "da ${Fmt.dec(e.tempFrom / 10.0)} a ${Fmt.dec(e.tempMax / 10.0)} °C" else "${Fmt.dec(e.tempFrom / 10.0)} °C", null))
            val nets = Analyzer.nets(near.filter { it.ts >= x.start }).groupBy { it.place }.mapValues { (_, l) -> l.sumOf { it.end - it.start } }.toList().sortedByDescending { it.second }.filter { it.second >= 60_000 }
            fun net(p: Place) = when (p) { Place.WIFI -> "Wi-Fi"; Place.WEAK -> "Dati, segnale scarso o assente"; Place.OFFLINE -> "Senza rete"; else -> "Dati mobili" }
            if (nets.size == 1) add(Triple("Rete", if (nets[0].first == Place.WEAK) "Dati, segnale scarso" else net(nets[0].first), null))
            else if (nets.isNotEmpty()) add(Triple("Rete", "Mista", nets.joinToString { "${net(it.first)} ${Fmt.duration(it.second)}" }))
            val saver = Analyzer.savers(near.filter { it.ts >= x.start }).sumOf { it.last - it.first }
            if (saver >= 60_000) add(Triple("Risparmio energetico", if (saver >= e.ms * .95) "Acceso" else "Acceso per ${Fmt.duration(saver)}", null))
            if (!e.screenOn) {
                add(Triple("Processore sveglio", "${Fmt.duration(e.awakeMs)} su ${Fmt.duration(e.ms)}", null))
                opened?.let { add(Triple("Ultima app aperta", usage.label(it.pkg), "Alle ${Fmt.time(it.start)}")) }
                if (service.isNotEmpty()) add(Triple("Attive in background", "${service.size} app", service.take(4).joinToString { "${usage.label(it.first)} ${Fmt.duration(it.second)}" }))
            }
            traffic.filter { it.second >= 5_000_000 }.take(3).takeIf { it.isNotEmpty() }?.let { l ->
                add(Triple("Traffico di rete", mb(traffic.sumOf { it.second }), "Dalle ${Fmt.time(from)} alle ${Fmt.time(to)}: " + l.joinToString { "${it.first} ${mb(it.second)}" }))
            }
        }
        return Story(title, text, facts, log(x, e, fullMah, service, granted))
    }

    /** Le ultime due scariche per intero: tratti, app coi loro watt, traffico, e la curva di tensione e contatore punto per punto. */
    fun discharges(fullMah: Double?): String {
        val all = store.samples(System.currentTimeMillis() - 8 * DAY)
        val runs = ArrayList<IntRange>()
        var i = 0
        while (i < all.size) {
            if (!all[i].onBattery) { i++; continue }
            var j = i
            while (j < all.lastIndex && all[j + 1].onBattery && !Analyzer.refilled(all[j], all[j + 1])) j++
            if (all[i].level - all[j].level >= 20) runs += i..j
            i = j + 1
        }
        // Quella in corso c'è sempre, anche se è appena cominciata.
        val now = all.lastIndex.takeIf { it >= 0 && all[it].onBattery && runs.lastOrNull()?.last != it }?.let { z -> (z downTo 1).firstOrNull { !all[it - 1].onBattery || Analyzer.refilled(all[it - 1], all[it]) }.let { a -> (a ?: 0)..z } }?.takeIf { it.first < it.last }
        val shown = listOfNotNull(now) + runs.takeLast(2).reversed()
        return "Pila, registro delle scariche. Capacità ${fullMah?.toInt()} mAh, contatore al 100% ${Episode.fullCounter(all.takeLast(2000))?.let { (it / 1000).toInt() }}\n\n" +
            shown.joinToString("\n\n") { discharge(all.subList(it.first, it.last + 1), fullMah) }.ifEmpty { "Nessuna scarica negli ultimi 8 giorni" } + if (usage.granted()) "\n\n" + compared(fullMah) else ""
    }

    /** Ogni app in background, con e senza di lei: da qui si vede subito se una pesa. */
    private fun compared(fullMah: Double?) = buildString {
        val now = System.currentTimeMillis(); val from = now - 7 * DAY
        appendLine("== App a schermo spento, 7 giorni: ore attiva, %/h attiva, ore chiusa, %/h chiusa a parità di orario e rete ==")
        Analyzer.suspects(store.samples(from), usage.timeline(from, now).service, fullMah).filter { it.offMs >= 10 * 60_000 }.forEach {
            appendLine("${it.pkg} ${Fmt.dec(it.offMs / 3.6e6)} ${it.rate?.let(Fmt::dec) ?: "-"} ${Fmt.dec(it.restMs / 3.6e6)} ${it.restRate?.let(Fmt::dec) ?: "-"}${if (it.guilty) " PESA" else ""}${if (usage.installed(it.pkg)) "" else " disinstallata"}")
        }
        appendLine("Usate di recente come servizio: " + usage.servicesSince(now - DAY).joinToString())
        (usage.latest ?: usage.precise())?.let { l -> appendLine("Conti di Android da ${l.since?.let(Fmt::dayTime)}, mAh e minuti sveglia: " + l.list.take(25).joinToString { "${it.label} ${it.mah.toInt()}${it.bgMah?.let { b -> " (${b.toInt()} in background)" }.orEmpty()} ${it.wakeMs / 60_000}" }); l.raw.forEach { appendLine(it.trim().take(700)) } } ?: appendLine("Conti di Android: non autorizzati")
    }

    private fun discharge(s: List<Sample>, fullMah: Double?) = buildString {
        val a = s.first(); val z = s.last()
        val d = Analyzer.drain(s, fullMah)
        appendLine("== ${Fmt.dayTime(a.ts)} - ${Fmt.dayTime(z.ts)}, ${a.level}% > ${z.level}% ==")
        appendLine("Acceso ${d.onMs / 60_000} min ${Fmt.dec(d.onPct)}%, spento ${d.offMs / 60_000} min ${Fmt.dec(d.offPct)}%, ricalcoli ${Fmt.dec(s.sumOf { it.slip })}%, vuoti ${s.count { it.gap }}")
        val full = Episode.fullCounter(s)
        full?.let { f -> Episode.recount(s, f) }?.let { appendLine("Contatore sceso di colpo: ${Fmt.timeSec(it)}") }
        appendLine("\nTratti: ora uso livelli %/h W contatore °C sveglio esito")
        Analyzer.stretches(s, emptyList(), fullMah).filter { it.end - it.start >= 3 * 60_000 || it.pct >= 1 }.forEach { x ->
            val e = Episode.of(Analyzer.slice(s, x.start, x.end), x, fullMah, full) ?: return@forEach
            appendLine("${Fmt.time(x.start)}-${Fmt.time(x.end)} ${x.use} ${x.fromLevel}>${x.toLevel} ${Fmt.dec(e.rate)} ${e.watts?.let(Fmt::dec2)} ${e.counted?.let(Fmt::dec)} ${e.tempFrom / 10}>${e.tempMax / 10} ${e.awakeMs / 60_000}/${e.ms / 60_000} ${e.kind}")
        }
        if (usage.granted()) {
            val line = usage.timeline(a.ts, z.ts)
            // I watt di un'app: la corrente letta mentre era davanti.
            val mwh = HashMap<String, Double>(); val ms = HashMap<String, Long>(); val pct = HashMap<String, Double>()
            for (k in 1 until s.size) {
                val p = s[k - 1]; val q = s[k]
                val dt = q.elapsed - p.elapsed
                if (!p.screenOn || q.gap || dt <= 0) continue
                val mid = (p.ts + q.ts) / 2
                val pkg = line.foreground.lastOrNull { mid in it.start..it.end }?.pkg ?: "nessuna"
                val w = (max(0, -p.currentMa).toDouble() * p.mv + max(0, -q.currentMa).toDouble() * q.mv) / 2e6
                mwh.merge(pkg, w * dt, Double::plus); ms.merge(pkg, dt, Long::plus); pct.merge(pkg, (p.level - q.level).toDouble(), Double::plus)
            }
            appendLine("\nApp a schermo: minuti punti W")
            ms.entries.filter { it.value >= 60_000 }.sortedByDescending { it.value }.take(20).forEach { (k, t) -> appendLine("$k ${t / 60_000} ${Fmt.dec(pct[k] ?: 0.0)} ${Fmt.dec2((mwh[k] ?: 0.0) / t)}") }
            appendLine("\nServizi in primo piano: " + line.service.mapValues { (_, l) -> l.sumOf { max(0L, min(it.last, z.ts) - max(it.first, a.ts)) } / 60_000 }.filterValues { it > 0 }.entries.sortedByDescending { it.value }.take(15).joinToString { "${it.key} ${it.value} min" })
            appendLine("Traffico: " + usage.traffic(a.ts, z.ts).filter { it.second >= 5_000_000 }.take(12).joinToString { "${it.first} ${mb(it.second)}" })
            appendLine("Spegnimenti e avvii: " + usage.events(a.ts, min(z.ts + 6 * 3_600_000, System.currentTimeMillis())).filter { "SPEGNIMENTO" in it || "AVVIO" in it }.joinToString())
        }
        appendLine("\nPunto per punto: ora livello schermo mA mV °C contatore luce rete, eco = risparmio energetico")
        var level = -1
        s.forEachIndexed { k, b ->
            // Sotto il 10% serve ogni lettura al minuto: è lì che si vede se la carica era finita davvero.
            if (b.level == level && !(b.level < 10 && k % 3 == 0) && k < s.size - 10) return@forEachIndexed
            level = b.level
            appendLine("${Fmt.timeSec(b.ts)} ${b.level} ${if (b.screenOn) "on" else "off"} ${b.currentMa} ${b.mv} ${b.temp / 10.0} ${b.chargeUah / 1000} ${b.brightness} ${b.net}${if (b.saver) " eco" else ""}${if (b.gap) " vuoto" else ""}")
        }
    }

    private fun mb(b: Long) = if (b >= 1_000_000_000) "${Fmt.dec(b / 1e9)} GB" else "${Fmt.dec(b / 1e6)} MB"

    private fun log(x: Stretch, e: Episode, fullMah: Double?, service: List<Pair<String, Long>>, granted: Boolean) = buildString {
        appendLine("Pila, registro di un tratto")
        appendLine("${Fmt.dayTime(x.start)} - ${Fmt.time(x.end)}, ${x.use}, ${x.fromLevel}% > ${x.toLevel}%, ${Fmt.dec(x.pct)}%, capacità ${fullMah?.toInt()} mAh")
        appendLine("Esito ${e.kind}: ${e.watts?.let(Fmt::dec2)} W, spiegato ${e.explained?.let(Fmt::dec2)}, contatore ${e.counted?.let(Fmt::dec2)} punti, sveglio ${e.awakeMs / 60_000} su ${e.ms / 60_000} min")
        val a = x.start - 30 * 60_000; val z = x.end + 20 * 60_000
        appendLine("\nora livello schermo mA mV °C contatore rete tacche sveglio%")
        val s = Analyzer.slice(store.samples(a), a, z)
        // Con troppe letture si tengono quelle in cui è cambiato qualcosa, e una ogni tanto.
        val every = s.size / 120 + 1
        var p: Sample? = null
        s.forEachIndexed { i, b ->
            val q = p
            if (i % every != 0 && q != null && q.level == b.level && q.screenOn == b.screenOn && q.net == b.net) return@forEachIndexed
            val up = if (q != null && b.elapsed > q.elapsed) (b.uptime - q.uptime) * 100 / (b.elapsed - q.elapsed) else null
            val net = when (b.net) { Net.WIFI -> "wifi"; Net.MOBILE -> "dati"; Net.OFFLINE -> "no"; else -> "?" }
            appendLine("${Fmt.timeSec(b.ts)} ${b.level} ${if (b.screenOn) "on" else if (b.dark) "auto" else "off"}${if (b.onBattery) "" else "+spina"} ${b.currentMa} ${b.mv} ${b.temp / 10.0} ${b.chargeUah / 1000} $net ${b.signal} ${up ?: "-"}${if (b.gap) " buco" else ""}")
            p = b
        }
        appendLine("\nDoze: " + store.doze(a).filter { it.ts in a..z }.joinToString { "${Fmt.timeSec(it.ts)}=${it.mode}" })
        if (!granted) { appendLine("Accesso ai dati di utilizzo non attivo"); return@buildString }
        appendLine("\nServizi in primo piano nel tratto: " + service.joinToString { "${it.first} ${it.second / 60_000} min" })
        appendLine("Servizi visti dall'inizio in poi: " + usage.servicesSince(x.start).joinToString())
        appendLine("\nTraffico a blocchi di 2 ore")
        var t = x.start / BLOCK * BLOCK - BLOCK
        while (t < min(z + BLOCK, System.currentTimeMillis())) {
            appendLine("${Fmt.time(t)}-${Fmt.time(t + BLOCK)}: " + usage.traffic(t, t + BLOCK).filter { it.second >= 500_000 }.take(8).joinToString { "${it.first} ${mb(it.second)}" })
            t += BLOCK
        }
        appendLine("\nEventi di Android")
        usage.events(a, z).let { l ->
            l.take(500).forEach(::appendLine)
            if (l.size > 500) appendLine("... altri ${l.size - 500}")
        }
    }

    private companion object { const val DAY = 86_400_000L; const val BLOCK = 2 * 3_600_000L }
}

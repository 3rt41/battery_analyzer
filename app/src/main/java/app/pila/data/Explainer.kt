package app.pila.data

import app.pila.core.Analyzer
import app.pila.core.Episode
import app.pila.core.Fmt
import app.pila.core.Net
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

        val (title, text) = when (e.kind) {
            Episode.Kind.USE -> "Il telefono era in uso" to "Le app aperte sono in Consumi, Ore di schermo."
            Episode.Kind.REST -> "Niente di strano" to "A schermo spento questo consumo rientra nella norma."
            Episode.Kind.REAL -> "Consumo vero" to "Il telefono ha lavorato a schermo spento: la corrente uscita spiega il calo."
            Episode.Kind.JUMP -> "Salto dell'indicatore" to (
                if (recount != null) "Alle ${Fmt.time(recount)} il telefono ha ricalcolato la carica al ribasso, e la percentuale è scesa per raggiungere il nuovo valore. Quasi niente di questo calo è consumo."
                else "La percentuale è scesa molto più della carica uscita, e il telefono non scaldava. Quasi niente di questo calo è consumo."
            )
            Episode.Kind.UNCLEAR -> "Causa non chiara" to "Le letture non bastano per dire se il consumo è vero o se è saltato l'indicatore."
        }
        val facts = buildList {
            if (e.kind == Episode.Kind.JUMP && e.counted != null) add(Triple("Carica uscita davvero", "${Fmt.dec(e.counted)}%", "Secondo il contatore del telefono"))
            if (e.awake) e.watts?.let { add(Triple("Potenza media", "${Fmt.watts(it)} W", null)) }
            add(Triple("Temperatura", if (e.tempMax > e.tempFrom) "da ${Fmt.dec(e.tempFrom / 10.0)} a ${Fmt.dec(e.tempMax / 10.0)} °C" else "${Fmt.dec(e.tempFrom / 10.0)} °C", null))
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
        appendLine("\nDoze: " + store.doze().filter { it.ts in a..z }.joinToString { "${Fmt.timeSec(it.ts)}=${it.mode}" })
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

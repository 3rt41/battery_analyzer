package app.pila.core

import kotlin.math.abs
import kotlin.math.min

/** Quanto manca al 100%: le ricariche passate danno la forma, i minuti appena trascorsi dicono se questa va più piano o più forte. */
object ChargeForecast {
    private const val RECENT = 10
    /** Un punto che impiega di più non è una ricarica lenta: il telefono stava usando quello che entrava. */
    private const val STALLED_POINT = 15 * 60_000.0

    /**
     * Collegato ma fermo: entra appena quello che il telefono consuma, come in auto con il navigatore, o la ricarica è in
     * pausa. Allora un tempo al 100% non ha senso. Vicino alla fine la corrente è bassa comunque, e non vale.
     */
    fun stalled(run: List<Sample>, fullMah: Double?): Boolean {
        val now = run.lastOrNull() ?: return false
        if (now.onBattery || now.level >= 95 || fullMah == null || now.elapsed - run.first().elapsed < 3 * 60_000) return false
        val flow = run.filter { now.elapsed - it.elapsed <= 5 * 60_000 }.map { it.currentMa }.sorted().let { it[it.size / 2] }
        // Se il livello sale davvero, la corrente letta non è credibile.
        val before = run.first { now.elapsed - it.elapsed <= 10 * 60_000 }
        return flow < fullMah * .05 && now.level - before.level <= 1
    }

    /** Millisecondi per passare da ogni livello al successivo, in una sola ricarica. */
    private fun steps(run: List<Sample>): Map<Int, Double> {
        val out = HashMap<Int, Double>()
        var at: Sample? = null
        var prev: Sample? = null
        for (b in run) {
            val p = prev
            if (p != null && (b.gap || b.level < p.level || b.elapsed <= p.elapsed)) at = null
            else if (p != null && b.level > p.level) {
                // Il primo livello è incompleto: si parte dal primo scatto.
                at?.let { a -> for (l in a.level until b.level) out[l] = (b.elapsed - a.elapsed).toDouble() / (b.level - a.level) }
                at = b
            }
            prev = b
        }
        return out
    }

    /** La durata tipica di ogni punto nelle ultime ricariche concluse. */
    fun typical(s: List<Sample>): Map<Int, Double> {
        val all = HashMap<Int, ArrayList<Double>>()
        var i = 0
        while (i < s.size) {
            if (s[i].onBattery) { i++; continue }
            var j = i
            while (j < s.lastIndex && !s[j + 1].onBattery) j++
            steps(s.subList(i, j + 1)).forEach { (l, ms) -> if (ms <= STALLED_POINT) all.getOrPut(l) { ArrayList() } += ms }
            i = j + 1
        }
        return all.mapValues { (_, v) -> v.takeLast(6).sorted().let { it[it.size / 2] } }
    }

    /** @param run la ricarica in corso, fino a questo momento. Null se non c'è abbastanza per dirlo. */
    fun toFull(typical: Map<Int, Double>, run: List<Sample>): Long? {
        val now = run.lastOrNull()?.takeIf { !it.onBattery && it.level < 100 } ?: return null
        val seen = steps(run).entries.filter { it.key in typical }.sortedBy { it.key }.takeLast(RECENT)
        if (seen.size < 3) return null
        val ratio = (seen.sumOf { it.value } / seen.sumOf { typical.getValue(it.key) }).coerceIn(.3, 5.0)
        var ms = 0.0
        for (l in now.level until 100) {
            val t = typical[l] ?: typical.keys.minByOrNull { abs(it - l) }?.takeIf { abs(it - l) <= 3 }?.let(typical::getValue) ?: return null
            // Una parte del livello attuale è già passata.
            val gone = if (l == now.level) now.elapsed - run.first { r -> r.level == l }.elapsed else 0L
            ms += t * ratio - min(gone.toDouble(), t * ratio * .9)
        }
        return ms.toLong()
    }

    /** Quanta corrente accetta di solito una batteria al litio a ogni livello, in capacità all'ora: piena fino a metà, poi sempre meno. */
    private fun accepts(level: Int) = when {
        level < 50 -> 4.0; level < 70 -> 2.5; level < 80 -> 1.6; level < 90 -> .9; level < 95 -> .5; else -> .27
    }

    /**
     * La stima senza ricariche passate, per esempio con una batteria appena cambiata: la velocità di adesso, che nel finale
     * cala come in ogni batteria al litio. Più grossolana, ma c'è dopo pochi secondi.
     * @param fullMah la capacità, per ricavare la velocità dalla corrente finché non sono scattati abbastanza punti
     */
    fun rough(run: List<Sample>, fullMah: Double?): Long? {
        val now = run.lastOrNull()?.takeIf { !it.onBattery && it.level < 100 } ?: return null
        val seen = steps(run).entries.sortedBy { it.key }.takeLast(4)
        val recent = run.filter { now.elapsed - it.elapsed <= 5 * 60_000 }
        // Un punto percentuale all'ora di capacità piena dura 36 secondi.
        val pace = if (seen.size >= 3) 36_000 * seen.size / seen.sumOf { it.value }
        else if (fullMah == null || now.elapsed - run.first().elapsed < 20_000) return null
        else recent.map { it.currentMa }.sorted().let { it[it.size / 2] } / fullMah
        if (pace < .02) return null
        // Se adesso entra più del previsto, anche il finale sarà più veloce.
        val more = maxOf(1.0, pace / accepts(now.level))
        val entered = run.first { it.level == now.level }.elapsed
        var ms = 0.0
        for (l in now.level until 100) {
            val t = 36_000 / min(pace, accepts(l) * more)
            ms += if (l == now.level) t - min((now.elapsed - entered).toDouble(), t * .9) else t
        }
        return ms.toLong()
    }
}

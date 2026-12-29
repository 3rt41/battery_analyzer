package app.pila.core

import kotlin.math.abs
import kotlin.math.min

/** Quanto manca al 100%: le ricariche passate danno la forma, i minuti appena trascorsi dicono se questa va più piano o più forte. */
object ChargeForecast {
    private const val RECENT = 10

    /** Millisecondi per passare da ogni livello al successivo, in una sola ricarica. */
    private fun steps(run: List<Sample>): Map<Int, Double> {
        val out = HashMap<Int, Double>()
        var at: Sample? = null
        var prev: Sample? = null
        for (b in run) {
            val p = prev
            if (p != null && (b.gap || b.level < p.level)) at = null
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
            steps(s.subList(i, j + 1)).forEach { (l, ms) -> all.getOrPut(l) { ArrayList() } += ms }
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
}

package app.pila.core

enum class CellLayout(val label: String) { AUTO("Automatica"), SINGLE("Una cella"), SERIES("Due in serie"), PARALLEL("Due in parallelo") }

/**
 * Per quanto moltiplicare le letture grezze per riferirle a tutta la batteria.
 *
 * Due celle da 2400 mAh in serie si vendono come "4800 mAh", ma sono attraversate dalla stessa corrente: chi misura
 * il circuito vede metà dei mAh. In parallelo le correnti si sommano già, e non c'è niente da correggere.
 */
data class CellScale(val current: Int = 1, val counter: Int = 1) {
    fun apply(s: Sample): Sample = if (current == 1 && counter == 1) s else s.copy(
        currentMa = s.currentMa * current,
        chargeUah = s.chargeUah * counter,
        // Tensione dell'intero pacco (circa 8 V): riportata alla singola cella, o i watt raddoppierebbero due volte.
        mv = if (current == 2 && s.mv > 5500) s.mv / 2 else s.mv,
    )
}

object Cells {
    /**
     * Il fattore che fa tornare i conti con la salita del livello. Il valore grezzo sta intorno a 0,4-0,5 se il telefono
     * misura una cella su due, a 0,8-1 se le misura tutte (la quota mancante è usura). Nel mezzo, o se la lettura è
     * assurda, resta la decisione precedente.
     */
    fun factor(rawRatio: Double?, before: Int): Int = when {
        rawRatio == null || rawRatio < 0.3 || rawRatio > 1.35 -> before
        rawRatio < 0.6 -> 2
        rawRatio > 0.67 -> 1
        else -> before
    }

    /**
     * I due fattori decisi insieme dalle ricariche lunghe: contatore e corrente non sono per forza riferiti allo stesso numero
     * di celle. Valgono se una sola combinazione dà una capacità possibile con le due misure d'accordo; se sono più d'una
     * si tiene [before], se è tra quelle.
     */
    fun decide(raw: List<CapacityMeasure>, designMah: Double, before: CellScale): CellScale? {
        val m = raw.filter { it.points > 0 && it.counterMah > 0 && it.currentMah > 0 }.takeLast(8)
        if (m.isEmpty()) return null
        fun middle(v: List<Double>) = v.sorted()[v.size / 2]
        val counter = middle(m.map { it.counterMah / it.points * 100 / designMah })
        val current = middle(m.map { it.currentMah / it.points * 100 / designMah })
        val fit = listOf(1, 2).flatMap { a -> listOf(1, 2).map { b -> CellScale(a, b) } }.filter { k ->
            val x = current * k.current
            val y = counter * k.counter
            x in 0.5..1.15 && y in 0.5..1.15 && kotlin.math.abs(x - y) / maxOf(x, y) <= 0.2
        }
        return fit.singleOrNull() ?: before.takeIf { it in fit }
    }
}

/** Una ricarica lunga vista da due misure indipendenti: contatore di carica e corrente sommata nel tempo. */
data class CapacityMeasure(val start: Long, val points: Int, val counterMah: Double, val currentMah: Double) {
    fun scaled(s: CellScale) = copy(counterMah = counterMah * s.counter, currentMah = currentMah * s.current)

    /** Capacità piena in mAh, null se le due misure si contraddicono o il risultato non è fisicamente sensato. */
    fun full(designMah: Double?): Double? {
        val a = counterMah / points * 100
        val b = currentMah / points * 100
        val v = when {
            a > 0 && b > 0 -> if (kotlin.math.abs(a - b) / maxOf(a, b) <= 0.2) (a + b) / 2 else return null
            else -> maxOf(a, b)
        }
        return v.takeIf { if (designMah != null) it / designMah in 0.5..1.15 else it in 800.0..12_000.0 }
    }
}

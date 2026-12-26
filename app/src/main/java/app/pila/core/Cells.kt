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
    /** Punti percentuali minimi di ricarica per fidarsi del confronto. */
    const val MIN_POINTS = 20

    /** Quota della capacità spiegata dalle letture grezze: circa 1 se riguardano tutta la batteria, 0,5 se una cella. */
    fun ratio(rawMah: Double, points: Int, designMah: Double): Double? =
        if (points < MIN_POINTS || rawMah <= 0) null else rawMah / (points / 100.0 * designMah)

    /**
     * Alcuni telefoni con celle in serie dichiarano già il totale: raddoppiare ancora darebbe il doppio del vero.
     * Tra le due soglie resta la decisione precedente.
     */
    fun alreadyTotal(ratio: Double?, before: Boolean): Boolean = when {
        ratio == null -> before
        ratio > 0.8 -> true
        ratio < 0.68 -> false
        else -> before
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

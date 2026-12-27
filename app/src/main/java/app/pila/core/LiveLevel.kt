package app.pila.core

import kotlin.math.max
import kotlin.math.min

/**
 * La percentuale con i decimali durante la ricarica. Android dà solo numeri interi: la parte dopo la virgola è la carica
 * entrata dall'ultimo scatto, divisa per quella che è servita per gli scatti precedenti.
 */
data class LiveLevel(val level: Int, val percent: Double, val perMinute: Double, val at: Long) {
    /** Tra una lettura e l'altra prosegue allo stesso ritmo, senza mai anticipare lo scatto successivo. */
    fun at(ts: Long): Double = min(level + .99, percent + perMinute * max(0, ts - at) / 60_000)

    /** Il numero da mostrare dopo [shown]: una nuova lettura può correggere il ritmo, ma non si torna mai indietro. */
    fun after(shown: Double, ts: Long): Double = max(shown, at(ts))

    companion object {
        private const val POINTS = 3
        private const val HOUR = DrainStats.HOUR

        /** @param s letture fino ad adesso, l'ultima è quella in corso. Null se non sta salendo o non si può dire. */
        fun of(s: List<Sample>, fullMah: Double?): LiveLevel? {
            val now = s.lastOrNull() ?: return null
            if (now.onBattery || now.level >= 100) return null
            var a = s.lastIndex
            while (a > 0 && !s[a].gap && !s[a - 1].onBattery && s[a - 1].elapsed <= s[a].elapsed) a--
            val c = s.subList(a, s.size)
            val flips = (1 until c.size).filter { c[it].level != c[it - 1].level }
            val last = flips.lastOrNull()
            if (last != null && c[last].level < c[last - 1].level) return null

            // Senza una corrente leggibile resta il tempo: gli scatti a ritmo costante.
            val sensor = c.all { it.currentMa > 0 }
            fun amount(from: Int, to: Int) = (from until to).sumOf { (if (sensor) c[it].currentMa.toDouble() else 1.0) * (c[it + 1].elapsed - c[it].elapsed) } / HOUR
            // Il primo scatto dopo l'attacco non conta: non si sa da che punto è partito.
            val first = flips.takeLast(POINTS + 1).firstOrNull()
            val gained = if (first != null && last != null) c[last].level - c[first].level else 0
            val perPoint = if (gained > 0) amount(first!!, last!!) / gained else if (sensor && fullMah != null) fullMah / 100 else return null
            if (perPoint <= 0) return null
            val part = amount(last ?: 0, c.lastIndex) / perPoint
            val perMinute = (if (sensor) now.currentMa.toDouble() else 1.0) / perPoint / 60
            return LiveLevel(now.level, now.level + part.coerceIn(0.0, .99), perMinute, now.ts)
        }
    }
}

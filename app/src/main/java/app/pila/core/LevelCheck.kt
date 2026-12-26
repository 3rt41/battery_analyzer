package app.pila.core

import kotlin.math.max

/**
 * La ricarica misurata senza fidarsi della corrente: solo dal ritmo a cui sale la percentuale.
 *
 * @param points punti percentuali interi osservati, da uno scatto all'altro
 * @param levelW potenza media che spiega quella salita
 * @param sensorW potenza media dichiarata dal telefono sullo stesso tratto
 * @param recentW come levelW, ma sugli ultimi punti
 * @param currentRatio mAh dichiarati dalla corrente / mAh attesi: circa 1 se i conti tornano, 0,5 se è metà
 * @param counterRatio lo stesso per il contatore di carica
 */
data class LevelCheck(
    val points: Int,
    val levelW: Double,
    val sensorW: Double,
    val recentW: Double,
    val peakW: Double,
    val currentRatio: Double?,
    val counterRatio: Double?,
) {
    val ready get() = points >= NEEDED
    /** Null finché non ci sono abbastanza punti. */
    val sensorOk: Boolean? get() = if (!ready) null else currentRatio != null && currentRatio in 0.65..1.35

    companion object {
        const val NEEDED = 8
        /** Oltre, il livello mostrato rallenta o corre rispetto alla carica vera. */
        private const val TOP = 90

        /** L'ultimo tratto continuo alla spina, in corso o concluso. */
        fun lastCharge(s: List<Sample>): List<Sample> {
            var end = s.lastIndex
            while (end >= 0 && s[end].onBattery) end--
            if (end < 0) return emptyList()
            var start = end
            while (start > 0 && !s[start - 1].onBattery && !s[start].gap && s[start].elapsed > s[start - 1].elapsed) start--
            return s.subList(start, end + 1)
        }

        fun of(charge: List<Sample>, fullMah: Double): LevelCheck? {
            // Solo gli istanti in cui il livello scatta: prima e dopo non si sa a che frazione di punto si è.
            val edges = (1 until charge.size).filter { charge[it].level > charge[it - 1].level && charge[it].level <= TOP }
            if (edges.size < 2) return null

            fun cell(s: Sample) = (if (s.mv > 5500) s.mv / 2 else s.mv) / 1000.0
            fun power(a: Int, b: Int): Double {
                val hours = (charge[b].elapsed - charge[a].elapsed) / DrainStats.HOUR
                val mah = (charge[b].level - charge[a].level) / 100.0 * fullMah
                return if (hours <= 0) 0.0 else mah / 1000 * (cell(charge[a]) + cell(charge[b])) / 2 / hours
            }

            val first = edges.first()
            val last = edges.last()
            val points = charge[last].level - charge[first].level
            val expected = points / 100.0 * fullMah
            var mah = 0.0; var wh = 0.0; var longest = 0L
            for (i in first until last) {
                val dt = charge[i + 1].elapsed - charge[i].elapsed
                longest = max(longest, dt)
                mah += max(0, charge[i].currentMa) * dt / DrainStats.HOUR
                wh += max(0.0, charge[i].watts) * dt / DrainStats.HOUR
            }
            val hours = (charge[last].elapsed - charge[first].elapsed) / DrainStats.HOUR

            // Un punto solo è troppo rumoroso: finestre di almeno 3 punti.
            var peak = 0.0
            var a = 0
            for (b in edges.indices) {
                while (a + 1 < b && charge[edges[b]].level - charge[edges[a + 1]].level >= 3) a++
                if (charge[edges[b]].level - charge[edges[a]].level >= 3) peak = max(peak, power(edges[a], edges[b]))
            }
            val from = edges.lastOrNull { charge[last].level - charge[it].level >= 3 } ?: first
            val counter = if (charge[first].chargeUah > 0) (charge[last].chargeUah - charge[first].chargeUah) / 1000.0 else 0.0
            return LevelCheck(
                points, power(first, last), if (hours > 0) wh / hours else 0.0, power(from, last), peak,
                (mah / expected).takeIf { mah > 0 && longest <= 4 * 60_000 }, (counter / expected).takeIf { counter > 0 },
            )
        }
    }
}

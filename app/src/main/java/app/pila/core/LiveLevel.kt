package app.pila.core

import kotlin.math.max
import kotlin.math.min

/**
 * La percentuale con i decimali. Android dà solo numeri interi: la parte dopo la virgola è la carica entrata o uscita
 * dall'ultimo scatto, divisa per quella che è servita per gli scatti precedenti.
 * @param perMinute positivo se sale, negativo se scende
 */
data class LiveLevel(val level: Int, val percent: Double, val perMinute: Double, val at: Long) {
    /** Tra una lettura e l'altra prosegue allo stesso ritmo, senza mai anticipare lo scatto successivo. */
    fun at(ts: Long): Double = if (level >= 100) 100.0 else (percent + perMinute * max(0, ts - at) / 60_000).coerceIn(level.toDouble(), level + .99)

    /** Il numero da mostrare dopo [shown]: una nuova lettura può correggere il ritmo, ma non si torna mai indietro. */
    fun after(shown: Double, ts: Long): Double = if (perMinute < 0) min(shown, at(ts)) else max(shown, at(ts))

    companion object {
        private const val POINTS = 3
        private const val HOUR = DrainStats.HOUR

        /** @param s letture fino ad adesso, l'ultima è quella in corso. Null solo senza letture. */
        fun of(s: List<Sample>, fullMah: Double?): LiveLevel? {
            val now = s.lastOrNull() ?: return null
            if (now.level >= 100) return LiveLevel(100, 100.0, 0.0, now.ts)
            return rise(s, fullMah) ?: fall(s, fullMah)
        }

        /** Senza altri indizi, il punto in cui è il contatore di carica. */
        private fun guess(x: Sample, fullMah: Double?): Double {
            val p = if (fullMah != null && fullMah > 0 && x.chargeUah > 0) x.chargeUah / 10.0 / fullMah else 0.0
            return p.coerceIn(x.level.toDouble(), x.level + .99)
        }

        /** A batteria, o attaccata a una presa che non riesce a farla salire. */
        private fun fall(s: List<Sample>, fullMah: Double?): LiveLevel {
            val now = s.last()
            var a = s.lastIndex
            while (a > 0 && !s[a].gap && s[a - 1].onBattery == now.onBattery && s[a - 1].level >= s[a].level && s[a - 1].elapsed <= s[a].elapsed) a--
            val c = s.subList(a, s.size)
            val flips = (1 until c.size).filter { c[it].level < c[it - 1].level }
            val last = flips.lastOrNull()
            // Appena scattata è in cima al nuovo punto; se non è ancora scattata si riparte da dov'era staccando il cavo.
            val from = last ?: 0
            val start = if (last != null) now.level + 1.0 else {
                val before = if (a > 0 && !s[a].gap && now.onBattery && !s[a - 1].onBattery) s.subList(0, a) else null
                if (before != null && before.last().level >= 100) 100.0
                else before?.let { rise(it, fullMah) }?.takeIf { it.level == now.level }?.percent ?: guess(c[0], fullMah)
            }
            // Il contatore somma anche mentre il telefono dorme; la corrente letta ogni tanto no.
            val counter = c.all { it.chargeUah > 0 } && c.first().chargeUah > c.last().chargeUah
            fun amount(x: Int, y: Int) = if (counter) (c[x].chargeUah - c[y].chargeUah) / 1000.0
                else (x until y).sumOf { max(0, -c[it].currentMa).toDouble() * (c[it + 1].elapsed - c[it].elapsed) } / HOUR
            val first = flips.takeLast(POINTS + 1).firstOrNull()
            val spent = if (first != null && last != null) c[first].level - c[last].level else 0
            val perPoint = (if (spent > 0) amount(first!!, last!!) / spent else 0.0).takeIf { it > 0 } ?: fullMah?.div(100)
            if (perPoint == null || perPoint <= 0) return LiveLevel(now.level, start.coerceIn(now.level.toDouble(), now.level + .99), 0.0, now.ts)
            val percent = (start - max(0.0, amount(from, c.lastIndex)) / perPoint).coerceIn(now.level.toDouble(), now.level + .99)
            return LiveLevel(now.level, percent, min(0, now.currentMa) / perPoint / 60, now.ts)
        }

        private fun rise(s: List<Sample>, fullMah: Double?): LiveLevel? {
            val now = s.last()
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

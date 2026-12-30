package app.pila.core

import kotlin.math.abs

/**
 * La curva continua dietro la percentuale intera. Il telefono dà solo numeri tondi, che disegnati fanno gradini: qui si passa
 * per i momenti in cui il numero scatta, gli unici in cui il livello è noto con precisione, e si uniscono senza spigoli.
 * Non si allontana mai più di un punto dalla lettura e non inventa salite o discese. Un crollo di più punti resta un crollo.
 */
class Smooth(samples: List<Sample>) {
    private class Run(val t: LongArray, val v: DoubleArray) {
        private val m = DoubleArray(t.size)

        init {
            val d = DoubleArray(maxOf(0, t.size - 1)) { (v[it + 1] - v[it]) / (t[it + 1] - t[it]) }
            for (i in m.indices) m[i] = when {
                d.isEmpty() -> 0.0
                i == 0 -> d.first()
                i == m.lastIndex -> d.last()
                // Media armonica: la curva resta monotona dove lo sono i punti (Fritsch-Carlson).
                d[i - 1] * d[i] <= 0 -> 0.0
                else -> 2 * d[i - 1] * d[i] / (d[i - 1] + d[i])
            }
        }

        fun at(ts: Long): Double {
            if (ts <= t.first()) return v.first()
            if (ts >= t.last()) return v.last()
            val k = t.binarySearch(ts).let { if (it >= 0) it else -it - 2 }
            val h = (t[k + 1] - t[k]).toDouble()
            val x = (ts - t[k]) / h
            val y = 1 - x
            return v[k] * (1 + 2 * x) * y * y + m[k] * h * x * y * y + v[k + 1] * x * x * (3 - 2 * x) - m[k + 1] * h * x * x * y
        }
    }

    private val runs = ArrayList<Run>()

    init {
        var i = 0
        while (i < samples.size) {
            var j = i + 1
            while (j < samples.size && !samples[j].gap) j++
            runs += run(samples.subList(i, j))
            i = j
        }
    }

    /** Il livello in quel momento; nei vuoti di misura, l'ultimo noto. */
    fun at(ts: Long): Double {
        val k = runs.binarySearchBy(ts) { it.t.first() }.let { if (it >= 0) it else -it - 2 }
        return runs.getOrNull(maxOf(0, k))?.at(ts) ?: 0.0
    }

    private fun run(s: List<Sample>): Run {
        val steps = (1 until s.size).filter { s[it].level != s[it - 1].level }
        val t = ArrayList<Long>(); val v = ArrayList<Double>(); val half = ArrayList<Boolean>()
        fun put(ts: Long, x: Double) { if (t.isEmpty() || ts > t.last()) { t += ts; v += x; half += x % 1 != 0.0 } }
        for ((n, i) in steps.withIndex()) {
            val a = s[i - 1].level; val b = s[i].level
            fun turns(o: Int?) = o != null && (s[o].level > s[o - 1].level) != (b > a)
            val back = turns(steps.getOrNull(n - 1)); val ahead = turns(steps.getOrNull(n + 1))
            // Un salto di più punti, o un'inversione: si tengono i valori letti, prima e dopo.
            if (abs(b - a) > 1 || back) put(s[i - 1].ts, a.toDouble())
            put(s[i].ts, if (abs(b - a) > 1 || ahead) b.toDouble() else (a + b) / 2.0)
        }
        // Lo scatto si vede solo alla lettura dopo, con un ritardo che cambia ogni volta e fa ondeggiare la curva: ogni punto
        // si avvicina alla linea tra i due vicini, di meno di mezzo punto, così l'ordine non cambia mai.
        val read = v.toList()
        repeat(4) {
            for (k in 1 until v.lastIndex) if (half[k] && abs(read[k + 1] - read[k]) <= 1 && abs(read[k] - read[k - 1]) <= 1) {
                val chord = v[k - 1] + (v[k + 1] - v[k - 1]) * (t[k] - t[k - 1]) / (t[k + 1] - t[k - 1])
                v[k] = ((v[k] + chord) / 2).coerceIn(read[k] - .4, read[k] + .4)
            }
        }
        // Gli estremi cadono a metà di un punto: si prosegue con la pendenza vicina, restando dentro la lettura.
        fun edge(ts: Long, level: Int, k: Int, o: Int): Double =
            if (t.size < 2) level.toDouble()
            else (v[k] + (v[o] - v[k]) / (t[o] - t[k]) * (ts - t[k])).coerceIn(level - .5, level + .5).coerceIn(0.0, 100.0)
        val first = s.first(); val last = s.last()
        val start = edge(first.ts, first.level, 0, 1); val end = edge(last.ts, last.level, t.lastIndex, t.lastIndex - 1)
        if (t.isEmpty() || t.first() > first.ts) { t.add(0, first.ts); v.add(0, start) }
        if (last.ts > t.last()) { t += last.ts; v += end }
        return Run(t.toLongArray(), v.toDoubleArray())
    }
}

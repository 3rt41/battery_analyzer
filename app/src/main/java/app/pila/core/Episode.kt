package app.pila.core

import kotlin.math.max

/** Cosa si può dire di un tratto a batteria dalle sole letture: serve a capire un calo che l'utente non si spiega. */
data class Episode(
    val ms: Long,
    /** Media della potenza dichiarata, null se il telefono non dà la corrente. */
    val watts: Double?,
    /** Quanta parte del calo è spiegata dalla corrente uscita: vicino a 1 il consumo è vero. */
    val explained: Double?,
    val tempFrom: Int,
    val tempMax: Int,
    /** Tempo in cui il processore era sveglio. */
    val awakeMs: Long,
    val pct: Double,
    val screenOn: Boolean,
) {
    enum class Kind { USE, REST, REAL, JUMP, UNCLEAR }

    val rate get() = pct / (max(1L, ms) / DrainStats.HOUR)

    val kind get() = when {
        screenOn -> Kind.USE
        ms < 10 * 60_000 || pct < 3 || rate < 3 -> Kind.REST
        explained != null && explained >= .6 -> Kind.REAL
        // Il telefono non scaldava e non usciva abbastanza corrente: è sceso il numero, non la carica.
        explained != null && explained < .35 && tempMax - tempFrom < 20 -> Kind.JUMP
        else -> Kind.UNCLEAR
    }

    companion object {
        /** @param s letture dall'inizio alla fine del tratto */
        fun of(s: List<Sample>, x: Stretch, fullMah: Double?): Episode? {
            if (s.size < 2) return null
            var mah = 0.0; var wh = 0.0; var ms = 0L; var read = 0L; var awake = 0L
            for (i in 1 until s.size) {
                val a = s[i - 1]; val b = s[i]
                val dt = b.elapsed - a.elapsed
                if (dt <= 0 || b.gap) continue
                ms += dt; awake += (b.uptime - a.uptime).coerceIn(0, dt)
                if (a.currentMa == 0 || b.currentMa == 0) continue
                val ma = (max(0, -a.currentMa) + max(0, -b.currentMa)) / 2.0
                read += dt; mah += ma * dt / DrainStats.HOUR; wh += ma * (a.mv + b.mv) / 2e6 * dt / DrainStats.HOUR
            }
            if (ms == 0L) return null
            val known = read >= ms * .7
            val lost = (x.fromLevel - x.toLevel) / 100.0 * (fullMah ?: 0.0)
            return Episode(
                ms, if (known) wh / (read / DrainStats.HOUR) else null, if (known && lost > 0) mah * ms / read / lost else null,
                s.first().temp, s.maxOf { it.temp }, awake, x.pct, x.use == Use.ON,
            )
        }
    }
}

/** Un episodio raccontato: una frase, pochi dati e il registro completo da copiare. */
data class Story(val title: String, val text: String, val facts: List<Triple<String, String, String?>>, val log: String)

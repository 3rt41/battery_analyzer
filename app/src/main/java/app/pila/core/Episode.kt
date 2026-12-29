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
    /** Punti persi secondo il contatore della carica, null se non è confrontabile. */
    val counted: Double? = null,
) {
    enum class Kind { USE, REST, REAL, JUMP, UNCLEAR }

    val rate get() = pct / (max(1L, ms) / DrainStats.HOUR)

    val awake get() = awakeMs * 2 >= ms

    private val calm get() = tempMax - tempFrom < 20

    val kind get() = when {
        screenOn -> Kind.USE
        ms < 10 * 60_000 || pct < 3 || rate < 3 -> Kind.REST
        // Il telefono non scaldava e il contatore è quasi fermo: è sceso il numero, non la carica.
        counted != null && counted < pct * .4 && calm && !awake -> Kind.JUMP
        counted != null && counted >= pct * .6 -> Kind.REAL
        // Mentre dorme la corrente si legge solo ai risvegli, quando è più alta: da sola non prova un consumo.
        awake && explained != null && explained >= .6 -> Kind.REAL
        explained != null && explained < .35 && calm -> Kind.JUMP
        else -> Kind.UNCLEAR
    }

    companion object {
        /** Quanto segna il contatore al 100%: non è per forza in mAh veri, ma basta per confrontarlo con la percentuale. */
        fun fullCounter(s: List<Sample>): Double? {
            val r = s.filter { it.level >= 20 && it.chargeUah > 0 }.map { it.chargeUah * 100.0 / it.level }.sorted()
            if (r.size < 10) return null
            val full = r[r.size / 2]
            // Un contatore fermo mentre la percentuale cambia non serve da confronto.
            val levels = s.maxOf { it.level } - s.minOf { it.level }
            val moved = s.filter { it.chargeUah > 0 }.let { l -> (l.maxOf { it.chargeUah } - l.minOf { it.chargeUah }) * 100 / full }
            return full.takeIf { levels < 10 || moved >= levels * .5 }
        }

        /** Quando il contatore è sceso di colpo, più in fretta di quanto una batteria possa scaricarsi. */
        fun recount(s: List<Sample>, full: Double): Long? {
            for (i in 1 until s.size) {
                val a = s[i - 1]; val b = s[i]
                val dt = b.elapsed - a.elapsed
                if (b.gap || dt <= 0 || a.chargeUah <= 0 || b.chargeUah <= 0) continue
                val pts = (a.chargeUah - b.chargeUah) * 100 / full
                if (pts >= 3 && pts / (dt / 60_000.0) >= 3) return b.ts
            }
            return null
        }

        /** @param s letture dall'inizio alla fine del tratto */
        fun of(s: List<Sample>, x: Stretch, fullMah: Double?, fullCounter: Double? = null): Episode? {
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
                if (fullCounter == null || s.first().chargeUah <= 0 || s.last().chargeUah <= 0) null else max(0.0, (s.first().chargeUah - s.last().chargeUah) * 100 / fullCounter),
            )
        }
    }
}

/** Un episodio raccontato: una frase, pochi dati e il registro completo da copiare. */
data class Story(val title: String, val text: String, val facts: List<Triple<String, String, String?>>, val log: String)

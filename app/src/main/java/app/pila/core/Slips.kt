package app.pila.core

/** I cali dovuti a un ricalcolo del telefono: restano nella curva, ma non sono consumo e non entrano nei conti. */
object Slips {
    /** Segna in [Sample.slip] la parte di ogni pausa a schermo spento che il contatore smentisce. */
    fun mark(s: List<Sample>, fullCounter: Double?): List<Sample> {
        if (fullCounter == null) return s
        var out: MutableList<Sample>? = null
        var i = 0
        while (i < s.lastIndex) {
            if (!s[i].onBattery || s[i].screenOn) { i++; continue }
            var j = i
            while (j < s.lastIndex && s[j].onBattery && !s[j].screenOn && !s[j + 1].gap) j++
            val drop = s[i].level - s[j].level
            if (drop >= 5) {
                val run = s.subList(i, j + 1)
                val x = Stretch(Use.OFF, s[i].ts, s[j].ts, s[i].level, s[j].level, drop.toDouble())
                val e = Episode.of(run, x, null, fullCounter)
                if (e?.kind == Episode.Kind.JUMP && e.counted != null) {
                    val o = out ?: s.toMutableList().also { out = it }
                    for (k in i + 1..j) o[k] = s[k].copy(slip = (s[k - 1].level - s[k].level) * (1 - e.counted / drop))
                }
            }
            i = maxOf(j, i + 1)
        }
        return out ?: s
    }
}

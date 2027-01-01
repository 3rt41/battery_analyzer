package app.pila.data

/** @param bgMah la parte usata in background, null se non si sa */
data class UidPower(val uid: Int, val mah: Double, val wakeMs: Long, val bgMah: Double? = null)

/** @param since da quando Android conta, in genere dall'ultima carica completa */
data class BatteryStats(val since: Long?, val uids: List<UidPower>)

/** Legge il formato "checkin" di `dumpsys batterystats -c`: versione,uid,categoria,sezione,campi... */
object BatteryStatsParser {
    fun parse(lines: Sequence<String>): BatteryStats {
        var since: Long? = null
        val mah = HashMap<Int, Double>()
        val wake = HashMap<Int, Long>()
        for (line in lines) {
            // Ci sono decine di migliaia di righe e ne servono poche: si scartano prima di spezzarle. "l" = dall'ultima carica completa
            if (",l,pwi,uid," !in line && ",l,awl," !in line && ",l,bt," !in line) continue
            val f = line.split(',')
            if (f.size < 6 || f[2] != "l") continue
            val uid = f[1].toIntOrNull() ?: continue
            when (f[3]) {
                "bt" -> since = f.getOrNull(9)?.toLongOrNull()?.takeIf { it > 0 }
                "pwi" -> if (f[4] == "uid") f[5].toDoubleOrNull()?.let { mah.merge(uid, it, Double::plus) }
                "awl" -> f[4].toLongOrNull()?.let { wake.merge(uid, it, Long::plus) }
            }
        }
        return BatteryStats(since, mah.map { (u, m) -> UidPower(u, m, wake[u] ?: 0) })
    }

    private val UID = Regex("""^\s*UID (?:u(\d+)a(\d+)|(\d+)): ([\d.]+)(.*?) \( (.*)""")
    private val STATE = Regex("""\b(fg|bg|fgs|cached): ([\d.]+)""")
    private val WAKELOCK = Regex("""\bwakelock=([\d.]+)""")

    /**
     * Legge `dumpsys batterystats --usage`: "UID u0a123: 185 fg: 20.1 bg: 160 fgs: 3 cached: 1 ( screen=.. cpu=.. )".
     * Android dà uno stato solo ad alcune voci; tra le altre, tenere sveglio il telefono è sempre background.
     * @return quanti mAh ogni app ha usato mentre non era sullo schermo. Vuoto se questo Android non lo distingue
     */
    fun background(lines: Sequence<String>): Map<Int, Double> {
        val out = HashMap<Int, Double>()
        var split = false
        for (line in lines) {
            val m = UID.find(line) ?: continue
            val (user, app, plain, _, states, parts) = m.destructured
            val uid = plain.toIntOrNull() ?: ((user.toIntOrNull() ?: continue) * 100_000 + 10_000 + (app.toIntOrNull() ?: continue))
            val s = STATE.findAll(states).associate { it.groupValues[1] to (it.groupValues[2].toDoubleOrNull() ?: 0.0) }
            if (s.isNotEmpty()) split = true
            out.merge(uid, s.filterKeys { it != "fg" }.values.sum() + (WAKELOCK.find(parts)?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0), Double::plus)
        }
        return if (split) out else emptyMap()
    }

    fun systemName(uid: Int): String = when (uid) {
        0 -> "Kernel di Android"
        1000 -> "Sistema Android"
        1001 -> "Telefono e rete mobile"
        1002 -> "Bluetooth"
        1013, 1041 -> "Audio e media"
        1027 -> "NFC"
        1010, 1073 -> "Wi-Fi"
        else -> "Servizi di sistema"
    }
}

package app.pila.data

data class UidPower(val uid: Int, val mah: Double, val wakeMs: Long)

/**
 * @param bgMah quanto ha usato mentre non era sullo schermo
 * @param cause la parte del telefono che pesa di più, oltre a display e processore, solo se conta davvero
 */
data class UidUse(val bgMah: Double, val cause: String?)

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
    private val PART = Regex("""\b([a-z_]+(?::[a-z]+)?)=([\d.]+)""")
    private val CAUSES = mapOf("camera" to "la fotocamera", "gnss" to "il GPS", "mobile_radio" to "la rete mobile", "wifi" to "il Wi-Fi", "flashlight" to "la torcia")

    /**
     * Legge `dumpsys batterystats --usage`: "UID u0a123: 185 fg: 20.1 bg: 160 fgs: 3 cached: 1 ( screen=.. cpu=.. )".
     * Android dà uno stato solo ad alcune voci; tra le altre, tenere sveglio il telefono è sempre background. La fotocamera invece
     * non lo è mai: senza un'app davanti Android la vieta, ma appena l'app si chiude gliela segna lo stesso in background.
     * Vuoto se questo Android non distingue il background.
     */
    fun usage(lines: Sequence<String>): Map<Int, UidUse> {
        val out = HashMap<Int, UidUse>()
        var split = false
        for (line in lines) {
            val m = UID.find(line) ?: continue
            val (user, app, plain, whole, states, rest) = m.destructured
            val uid = plain.toIntOrNull() ?: ((user.toIntOrNull() ?: continue) * 100_000 + 10_000 + (app.toIntOrNull() ?: continue))
            val s = STATE.findAll(states).associate { it.groupValues[1] to (it.groupValues[2].toDoubleOrNull() ?: 0.0) }
            if (s.isNotEmpty()) split = true
            val parts = PART.findAll(rest).associate { it.groupValues[1] to (it.groupValues[2].toDoubleOrNull() ?: 0.0) }
            fun part(k: String) = parts[k] ?: 0.0
            val bg = s.filterKeys { it != "fg" }.values.sum() + part("wakelock") - part("camera:bg") - part("camera:cached")
            val cause = CAUSES.keys.maxByOrNull(::part)?.takeIf { part(it) >= .3 * (whole.toDoubleOrNull() ?: 0.0) && part(it) >= 20 }
            out[uid] = UidUse(bg.coerceAtLeast(0.0), cause?.let(CAUSES::get))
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

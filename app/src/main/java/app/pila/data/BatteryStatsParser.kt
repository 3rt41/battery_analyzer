package app.pila.data

data class UidPower(val uid: Int, val mah: Double, val wakeMs: Long)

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

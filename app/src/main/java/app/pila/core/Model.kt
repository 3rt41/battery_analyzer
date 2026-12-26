package app.pila.core

/** Una lettura della batteria. Lo stato (schermo, spina) vale fino alla lettura successiva. */
data class Sample(
    val ts: Long,
    /** Tempo dall'avvio, deep sleep incluso / escluso: la differenza misura quanto il telefono dorme. */
    val elapsed: Long,
    val uptime: Long,
    val level: Int,
    /** Carica residua dal fuel gauge in µAh, 0 se il telefono non la espone. */
    val chargeUah: Long,
    /** mA, positivi in ingresso. */
    val currentMa: Int,
    val mv: Int,
    /** Decimi di grado. */
    val temp: Int,
    /** 0 = a batteria, altrimenti BatteryManager.BATTERY_PLUGGED_*. */
    val plugged: Int,
    val screenOn: Boolean,
    /** 0-100, -1 se sconosciuta. */
    val brightness: Int = -1,
    /** Tacche 0-4, -1 se sconosciuto. */
    val signal: Int = -1,
    /** Il monitoraggio era fermo prima di questa lettura: l'intervallo precedente non è affidabile. */
    val gap: Boolean = false,
) {
    val watts get() = currentMa / 1000.0 * mv / 1000.0
    val onBattery get() = plugged == 0
}

/** App in primo piano (o servizio attivo) tra due istanti. */
data class Span(val pkg: String, val start: Long, val end: Long)

data class DrainStats(
    val from: Long,
    val to: Long,
    val onMs: Long,
    val offMs: Long,
    val onPct: Double,
    val offPct: Double,
    val awakeOffMs: Long,
    val avgBrightness: Int?,
    val weakSignalShare: Double?,
    val maxTemp: Int,
) {
    val totalPct get() = onPct + offPct
    val totalMs get() = onMs + offMs
    val onRate get() = rate(onPct, onMs, MIN_ON)
    val offRate get() = rate(offPct, offMs, MIN_OFF)
    val mixedRate get() = if (totalMs < MIN_OFF || totalPct < 1) null else totalPct / (totalMs / HOUR)
    val awakeOffShare get() = if (offMs < HOUR) null else awakeOffMs.toDouble() / offMs

    private fun rate(pct: Double, ms: Long, min: Long) = if (ms < min) null else pct / (ms / HOUR)

    companion object {
        const val HOUR = 3_600_000.0
        const val MIN_ON = 10 * 60_000L
        const val MIN_OFF = 30 * 60_000L
    }
}

enum class Level { UNKNOWN, LOW, NORMAL, HIGH, SEVERE }

enum class Cause { AWAKE, SIGNAL, BRIGHTNESS, APP, BACKGROUND, HEAT, BASELINE }

data class Finding(val cause: Cause, val title: String, val detail: String, val pkg: String? = null)

data class Verdict(val overall: Level, val on: Level, val off: Level, val findings: List<Finding>)

data class AppDrain(val pkg: String, val label: String, val ms: Long, val pct: Double) {
    val rate get() = if (ms < 3 * 60_000) null else pct / (ms / DrainStats.HOUR)
}

/** Attività di un'app mentre non è a schermo. [mah] e [wakeMs] arrivano solo dalla modalità precisa. */
data class BackgroundUse(
    val pkg: String,
    val label: String,
    val serviceMs: Long = 0,
    val bytes: Long = 0,
    val mah: Double? = null,
    val wakeMs: Long = 0,
)

data class ChargeSession(
    val start: Long,
    val end: Long,
    val fromLevel: Int,
    val toLevel: Int,
    val avgW: Double,
    val maxW: Double,
    val maxTemp: Int,
    val plugged: Int,
    val addedMah: Double,
    val points: List<Pair<Long, Double>>,
    /** mAh entrati secondo la corrente misurata, fino al 100%. */
    val currentMah: Double = 0.0,
) {
    val durationMs get() = end - start
    /** Capacità piena dedotta da mAh entrati / punti percentuali saliti. */
    val capacityMah: Double? get() {
        val d = toLevel - fromLevel
        return if (d >= 25 && addedMah > 0) addedMah / d * 100 else null
    }
}

enum class Confidence { NONE, PRELIMINARY, GOOD, OFFICIAL }

data class Health(
    val percent: Int?,
    val fullMah: Double?,
    val designMah: Double?,
    val confidence: Confidence,
    val measures: Int = 0,
)

data class Habits(val hotMs: Long, val fullPluggedMs: Long, val deepDischarges: Int, val days: Int)

data class DayScreen(val dayStart: Long, val ms: Long)

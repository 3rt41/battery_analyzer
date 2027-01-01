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
    /** Una delle costanti di [Net]. */
    val net: Int = Net.UNKNOWN,
    /** Per Android il telefono è in uso, ma il suo display è spento: per esempio con Android Auto. [screenOn] è falso. */
    val dark: Boolean = false,
    /** Punti scesi dalla lettura precedente per un ricalcolo del telefono, non per consumo: vedi [Slips]. */
    val slip: Double = 0.0,
    /** Il risparmio energetico di Android era acceso. */
    val saver: Boolean = false,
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
) {
    val totalPct get() = onPct + offPct
    val totalMs get() = onMs + offMs
    val onRate get() = rate(onPct, onMs, MIN_ON)
    val offRate get() = rate(offPct, offMs, MIN_OFF)
    /** Abbastanza dati per un giudizio: su tempi brevi basta uno scatto del livello per falsare il ritmo. */
    val onReady get() = onMs >= JUDGE_ON
    val offReady get() = offMs >= JUDGE_OFF
    val mixedRate get() = if (totalMs < MIN_OFF || totalPct < 1) null else totalPct / (totalMs / HOUR)

    private fun rate(pct: Double, ms: Long, min: Long) = if (ms < min) null else pct / (ms / HOUR)

    companion object {
        const val HOUR = 3_600_000.0
        const val MIN_ON = 10 * 60_000L
        const val MIN_OFF = 30 * 60_000L
        const val JUDGE_ON = 30 * 60_000L
        const val JUDGE_OFF = 2 * 3_600_000L
    }
}

enum class Level { UNKNOWN, LOW, NORMAL, HIGH, SEVERE }

/** Giorni con consumo sopra la norma tra gli ultimi [DAYS]. */
data class History(val onDays: Int = 0, val offDays: Int = 0) {
    companion object {
        const val DAYS = 7
        const val REPEATED = 3
        const val DAY = 86_400_000L
    }
}

data class Verdict(val overall: Level, val on: Level, val off: Level)

data class AppDrain(val pkg: String, val label: String, val ms: Long, val pct: Double) {
    val rate get() = if (ms < 5 * 60_000 || (pct < 1 && ms < 15 * 60_000)) null else pct / (ms / DrainStats.HOUR)
}

/**
 * Quanto ha consumato un'app: sullo schermo, misurato, e in background, dai conti di Android. Solo con la modalità precisa.
 * @param pkg vuoto per le parti del sistema
 * @param mah quanto le attribuisce Android in tutto, e [pct] lo stesso in percentuale della batteria, null se non se ne sa la capacità
 * @param bgMah la parte di [mah] usata mentre non era sullo schermo, null se questo Android non la distingue
 * @param screenMs nello stesso periodo, il tempo con l'app sullo schermo, e [screenPct] quanto è sceso il telefono intanto, display compreso; null se non si sa
 */
data class AppEnergy(
    val pkg: String, val label: String, val mah: Double, val wakeMs: Long = 0,
    val pct: Double? = null, val screenMs: Long? = null, val screenPct: Double? = null, val bgMah: Double? = null,
    /** Cosa pesa di più oltre a display e processore: "la fotocamera", "il GPS". */
    val cause: String? = null,
) {
    /** In background. Senza la divisione di Android, ciò che supera quanto è sceso il telefono con l'app davanti. */
    val back: Double? get() = when {
        pct == null -> null
        bgMah != null -> if (mah > 0) pct * (bgMah / mah).coerceIn(0.0, 1.0) else 0.0
        else -> screenPct?.let { (pct - it).coerceAtLeast(0.0) }
    }

    /** Con l'app sullo schermo. */
    val front: Double? get() = screenPct ?: back?.let { pct!! - it }
    val total: Double? get() = front?.let { f -> f + back!! } ?: pct
}

/**
 * Un'app che consuma a schermo spento. [rate] è il ritmo mentre lavora, [restRate] quello alla stessa ora e con la stessa rete
 * quando non lavora: null se manca il confronto. [pct] e [wakeMs] arrivano dai conti di Android, nella modalità precisa.
 */
data class Suspect(
    val pkg: String, val label: String, val offMs: Long = 0, val rate: Double? = null, val restRate: Double? = null, val restMs: Long = 0,
    val pct: Double? = null, val wakeMs: Long = 0,
) {
    val extra get() = if (rate == null || restRate == null) 0.0 else rate - restRate
    /** Differenza netta, non spiegabile con gli arrotondamenti della percentuale. */
    val guilty get() = pct != null || extra >= 1 && rate!! >= restRate!! * 1.5 && extra * offMs / DrainStats.HOUR >= 3
}

/** Chi consuma a schermo spento: [guilty] con le prove, [maybe] solo perché era attiva mentre il consumo era alto. */
data class Hidden(val rate: Double?, val level: Level, val guilty: List<Suspect>, val maybe: List<Suspect>, val official: Boolean)

data class ChargeSession(
    val start: Long,
    val end: Long,
    val fromLevel: Int,
    val toLevel: Int,
    val maxW: Double,
    val addedMah: Double,
    val points: List<Pair<Long, Double>>,
    /** mAh entrati secondo la corrente misurata, fino al 100%. */
    val currentMah: Double = 0.0,
) {
    val durationMs get() = end - start
    val gained get() = toLevel - fromLevel
}

enum class Confidence { NONE, PRELIMINARY, GOOD, OFFICIAL }

data class Health(
    val percent: Int?,
    val fullMah: Double?,
    val designMah: Double?,
    val confidence: Confidence,
    val measures: Int = 0,
)

/**
 * @param ms acceso e in uso: i tratti [idle] non ci sono
 * @param spans quando lo schermo era acceso, uniti se la pausa è sotto il minuto
 * @param times gli orari contati di ogni app, al secondo: la loro somma è il suo tempo in [apps]
 * @param apps pacchetto e tempo a schermo, dal più lungo; vuoto se non si sa
 */
data class DayScreen(val dayStart: Long, val ms: Long, val spans: List<LongRange> = emptyList(), val apps: List<Pair<String, Long>> = emptyList(), val idle: List<LongRange> = emptyList(), val idlePct: Double? = null, val longest: List<LitStretch> = emptyList(), val times: Map<String, List<LongRange>> = emptyMap()) {
    val idleMs get() = idle.sumOf { it.last - it.first }
    /** Lo stesso giorno contato a app: il totale è la somma dei minuti di ognuna, niente di più. */
    fun byApp(minutes: List<Pair<String, Long>> = apps) = if (minutes.isEmpty()) this else copy(ms = minutes.sumOf { it.second }, apps = minutes)
    /** Attimi senza nessuna app davanti: blocco schermo, notifiche. */
    val noApp get() = maxOf(0L, ms - apps.sumOf { it.second })
}

/** Un tratto continuo a schermo acceso: l'app rimasta davanti più a lungo e la batteria usata, null se era alla spina. */
data class LitStretch(val at: LongRange, val pkg: String?, val pct: Double?) {
    val ms get() = at.last - at.first
}

/** Quanta carica entra tra due livelli, media di tutte le ricariche che li hanno attraversati per intero. */
data class Intake(val from: Int, val to: Int, val mah: Double, val watts: Double, val times: Int)

/** Tempo per salire dal [from]% al [to]%; [watts] è la potenza media in batteria in quel tratto, [mah] la carica entrata. */
data class ChargeStep(val from: Int, val to: Int, val ms: Long, val watts: Double? = null, val mah: Double? = null) {
    val perMinute get() = (to - from) / (ms / 60_000.0)
}

/** Una ricarica con i suoi tempi: [steps] si ferma a 20, 50 e 80%, [decades] a ogni decina. */
data class ChargeLog(val session: ChargeSession, val steps: List<ChargeStep>, val decades: List<ChargeStep>, val estimated: Boolean = false, val head: ChargeStep? = null, val tail: ChargeStep? = null) {
    // [head] e [tail]: i pezzi di decina prima e dopo quelle intere. Durante la ricarica [tail] è la decina in corso.
    // [estimated]: i watt vengono dalla salita del livello, perché la corrente dichiarata non torna o manca.
    /** Fino al livello raggiunto: il tempo passato attaccato al 100% non conta. */
    val total get() = ChargeStep(steps.first().from, steps.last().to, steps.sumOf { it.ms }, mah = if (steps.any { it.mah == null }) null else steps.sumOf { it.mah!! })
}

/** Android ha cambiato stato di doze: [mode] 0 = sveglio, 1 = leggero, 2 = profondo. [start] se è Pila a essere appena ripartita. */
data class DozeMark(val ts: Long, val mode: Int, val start: Boolean = false)

data class DozeSpan(val start: Long, val end: Long, val deep: Boolean)

/** Un riposo del telefono: più tratti di doze separati solo dalle brevi pause di manutenzione di Android. */
data class Rest(val start: Long, val end: Long, val deepMs: Long, val lightMs: Long, val pct: Double) {
    val ms get() = deepMs + lightMs
}

/** Tempo di processore usato da Pila in [ms] trascorsi in background. */
data class OwnCost(val cpuMs: Long, val ms: Long)

enum class Use { ON, OFF, CHARGE }

/** Un tratto della curva: quanto ha consumato (o caricato) il telefono in un solo periodo d'uso, di pausa o di ricarica. */
data class Stretch(
    val use: Use, val start: Long, val end: Long, val fromLevel: Int, val toLevel: Int, val pct: Double,
    /** Schermo acceso, senza le brevi pause che non spezzano il periodo. */
    val onMs: Long = 0,
    val dozeMs: Long = 0,
)

/** Quando lavoravano le app che per l'utente è normale che consumino: a schermo e a schermo spento. */
data class Busy(val on: List<LongRange> = emptyList(), val off: List<LongRange> = emptyList()) {
    operator fun plus(b: Busy) = Busy(on + b.on, off + b.off)
}

/** Da dove passano i dati. */
object Net {
    const val UNKNOWN = 0
    const val WIFI = 1
    const val MOBILE = 2
    const val OFFLINE = 3
}

/** Il display del telefono. */
object Screen {
    const val OFF = 0
    const val ON = 1
    /** Telefono attivo a display spento. */
    const val DARK = 2
}

enum class Place(val label: String) {
    ALL("In generale"), WIFI("Con Wi-Fi"), MOBILE("Con dati mobili"), OFFLINE("Senza rete dati"),
    GOOD("Segnale buono"), WEAK("Segnale scarso"), NONE("Segnale assente"),
}

/** Consumo medio in una situazione, su tutto lo storico. */
data class NetSpan(val place: Place, val start: Long, val end: Long)

data class Situation(val place: Place, val onMs: Long, val onPct: Double, val offMs: Long, val offPct: Double) {
    /** Null finché il tempo passato così è troppo poco per una media. */
    val onRate get() = if (onMs < DrainStats.JUDGE_ON) null else maxOf(0.0, onPct) / (onMs / DrainStats.HOUR)
    val offRate get() = if (offMs < DrainStats.JUDGE_OFF) null else maxOf(0.0, offPct) / (offMs / DrainStats.HOUR)
}

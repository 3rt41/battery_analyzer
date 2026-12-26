package app.pila.core

import kotlin.math.max
import kotlin.math.roundToInt

/** Cosa deve parlare il caricatore perché il telefono raggiunga il suo massimo. */
enum class Protocol { PD, PPS, PPS_21V, SUPERVOOC, HYPERCHARGE, TURBOPOWER, HONOR, FLASHCHARGE, UNKNOWN }

data class PhoneSpec(val name: String, val maxW: Int, val protocol: Protocol, val designMah: Int? = null, val series: Boolean = false, val year: Int? = null) {
    /** Le ricariche proprietarie da 65 W in su usano di norma due celle in serie, e il telefono può riferirne una sola. */
    val maybeDualCell get() = maxW >= 65 && protocol !in setOf(Protocol.PD, Protocol.PPS, Protocol.PPS_21V)
}

data class ChargerAdvice(val charger: String, val cable: String, val note: String?)

enum class Fit { FULL, BELOW, CHARGER_OK, CANT_TELL, WIRELESS }

data class FitReport(val fit: Fit, val title: String, val detail: String)

/**
 * Potenza massima via cavo per modello, versioni europee. Android non la comunica, quindi serve una tabella:
 * chi non c'è resta sconosciuto (e si imposta a mano), mai indovinato da un nome simile.
 */
object Phones {
    private val byCode = LinkedHashMap<String, PhoneSpec>()
    private val byName = HashMap<String, PhoneSpec>()

    private fun codes(p: Protocol, vararg rows: Triple<String, String, Int>) = rows.forEach { (codes, name, w) ->
        codes.split(' ').forEach { byCode[it] = PhoneSpec(name, w, p) }
    }

    private fun names(p: Protocol, brand: String, text: String) = text.split(',').forEach { row ->
        val (n, w) = row.trim().split('=')
        byName[key("$brand $n")] = PhoneSpec("$brand $n".trim(), w.toInt(), p)
    }

    init {
        codes(
            Protocol.PPS,
            Triple("SM-S942", "Galaxy S26", 25), Triple("SM-S947", "Galaxy S26+", 45), Triple("SM-S948", "Galaxy S26 Ultra", 60),
            Triple("SM-S931", "Galaxy S25", 25), Triple("SM-S936", "Galaxy S25+", 45), Triple("SM-S938", "Galaxy S25 Ultra", 45),
            Triple("SM-S937", "Galaxy S25 Edge", 25), Triple("SM-S731", "Galaxy S25 FE", 45),
            Triple("SM-S921", "Galaxy S24", 25), Triple("SM-S926", "Galaxy S24+", 45), Triple("SM-S928", "Galaxy S24 Ultra", 45),
            Triple("SM-S721", "Galaxy S24 FE", 25),
            Triple("SM-S911", "Galaxy S23", 25), Triple("SM-S916", "Galaxy S23+", 45), Triple("SM-S918", "Galaxy S23 Ultra", 45),
            Triple("SM-S711", "Galaxy S23 FE", 25),
            Triple("SM-S901", "Galaxy S22", 25), Triple("SM-S906", "Galaxy S22+", 45), Triple("SM-S908", "Galaxy S22 Ultra", 45),
            Triple("SM-G991", "Galaxy S21", 25), Triple("SM-G996", "Galaxy S21+", 25), Triple("SM-G998", "Galaxy S21 Ultra", 25),
            Triple("SM-G990", "Galaxy S21 FE", 25),
            Triple("SM-G980 SM-G981", "Galaxy S20", 25), Triple("SM-G985 SM-G986", "Galaxy S20+", 25),
            Triple("SM-G988", "Galaxy S20 Ultra", 45), Triple("SM-G780 SM-G781", "Galaxy S20 FE", 25),
            Triple("SM-N980 SM-N981", "Galaxy Note20", 25), Triple("SM-N985 SM-N986", "Galaxy Note20 Ultra", 25),
            Triple("SM-F966", "Galaxy Z Fold7", 25), Triple("SM-F956", "Galaxy Z Fold6", 25), Triple("SM-F946", "Galaxy Z Fold5", 25),
            Triple("SM-F936", "Galaxy Z Fold4", 25), Triple("SM-F926", "Galaxy Z Fold3", 25),
            Triple("SM-F766", "Galaxy Z Flip7", 25), Triple("SM-F761", "Galaxy Z Flip7 FE", 25), Triple("SM-F741", "Galaxy Z Flip6", 25),
            Triple("SM-F731", "Galaxy Z Flip5", 25), Triple("SM-F721", "Galaxy Z Flip4", 25), Triple("SM-F711", "Galaxy Z Flip3", 15),
            Triple("SM-A566", "Galaxy A56", 45), Triple("SM-A366", "Galaxy A36", 45), Triple("SM-A266", "Galaxy A26", 25),
            Triple("SM-A556", "Galaxy A55", 25), Triple("SM-A356", "Galaxy A35", 25), Triple("SM-A256", "Galaxy A25", 25),
            Triple("SM-A546", "Galaxy A54", 25), Triple("SM-A346", "Galaxy A34", 25), Triple("SM-A536", "Galaxy A53", 25),
            Triple("SM-A336", "Galaxy A33", 25), Triple("SM-A525 SM-A526", "Galaxy A52", 25), Triple("SM-A528", "Galaxy A52s", 25),
            Triple("SM-A725", "Galaxy A72", 25), Triple("SM-A715", "Galaxy A71", 25), Triple("SM-A515", "Galaxy A51", 15),
            Triple("SM-A175 SM-A176", "Galaxy A17", 25), Triple("SM-A165 SM-A166", "Galaxy A16", 25),
            Triple("SM-A155 SM-A156", "Galaxy A15", 25), Triple("SM-A145 SM-A146", "Galaxy A14", 15),
            Triple("A065", "Nothing Phone (2)", 45), Triple("A063", "Nothing Phone (1)", 33), Triple("A142", "Nothing Phone (2a)", 45),
            Triple("A142P", "Nothing Phone (2a) Plus", 50), Triple("A024", "Nothing Phone (3)", 65),
            Triple("A059", "Nothing Phone (3a)", 50), Triple("A059P", "Nothing Phone (3a) Pro", 50),
            Triple("A015", "CMF Phone 1", 33), Triple("A001", "CMF Phone 2 Pro", 33), Triple("FP5", "Fairphone 5", 30),
        )
        codes(
            Protocol.PD,
            Triple("XQ-EC", "Xperia 1 VI", 30), Triple("XQ-DQ", "Xperia 1 V", 30), Triple("XQ-CT", "Xperia 1 IV", 30), Triple("XQ-DE", "Xperia 5 V", 30),
        )
        codes(Protocol.SUPERVOOC, Triple("CPH2449", "OnePlus 11", 100), Triple("CPH2581", "OnePlus 12", 100), Triple("CPH2653", "OnePlus 13", 100))
        // Verificati sulle schede tecniche OPPO.
        byCode["CPH2307"] = PhoneSpec("OPPO Find X5", 80, Protocol.SUPERVOOC, 4800, true, 2022)
        byCode["CPH2305"] = PhoneSpec("OPPO Find X5 Pro", 80, Protocol.SUPERVOOC, 5000, true, 2022)
        byCode["CPH2371"] = PhoneSpec("OPPO Find X5 Lite", 65, Protocol.SUPERVOOC, 4500, true, 2022)
        for (c in listOf("CPH2307", "CPH2305", "CPH2371")) byCode.getValue(c).let { byName[key(it.name)] = it }
        names(
            Protocol.PPS, "Pixel",
            "6=21,6 Pro=23,6a=18,7=21,7 Pro=23,7a=18,8=27,8 Pro=30,8a=18,Fold=21,9=27,9 Pro=27,9 Pro XL=37,9 Pro Fold=21,9a=23," +
                "10=30,10 Pro=30,10 Pro Fold=30,11=30,11 Pro=30,11 Pro Fold=30",
        )
        names(Protocol.PPS_21V, "Pixel", "10 Pro XL=45,11 Pro XL=45")
        names(
            Protocol.HYPERCHARGE, "Xiaomi",
            "11T=67,11T Pro=120,11 Lite 5G NE=33,12=67,12 Pro=120,12X=67,12T=120,12T Pro=120,12 Lite=67,13=67,13 Pro=120,13 Ultra=90," +
                "13T=67,13T Pro=120,13 Lite=67,14=90,14 Ultra=90,14T=67,14T Pro=120,15=90,15 Ultra=90,15T=67,15T Pro=90,17=100,17 Ultra=90",
        )
        names(
            Protocol.HYPERCHARGE, "Redmi Note",
            "10 Pro=33,11=33,11 Pro=67,11 Pro+=120,12=33,12 Pro=67,12 Pro+=120,13=33,13 Pro=67,13 Pro+=120,14=33,14 5G=45,14 Pro=45,14 Pro+=120,15 Pro+=100",
        )
        names(
            Protocol.HYPERCHARGE, "POCO",
            "F3=33,F4=67,F4 GT=120,F5=67,F5 Pro=67,F6=90,F6 Pro=120,F7=90,F7 Pro=90,F7 Ultra=120,X3 Pro=33,X4 Pro=67,X5=33,X5 Pro=67,X6=67,X6 Pro=67,X7=45,X7 Pro=90",
        )
        names(
            Protocol.SUPERVOOC, "OnePlus",
            "8T=65,9=65,9 Pro=65,10 Pro=80,10T=150,11=100,12=100,12R=100,13=100,13R=80,15=120,Nord 2=65,Nord 3=80,Nord 4=100,Nord 5=80," +
                "Nord CE 3 Lite=67,Nord CE4=100,Nord CE4 Lite=80,Nord CE5=80",
        )
        names(Protocol.SUPERVOOC, "OPPO", "Find X3 Pro=65,Find X8=80,Find X8 Pro=80,Reno10=67,Reno11=67,Reno12=80,Reno13=80")
        names(Protocol.SUPERVOOC, "realme", "GT 2 Pro=65,GT3=240,GT 6=120,GT 7 Pro=120,11 Pro+=100,12 Pro+=67,13 Pro+=80")
        names(
            Protocol.TURBOPOWER, "motorola",
            "edge 30=33,edge 30 pro=68,edge 30 ultra=125,edge 30 neo=68,edge 30 fusion=68,edge 40=68,edge 40 pro=125,edge 40 neo=68,edge 50=68," +
                "edge 50 pro=125,edge 50 ultra=125,edge 50 fusion=68,edge 50 neo=68,edge 60=68,edge 60 pro=90,edge 60 fusion=68," +
                "razr 40=30,razr 40 ultra=30,razr 50=30,razr 50 ultra=45,razr 60=30,razr 60 ultra=68",
        )
        names(Protocol.HONOR, "HONOR", "90=66,200=100,200 Pro=100,400=66,400 Pro=100,Magic5 Pro=66,Magic6 Pro=80,Magic7 Pro=100")
        names(Protocol.FLASHCHARGE, "vivo", "X100 Pro=100,X200=90,X200 Pro=90,X300 Pro=90")
    }

    private fun key(s: String) = s.lowercase().replace("google ", "").replace(Regex("[^a-z0-9+()]"), "")

    /** [names]: modello, nome commerciale e nome del dispositivo, in ordine di affidabilità. */
    fun find(brand: String, names: List<String>): PhoneSpec? {
        for (n in names) {
            val code = n.trim()
            byCode[code]?.let { return it }
            // I codici Samsung e Sony finiscono con la variante regionale: SM-S928B, XQ-EC54.
            if (code.startsWith("SM-") && code.length >= 7) byCode[code.take(7)]?.let { return it }
            if (code.startsWith("XQ-") && code.length >= 5) byCode[code.take(5)]?.let { return it }
            val plain = code.replace(Regex("(?i)\\s+[45]g$"), "")
            for (c in listOf(code, "$brand $code", plain, "$brand $plain")) byName[key(c)]?.let { return it }
        }
        return null
    }
}

object ChargeAdvisor {
    /** Tra la spina e la batteria si perde circa il 15%: 45 W dichiarati diventano al meglio 38 misurati. */
    private const val EFFICIENCY = 0.85
    private const val WIRELESS = 4
    private val SIZES = intArrayOf(20, 25, 30, 45, 65, 100, 140)

    fun share(watts: Double, spec: PhoneSpec) = (watts / (spec.maxW * EFFICIENCY)).coerceIn(0.0, 1.0)

    /**
     * @param peak watt massimi misurati nella ricarica
     * @param offered watt negoziati col caricatore secondo il sistema, null se il telefono non li espone
     * @param now vero se la ricarica è in corso
     */
    fun judge(spec: PhoneSpec, peak: Double, fromLevel: Int, temp: Int, plugged: Int, offered: Double?, now: Boolean): FitReport {
        val used = "${Fmt.watts(peak)} W di picco"
        val pct = (share(peak, spec) * 100).roundToInt()
        return when {
            plugged == WIRELESS -> FitReport(Fit.WIRELESS, "Col cavo va più veloce", "In wireless la velocità è limitata: via cavo il telefono accetta fino a ${spec.maxW} W")
            pct >= 75 -> FitReport(Fit.FULL, "Al massimo del telefono", "$used: caricatore e cavo sono quelli giusti")
            offered != null && offered >= spec.maxW * 0.9 ->
                FitReport(Fit.CHARGER_OK, "Il caricatore è adatto", "Offre ${offered.roundToInt()} W: è il telefono a rallentare, per livello di carica o temperatura")
            temp >= 400 -> FitReport(Fit.CANT_TELL, "Rallentata dal calore", "A ${Fmt.dec(temp / 10.0)} °C il telefono limita la potenza da solo")
            fromLevel > 50 -> FitReport(
                Fit.CANT_TELL, "Non ancora valutabile",
                "Partendo dal $fromLevel% il telefono rallenta da solo. Per una prova valida ricarica da sotto il 50%",
            )
            else -> FitReport(
                Fit.BELOW, if (now) "Può andare più veloce" else "Poteva andare più veloce",
                "$used, circa il $pct% di quanto il telefono può accettare",
            )
        }
    }

    fun advice(spec: PhoneSpec): ChargerAdvice {
        val w = SIZES.firstOrNull { it >= spec.maxW } ?: spec.maxW
        val cable = if (w > 60 || spec.maxW >= 45) "USB-C da 5 A (100 W)" else "USB-C da 3 A"
        fun own(name: String) = ChargerAdvice(
            "$name da ${spec.maxW} W", "Quello originale in dotazione",
            "È uno standard proprietario: con un normale caricatore USB-C la velocità resta molto più bassa",
        )
        return when (spec.protocol) {
            Protocol.PD -> ChargerAdvice("USB-C PD da $w W", cable, null)
            Protocol.PPS -> ChargerAdvice("USB-C PD con PPS da $w W", cable, "Uno più potente va bene, ma senza PPS il telefono non raggiunge il massimo")
            Protocol.PPS_21V -> ChargerAdvice(
                "USB-C PD con PPS a 21 V, da $w W", cable,
                "Controlla che tra le uscite PPS ci siano 20 o 21 V: molti caricatori si fermano a 11 V, anche se più potenti",
            )
            Protocol.SUPERVOOC -> own("SUPERVOOC")
            Protocol.HYPERCHARGE -> own("Xiaomi HyperCharge")
            Protocol.TURBOPOWER -> own("Motorola TurboPower")
            Protocol.HONOR -> own("HONOR SuperCharge")
            Protocol.FLASHCHARGE -> own("vivo FlashCharge")
            Protocol.UNKNOWN -> ChargerAdvice(
                "Da almeno ${max(spec.maxW, 1)} W, della marca del telefono", "Quello originale, o USB-C da 5 A",
                "Per i caricatori di altre marche verifica che supportino lo standard del telefono",
            )
        }
    }
}

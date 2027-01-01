package app.pila.core

/** @param series due celle in serie: il telefono può riferirne una sola */
data class PhoneSpec(val name: String, val designMah: Int, val series: Boolean)

/** I telefoni di cui si conosce la batteria, dalle schede tecniche. Chi non c'è si imposta a mano, mai indovinato da un nome simile. */
object Phones {
    private val byCode = mapOf(
        "CPH2307" to PhoneSpec("OPPO Find X5", 4800, true),
        "CPH2305" to PhoneSpec("OPPO Find X5 Pro", 5000, true),
        "CPH2371" to PhoneSpec("OPPO Find X5 Lite", 4500, true),
    )
    private val byName = byCode.values.associateBy { key(it.name) }

    private fun key(s: String) = s.lowercase().replace(Regex("[^a-z0-9+()]"), "")

    /** [names]: modello, nome commerciale e nome del dispositivo, in ordine di affidabilità. */
    fun find(brand: String, names: List<String>): PhoneSpec? = names.firstNotNullOfOrNull { n ->
        val code = n.trim()
        val plain = code.replace(Regex("(?i)\\s+[45]g$"), "")
        byCode[code] ?: listOf(plain, "$brand $plain").firstNotNullOfOrNull { byName[key(it)] }
    }
}

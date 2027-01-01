package app.pila.data

import android.content.Context
import androidx.core.content.edit
import app.pila.core.CellLayout

class Prefs(context: Context) {
    private val p = context.getSharedPreferences("pila", Context.MODE_PRIVATE)

    /** 0 = avviso spento, altrimenti la percentuale. */
    var chargeLimit: Int
        get() = p.getInt("chargeLimit", 0)
        set(v) = p.edit { putInt("chargeLimit", v) }
    var heatAlert: Boolean
        get() = p.getBoolean("heatAlert", true)
        set(v) = p.edit { putBoolean("heatAlert", v) }
    var drainAlert: Boolean
        get() = p.getBoolean("drainAlert", true)
        set(v) = p.edit { putBoolean("drainAlert", v) }

    /** Capacità di fabbrica inserita a mano, 0 = automatica. */
    var designMah: Int
        get() = p.getInt("designMah", 0)
        set(v) = p.edit { putInt("designMah", v) }

    /** Com'è fatta la batteria, scelto dall'utente o automatico. */
    var cells: CellLayout
        get() = CellLayout.entries.firstOrNull { it.name == p.getString("cells", null) } ?: CellLayout.AUTO
        set(v) = p.edit {
            putString("cells", v.name)
            // Le conclusioni tratte con l'impostazione precedente non valgono più.
            remove("currentFactor"); remove("counterFactor")
        }

    /** Fattori ricavati dalle ricariche vere, 0 = non ancora verificati: vincono sull'impostazione delle celle. */
    var currentFactor: Int
        get() = p.getInt("currentFactor", 0)
        set(v) = p.edit { putInt("currentFactor", v) }
    var counterFactor: Int
        get() = p.getInt("counterFactor", 0)
        set(v) = p.edit { putInt("counterFactor", v) }

    /** Rimasto dalla 1.1, serve solo a riportare grezze le letture salvate allora. */
    val oldDoubled get() = p.getBoolean("dualCell", false)

    /** Vero quando si è vista una corrente possibile solo se espressa in µA, come da specifica. */
    var microAmps: Boolean
        get() = p.getBoolean("microAmps", false)
        set(v) = p.edit { putBoolean("microAmps", v) }

    /** App per cui consumare è normale, scelte dall'utente. */
    var normal: Set<String>
        get() = p.getStringSet("normal", null)?.toSet() ?: emptySet()
        set(v) = p.edit { putStringSet("normal", v) }

    /** Tratti a schermo acceso senza nessuna app davanti. */
    var idle: List<LongRange>
        get() = p.getString("idle", null).orEmpty().split(',').mapNotNull { x -> x.split('-').mapNotNull(String::toLongOrNull).takeIf { it.size == 2 }?.let { it[0]..it[1] } }
        set(v) = p.edit { putString("idle", v.joinToString(",") { "${it.first}-${it.last}" }) }

    /** I minuti a schermo di ogni app nei giorni conclusi: inizio del giorno, poi pacchetto e millisecondi. */
    var appDays: Map<Long, List<Pair<String, Long>>>
        get() = p.getString("appDays", null).orEmpty().lines().mapNotNull { l ->
            val x = l.split(' ')
            val day = x[0].toLongOrNull() ?: return@mapNotNull null
            day to x.drop(1).mapNotNull { a -> a.substringAfter('=').toLongOrNull()?.let { a.substringBefore('=') to it } }
        }.toMap()
        set(v) = p.edit { putString("appDays", v.entries.joinToString("\n") { (d, l) -> "$d " + l.joinToString(" ") { "${it.first}=${it.second}" } }) }

    /** Con lo storico si cancella anche ciò che se ne è ricavato. Le impostazioni restano. */
    fun forget() = p.edit { remove("idle"); remove("appDays"); remove("lastDrainAlert") }

    /**
     * Il backup di Android può portare qui i dati di un altro telefono: la sua batteria non è questa.
     * @return vero se sono di un altro
     */
    fun foreign(model: String): Boolean {
        val before = p.getString("model", null)
        if (before == model) return false
        p.edit {
            putString("model", model)
            if (before != null) { remove("cells"); remove("currentFactor"); remove("counterFactor"); remove("designMah"); remove("microAmps") }
        }
        return before != null
    }

    var lastDrainAlert: Long
        get() = p.getLong("lastDrainAlert", 0)
        set(v) = p.edit { putLong("lastDrainAlert", v) }
    var askedNotifications: Boolean
        get() = p.getBoolean("askedNotifications", false)
        set(v) = p.edit { putBoolean("askedNotifications", v) }
}

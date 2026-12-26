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

    /** Potenza massima di ricarica inserita a mano, 0 = dalla tabella dei modelli. */
    var maxChargeW: Int
        get() = p.getInt("maxChargeW", 0)
        set(v) = p.edit { putInt("maxChargeW", v) }

    /** Com'è fatta la batteria, scelto dall'utente o automatico. */
    var cells: CellLayout
        get() = CellLayout.entries.firstOrNull { it.name == p.getString("cells", null) } ?: CellLayout.AUTO
        set(v) = p.edit {
            putString("cells", v.name)
            // Le conclusioni tratte con l'impostazione precedente non valgono più.
            remove("currentTotal"); remove("counterTotal")
        }

    /** Con celle in serie: il telefono dichiara già la corrente (o la carica) di tutta la batteria. */
    var currentTotal: Boolean
        get() = p.getBoolean("currentTotal", false)
        set(v) = p.edit { putBoolean("currentTotal", v) }
    var counterTotal: Boolean
        get() = p.getBoolean("counterTotal", false)
        set(v) = p.edit { putBoolean("counterTotal", v) }

    /** Automatica, modello non in tabella: le misure hanno mostrato letture di una cella sola. */
    var seriesDetected: Boolean
        get() = p.getBoolean("seriesDetected", false)
        set(v) = p.edit { putBoolean("seriesDetected", v) }

    /** Rimasto dalla 1.1, serve solo a riportare grezze le letture salvate allora. */
    val oldDoubled get() = p.getBoolean("dualCell", false)

    /** Vero quando si è vista una corrente possibile solo se espressa in µA, come da specifica. */
    var microAmps: Boolean
        get() = p.getBoolean("microAmps", false)
        set(v) = p.edit { putBoolean("microAmps", v) }

    var lastDrainAlert: Long
        get() = p.getLong("lastDrainAlert", 0)
        set(v) = p.edit { putLong("lastDrainAlert", v) }
    var askedNotifications: Boolean
        get() = p.getBoolean("askedNotifications", false)
        set(v) = p.edit { putBoolean("askedNotifications", v) }
}

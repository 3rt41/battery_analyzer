package app.pila.data

import android.content.Context
import androidx.core.content.edit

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

    /** Alcuni telefoni a doppia cella comunicano la corrente di una sola cella. */
    var dualCell: Boolean
        get() = p.getBoolean("dualCell", false)
        set(v) = p.edit { putBoolean("dualCell", v) }

    /** Vero quando la correzione è già stata decisa, dall'utente o in automatico. */
    val dualCellDecided get() = p.contains("dualCell")

    /** Il contatore di carica conta una cella sola: null finché non lo si è verificato. */
    var halfCounter: Boolean?
        get() = if (p.contains("halfCounter")) p.getBoolean("halfCounter", false) else null
        set(v) = p.edit { if (v == null) remove("halfCounter") else putBoolean("halfCounter", v) }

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

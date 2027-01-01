package app.pila.core

import kotlin.math.abs

/** Un evento del registro di Android, ridotto a quello che serve. */
data class UseEvent(val type: Int, val ts: Long, val pkg: String, val cls: String)

/**
 * Il registro di Android già letto: ogni volta si chiedono solo gli eventi nuovi, invece di rileggere giorni interi.
 * Il risultato è lo stesso di una lettura da capo.
 * @param fetch eventi da (compreso) a (escluso), in ordine; null se non leggibili
 */
class EventLog(private val fetch: (Long, Long) -> List<UseEvent>?) {
    private var events = ArrayList<UseEvent>()
    private var from = 0L
    private var until = 0L
    private var shift = 0L

    /**
     * @param now ora attuale
     * @param elapsed millisecondi dall'accensione: se l'ora si sposta, Android riscrive gli orari e si rilegge tutto
     */
    @Synchronized
    fun get(a: Long, b: Long, now: Long, elapsed: Long): List<UseEvent>? {
        val moved = abs(now - elapsed - shift) > 500
        if (until == 0L || a < from || moved) {
            events = ArrayList(fetch(a, now) ?: run { until = 0; return null })
            from = a
            shift = now - elapsed
        } else {
            // Gli ultimi istanti si rileggono: un evento può arrivare nel registro un attimo dopo.
            val cut = maxOf(from, until - OVERLAP)
            val fresh = fetch(cut, now) ?: run { until = 0; return null }
            while (events.isNotEmpty() && events.last().ts >= cut) events.removeAt(events.lastIndex)
            events += fresh
            if (now - from > KEEP + DAY) { from = now - KEEP; events = events.filterTo(ArrayList()) { it.ts >= from } }
        }
        until = now
        return events.filter { it.ts in a until b }
    }

    private companion object {
        const val DAY = 86_400_000L
        const val OVERLAP = 60_000L
        const val KEEP = 7 * DAY
    }
}
